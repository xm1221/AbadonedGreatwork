package cn.xm1221.abadoned_greatwork.locating

import cn.xm1221.abadoned_greatwork.Abadoned_greatwork
import cn.xm1221.abadoned_greatwork.config.Abadoned_greatworkServerConfig
import dev.architectury.event.events.common.LifecycleEvent
import dev.architectury.event.events.common.PlayerEvent
import dev.architectury.event.events.common.TickEvent
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.Holder
import net.minecraft.core.QuartPos
import net.minecraft.core.SectionPos
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.Mth
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.biome.Biome
import net.minecraft.world.level.biome.BiomeSource
import net.minecraft.world.level.biome.Climate
import net.minecraft.world.level.chunk.ChunkStatus
import net.minecraft.world.level.levelgen.structure.Structure
import net.minecraft.world.level.levelgen.structure.StructureCheckResult
import net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.Consumer
import kotlin.math.ceil
import kotlin.math.min

/**
 * 探古之眼安全定位调度服务：
 * - 群系搜索：仅在预检确认当前维度可能生成后，派发到专用有界后台线程池采样噪声（不碰区块加载），
 *   并支持取消与停服快速退出。
 * - 结构搜索：不从后台线程触碰 ChunkSource，而是枚举合法候选区块后在主线程按每 tick 数量与时间预算
 *   （<= 2ms）分帧平滑扫描。
 * - 防 DoS 护栏：空间网格 LRU+TTL 缓存（含负缓存）、单施法者冷却与并发上限、全服并发上限。
 */
object LocatingService {
    private const val CACHE_MAX_ENTRIES = 512
    private const val CACHE_BUCKET_SHIFT = 7 // 128x128 格共享同一空间缓存桶
    private const val TICK_BUDGET_NANOS = 2_000_000L // 每 tick 结构扫描总时间预算 2ms
    private const val MAX_FALLBACK_RADIUS_CHUNKS = 16

    enum class BlockReason {
        DISABLED,
        COOLDOWN,
        OWNER_BUSY,
        SERVER_BUSY
    }

    data class GuardResult(
        val allowed: Boolean,
        val reason: BlockReason? = null,
        val remainingTicks: Int = 0
    ) {
        companion object {
            @JvmField
            val OK = GuardResult(true, null, 0)
        }
    }

    private data class CacheKey(
        val dimension: ResourceLocation,
        val targetId: ResourceLocation,
        val isStructure: Boolean,
        val bucketX: Int,
        val bucketZ: Int
    )

    private data class CacheEntry(
        val pos: BlockPos?,
        val expiresAtMs: Long
    )

    private data class StructureCandidate(
        val placement: StructurePlacement,
        val chunkPos: ChunkPos,
        val distSq: Long
    )

    private class SlicedStructureTask(
        val server: MinecraftServer,
        val level: ServerLevel,
        val targetId: ResourceLocation,
        val cacheKey: CacheKey,
        val ownerKey: String,
        val holder: Holder<Structure>,
        val candidates: ArrayDeque<StructureCandidate>,
        val cancelled: AtomicBoolean,
        val onComplete: Consumer<BlockPos?>
    ) {
        var finished = false
    }

    @Volatile
    private var initialized = false

    @Volatile
    private var shuttingDown = false

    private val threadCounter = AtomicInteger(1)

    @Volatile
    private var biomeExecutor: ExecutorService = createExecutor()

    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<CacheKey, CacheEntry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, CacheEntry>): Boolean {
            return size > CACHE_MAX_ENTRIES
        }
    }

    private val ownerCooldownUntilTick = ConcurrentHashMap<String, Int>()
    private val ownerInFlight = ConcurrentHashMap<String, AtomicInteger>()
    private val globalInFlight = AtomicInteger(0)
    private val activeStructureTasks = ArrayDeque<SlicedStructureTask>()
    private val activeCancellations = ConcurrentHashMap.newKeySet<AtomicBoolean>()

    private fun createExecutor(): ExecutorService {
        val factory = ThreadFactory { r ->
            Thread(r, "agw-biome-locator-${threadCounter.getAndIncrement()}").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY - 1
            }
        }
        return ThreadPoolExecutor(
            1,
            2,
            30L,
            TimeUnit.SECONDS,
            LinkedBlockingQueue(16),
            factory,
            ThreadPoolExecutor.AbortPolicy()
        )
    }

    @JvmStatic
    fun init() {
        if (initialized) return
        initialized = true
        LifecycleEvent.SERVER_STARTING.register { _ ->
            shuttingDown = false
            synchronized(this) {
                if (biomeExecutor.isShutdown || biomeExecutor.isTerminated) {
                    biomeExecutor = createExecutor()
                }
            }
        }
        LifecycleEvent.SERVER_STOPPING.register { _ ->
            shutdownAndReset()
        }
        LifecycleEvent.SERVER_STOPPED.register { _ ->
            shutdownAndReset()
        }
        PlayerEvent.PLAYER_QUIT.register { player ->
            val key = ownerKeyForPlayer(player.uuid)
            ownerCooldownUntilTick.remove(key)
        }
        TickEvent.SERVER_POST.register { server ->
            tickStructureTasks(server)
        }
    }

    @JvmStatic
    fun ownerKeyForPlayer(uuid: UUID): String = "player:$uuid"

    @JvmStatic
    fun ownerKeyForPos(level: ServerLevel, pos: BlockPos): String =
        "pos:${level.dimension().location()}:${pos.x shr 4}:${pos.z shr 4}"

    /**
     * 只读检查是否允许提交搜索（不消耗冷却/配额）。
     */
    @JvmStatic
    fun checkCanSubmit(server: MinecraftServer, ownerKey: String, isStructure: Boolean): GuardResult {
        val cfg = Abadoned_greatworkServerConfig.config
        if (isStructure && !cfg.allowStructureLocate) {
            return GuardResult(false, BlockReason.DISABLED)
        }
        if (!isStructure && !cfg.allowBiomeLocate) {
            return GuardResult(false, BlockReason.DISABLED)
        }
        val nowTick = server.tickCount
        val until = ownerCooldownUntilTick[ownerKey]
        if (until != null && nowTick < until) {
            return GuardResult(false, BlockReason.COOLDOWN, until - nowTick)
        }
        val ownerBusy = ownerInFlight[ownerKey]?.get() ?: 0
        if (ownerBusy >= 1) {
            return GuardResult(false, BlockReason.OWNER_BUSY)
        }
        val maxConcurrent = cfg.maxConcurrentLocateTasks.coerceIn(1, 32)
        if (globalInFlight.get() >= maxConcurrent) {
            return GuardResult(false, BlockReason.SERVER_BUSY)
        }
        return GuardResult.OK
    }

    /**
     * 提交一次安全定位请求（必须在主线程调用）。
     * 回调 [onComplete] 保证在服务器主线程被调用（找到为 BlockPos，未找到为 null）。
     * 返回可用于提前取消本次定位的句柄（例如实体已被移除时）。
     */
    @JvmStatic
    fun submitLocate(
        level: ServerLevel,
        from: BlockPos,
        targetId: ResourceLocation,
        isStructure: Boolean,
        ownerKey: String,
        onComplete: Consumer<BlockPos?>
    ): AtomicBoolean {
        val server = level.server
        val cfg = Abadoned_greatworkServerConfig.config
        val cancelled = AtomicBoolean(false)

        // 记录施法者冷却（无论命中缓存、找到或失败都生效，防止连点或循环刷实体）
        val cooldownTicks = cfg.locateCooldownTicks.coerceIn(0, 1200)
        if (cooldownTicks > 0) {
            ownerCooldownUntilTick[ownerKey] = server.tickCount + cooldownTicks
        }

        // 1. 优先查空间网格缓存（含负缓存）
        val cacheKey = CacheKey(
            level.dimension().location(),
            targetId,
            isStructure,
            from.x shr CACHE_BUCKET_SHIFT,
            from.z shr CACHE_BUCKET_SHIFT
        )
        val cached = lookupCache(cacheKey)
        if (cached != null) {
            onComplete.accept(cached.pos)
            return cancelled
        }

        // 2. 再次校验开关（防御性）
        if ((isStructure && !cfg.allowStructureLocate) || (!isStructure && !cfg.allowBiomeLocate)) {
            onComplete.accept(null)
            return cancelled
        }

        // 3. 维度快速预检（不占后台线程，0ms 即可判定跨维度不存在目标）
        if (isStructure) {
            submitStructureLocate(server, level, from, targetId, cacheKey, ownerKey, cancelled, onComplete)
        } else {
            submitBiomeLocate(server, level, from, targetId, cacheKey, ownerKey, cancelled, onComplete)
        }
        return cancelled
    }

    private fun submitBiomeLocate(
        server: MinecraftServer,
        level: ServerLevel,
        from: BlockPos,
        targetId: ResourceLocation,
        cacheKey: CacheKey,
        ownerKey: String,
        cancelled: AtomicBoolean,
        onComplete: Consumer<BlockPos?>
    ) {
        val biomeKey = ResourceKey.create(Registries.BIOME, targetId)
        val biomeSource: BiomeSource = level.chunkSource.generator.biomeSource
        val matchingBiomes: Set<Holder<Biome>> = biomeSource.possibleBiomes()
            .filter { holder -> holder.unwrapKey().map { it == biomeKey }.orElse(false) }
            .toSet()

        if (matchingBiomes.isEmpty()) {
            putCache(cacheKey, null)
            onComplete.accept(null)
            return
        }

        val cfg = Abadoned_greatworkServerConfig.config
        val radius = cfg.biomeSearchRadius.coerceIn(64, 6400)
        val hStep = cfg.biomeHorizontalStep.coerceIn(8, 128)
        val vStep = cfg.biomeVerticalStep.coerceIn(16, 128)
        val sampler: Climate.Sampler = level.chunkSource.randomState().sampler()
        val minY = level.minBuildHeight
        val maxY = level.maxBuildHeight

        if (!acquireSlot(ownerKey, cfg.maxConcurrentLocateTasks.coerceIn(1, 32))) {
            onComplete.accept(null)
            return
        }
        activeCancellations.add(cancelled)

        try {
            biomeExecutor.execute {
                var result: BlockPos? = null
                try {
                    result = scanBiomeOffThread(
                        biomeSource,
                        matchingBiomes,
                        sampler,
                        from,
                        minY,
                        maxY,
                        radius,
                        hStep,
                        vStep,
                        cancelled
                    )
                } catch (t: Throwable) {
                    Abadoned_greatwork.LOGGER.error("Async biome locate failed for {}", targetId, t)
                } finally {
                    activeCancellations.remove(cancelled)
                    releaseSlot(ownerKey)
                }

                if (shuttingDown || cancelled.get()) {
                    return@execute
                }
                val finalPos = result
                server.execute {
                    if (!shuttingDown && !cancelled.get()) {
                        putCache(cacheKey, finalPos)
                        onComplete.accept(finalPos)
                    }
                }
            }
        } catch (rej: RejectedExecutionException) {
            activeCancellations.remove(cancelled)
            releaseSlot(ownerKey)
            Abadoned_greatwork.LOGGER.warn("Biome locate queue full, rejecting search for {}", targetId)
            onComplete.accept(null)
        }
    }

    /**
     * 与原版 BiomeSource.findClosestBiome3d 等价的纯噪声螺旋采样，支持中途取消。
     */
    private fun scanBiomeOffThread(
        biomeSource: BiomeSource,
        matchingBiomes: Set<Holder<Biome>>,
        sampler: Climate.Sampler,
        origin: BlockPos,
        minBuildHeight: Int,
        maxBuildHeight: Int,
        radius: Int,
        horizontalStep: Int,
        verticalStep: Int,
        cancelled: AtomicBoolean
    ): BlockPos? {
        val spiralRadius = Math.floorDiv(radius, horizontalStep)
        val yLevels = Mth.outFromOrigin(origin.y, minBuildHeight + 1, maxBuildHeight, verticalStep).toArray()
        var samples = 0

        for (offset in BlockPos.spiralAround(BlockPos.ZERO, spiralRadius, Direction.EAST, Direction.SOUTH)) {
            if ((samples and 255) == 0 && (shuttingDown || cancelled.get())) {
                return null
            }
            val x = origin.x + offset.x * horizontalStep
            val z = origin.z + offset.z * horizontalStep
            val qx = QuartPos.fromBlock(x)
            val qz = QuartPos.fromBlock(z)
            for (y in yLevels) {
                samples++
                val qy = QuartPos.fromBlock(y)
                val sampled = biomeSource.getNoiseBiome(qx, qy, qz, sampler)
                if (matchingBiomes.contains(sampled)) {
                    return BlockPos(x, y, z)
                }
            }
        }
        return null
    }

    private fun submitStructureLocate(
        server: MinecraftServer,
        level: ServerLevel,
        from: BlockPos,
        targetId: ResourceLocation,
        cacheKey: CacheKey,
        ownerKey: String,
        cancelled: AtomicBoolean,
        onComplete: Consumer<BlockPos?>
    ) {
        val structureKey = ResourceKey.create(Registries.STRUCTURE, targetId)
        val holder = level.registryAccess()
            .registryOrThrow(Registries.STRUCTURE)
            .getHolder(structureKey)
            .orElse(null)
        if (holder == null) {
            putCache(cacheKey, null)
            onComplete.accept(null)
            return
        }

        val state = level.chunkSource.generatorState
        val placements = state.getPlacementsForStructure(holder)
        if (placements.isEmpty()) {
            putCache(cacheKey, null)
            onComplete.accept(null)
            return
        }

        val cfg = Abadoned_greatworkServerConfig.config
        val radiusChunks = cfg.structureSearchRadius.coerceIn(4, 100)
        val originChunk = ChunkPos(from)
        val maxDistSq = radiusChunks.toLong() * radiusChunks.toLong()

        val candidates = ArrayList<StructureCandidate>()
        var hasUnknownPlacement = false

        for (placement in placements) {
            when (placement) {
                is ConcentricRingsStructurePlacement -> {
                    val ringPositions = state.getRingPositionsFor(placement)
                    if (ringPositions != null) {
                        for (cp in ringPositions) {
                            val dx = (cp.x - originChunk.x).toLong()
                            val dz = (cp.z - originChunk.z).toLong()
                            val dSq = dx * dx + dz * dz
                            if (dSq <= maxDistSq) {
                                candidates.add(StructureCandidate(placement, cp, dSq))
                            }
                        }
                    }
                }
                is RandomSpreadStructurePlacement -> {
                    val spacing = placement.spacing().coerceAtLeast(1)
                    val centerGridX = Math.floorDiv(originChunk.x, spacing)
                    val centerGridZ = Math.floorDiv(originChunk.z, spacing)
                    val maxRing = ceil(radiusChunks.toDouble() / spacing.toDouble()).toInt() + 1
                    val levelSeed = state.levelSeed

                    for (gx in (centerGridX - maxRing)..(centerGridX + maxRing)) {
                        for (gz in (centerGridZ - maxRing)..(centerGridZ + maxRing)) {
                            val cp = placement.getPotentialStructureChunk(levelSeed, gx, gz)
                            val dx = (cp.x - originChunk.x).toLong()
                            val dz = (cp.z - originChunk.z).toLong()
                            val dSq = dx * dx + dz * dz
                            if (dSq <= maxDistSq && placement.isStructureChunk(state, cp.x, cp.z)) {
                                candidates.add(StructureCandidate(placement, cp, dSq))
                            }
                        }
                    }
                }
                else -> {
                    hasUnknownPlacement = true
                }
            }
        }

        if (candidates.isEmpty() && !hasUnknownPlacement) {
            putCache(cacheKey, null)
            onComplete.accept(null)
            return
        }

        // 若存在模组自定义的未知 StructurePlacement，按极小安全半径直接兜底查询一次
        if (candidates.isEmpty() && hasUnknownPlacement) {
            val safeRadius = min(radiusChunks, MAX_FALLBACK_RADIUS_CHUNKS)
            val fallback = level.chunkSource.generator.findNearestMapStructure(
                level,
                net.minecraft.core.HolderSet.direct(listOf(holder)),
                from,
                safeRadius,
                false
            )
            val pos = fallback?.first
            putCache(cacheKey, pos)
            onComplete.accept(pos)
            return
        }

        // 按距离中心由近到远排序：首个命中的候选即最近结构
        candidates.sortBy { it.distSq }

        if (!acquireSlot(ownerKey, cfg.maxConcurrentLocateTasks.coerceIn(1, 32))) {
            onComplete.accept(null)
            return
        }
        activeCancellations.add(cancelled)

        val task = SlicedStructureTask(
            server = server,
            level = level,
            targetId = targetId,
            cacheKey = cacheKey,
            ownerKey = ownerKey,
            holder = holder,
            candidates = ArrayDeque(candidates),
            cancelled = cancelled,
            onComplete = onComplete
        )
        activeStructureTasks.addLast(task)
    }

    private fun tickStructureTasks(server: MinecraftServer) {
        if (shuttingDown || activeStructureTasks.isEmpty()) return
        val cfg = Abadoned_greatworkServerConfig.config
        val maxChecks = cfg.structureChecksPerTick.coerceIn(1, 16)
        val deadline = System.nanoTime() + TICK_BUDGET_NANOS

        var checksDone = 0
        var rotations = activeStructureTasks.size

        while (rotations > 0 && activeStructureTasks.isNotEmpty() && checksDone < maxChecks) {
            if (checksDone > 0 && System.nanoTime() >= deadline) break
            val task = activeStructureTasks.removeFirst()
            rotations--

            if (task.cancelled.get() || task.server !== server) {
                finishStructureTask(task, null, invokeCallback = false)
                continue
            }

            val structure = task.holder.value()
            val structureManager = task.level.structureManager()
            var foundPos: BlockPos? = null

            while (task.candidates.isNotEmpty() && checksDone < maxChecks) {
                if (checksDone > 0 && System.nanoTime() >= deadline) break
                val cand = task.candidates.removeFirst()
                checksDone++

                val check = structureManager.checkStructurePresence(cand.chunkPos, structure, false)
                if (check == StructureCheckResult.START_NOT_PRESENT) {
                    continue
                }
                if (check == StructureCheckResult.START_PRESENT) {
                    foundPos = cand.placement.getLocatePos(cand.chunkPos)
                    break
                }
                // CHUNK_LOAD_NEEDED：受本 tick 预算严格保护
                val chunk = task.level.getChunk(cand.chunkPos.x, cand.chunkPos.z, ChunkStatus.STRUCTURE_STARTS)
                val start = structureManager.getStartForStructure(SectionPos.bottomOf(chunk), structure, chunk)
                if (start != null && start.isValid) {
                    foundPos = cand.placement.getLocatePos(cand.chunkPos)
                    break
                }
            }

            if (foundPos != null) {
                finishStructureTask(task, foundPos, invokeCallback = true)
            } else if (task.candidates.isEmpty()) {
                finishStructureTask(task, null, invokeCallback = true)
            } else {
                activeStructureTasks.addLast(task)
            }
        }
    }

    private fun finishStructureTask(task: SlicedStructureTask, foundPos: BlockPos?, invokeCallback: Boolean) {
        if (task.finished) return
        task.finished = true
        activeCancellations.remove(task.cancelled)
        releaseSlot(task.ownerKey)
        if (invokeCallback && !shuttingDown && !task.cancelled.get()) {
            putCache(task.cacheKey, foundPos)
            task.onComplete.accept(foundPos)
        }
    }

    private fun acquireSlot(ownerKey: String, maxGlobal: Int): Boolean {
        val ownerCounter = ownerInFlight.computeIfAbsent(ownerKey) { AtomicInteger(0) }
        if (!ownerCounter.compareAndSet(0, 1)) {
            return false
        }
        while (true) {
            val cur = globalInFlight.get()
            if (cur >= maxGlobal) {
                ownerCounter.decrementAndGet()
                return false
            }
            if (globalInFlight.compareAndSet(cur, cur + 1)) {
                return true
            }
        }
    }

    private fun releaseSlot(ownerKey: String) {
        globalInFlight.updateAndGet { v -> if (v > 0) v - 1 else 0 }
        ownerInFlight[ownerKey]?.let { counter ->
            if (counter.decrementAndGet() <= 0) {
                ownerInFlight.remove(ownerKey, counter)
            }
        }
    }

    private fun lookupCache(key: CacheKey): CacheEntry? {
        val ttlSec = Abadoned_greatworkServerConfig.config.locateCacheTtlSeconds.coerceIn(0, 3600)
        if (ttlSec <= 0) return null
        val now = System.currentTimeMillis()
        synchronized(cacheLock) {
            val entry = cache[key] ?: return null
            if (entry.expiresAtMs <= now) {
                cache.remove(key)
                return null
            }
            return entry
        }
    }

    private fun putCache(key: CacheKey, pos: BlockPos?) {
        val ttlSec = Abadoned_greatworkServerConfig.config.locateCacheTtlSeconds.coerceIn(0, 3600)
        if (ttlSec <= 0) return
        val expires = System.currentTimeMillis() + ttlSec * 1000L
        synchronized(cacheLock) {
            cache[key] = CacheEntry(pos, expires)
        }
    }

    private fun shutdownAndReset() {
        shuttingDown = true
        for (flag in activeCancellations) {
            flag.set(true)
        }
        activeCancellations.clear()
        while (activeStructureTasks.isNotEmpty()) {
            val task = activeStructureTasks.removeFirst()
            task.finished = true
        }
        ownerCooldownUntilTick.clear()
        ownerInFlight.clear()
        globalInFlight.set(0)
        synchronized(cacheLock) {
            cache.clear()
        }
        synchronized(this) {
            biomeExecutor.shutdownNow()
        }
    }
}
