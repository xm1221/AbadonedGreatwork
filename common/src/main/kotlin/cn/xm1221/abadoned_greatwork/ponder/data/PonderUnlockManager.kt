package cn.xm1221.abadoned_greatwork.ponder.data

import cn.xm1221.abadoned_greatwork.Abadoned_greatwork
import cn.xm1221.abadoned_greatwork.networking.msg.MsgPonderUnlockToastS2C
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.StringTag
import net.minecraft.nbt.Tag
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.stats.Stats
import net.minecraft.tags.TagKey
import net.minecraft.world.item.Items
import net.minecraft.world.level.saveddata.SavedData
import java.util.UUID

/**
 * 数据驱动的「问天」章节锁定与解锁管理器（服务端 SavedData 持久化）。
 *
 * 支持的条件类型（`unlock.conditions`）：
 * - `advancement`: 完成指定进度 (`id`)
 * - `item`: 背包拥有或曾拾取/合成指定物品 (`id`)
 * - `item_tag`: 背包拥有匹配物品标签的任意物品 (`id`)
 * - `scene`: 已打开/查看过前置章节 (`id`)
 * - `manual`: 仅通过 `/abw tianwen unlock` 指令解锁
 */
object PonderUnlockManager {

    private const val DATA_NAME = "${Abadoned_greatwork.MODID}_ponder_unlocks"
    private val customEvaluators = java.util.concurrent.ConcurrentHashMap<String, (ServerPlayer, String) -> Boolean>()

    fun registerCustomEvaluator(type: String, evaluator: (ServerPlayer, String) -> Boolean) {
        customEvaluators[type.lowercase()] = evaluator
    }

    class PlayerProgress {
        val manualUnlocked: LinkedHashSet<ResourceLocation> = LinkedHashSet()
        val forcedLocked: LinkedHashSet<ResourceLocation> = LinkedHashSet()
        val viewed: LinkedHashSet<ResourceLocation> = LinkedHashSet()
    }

    /** 仅内存态：记录每位玩家上次同步到客户端的已解锁章节集合，用于检测新解锁与重新上锁。 */
    private val lastSyncedUnlocked = java.util.concurrent.ConcurrentHashMap<UUID, Set<ResourceLocation>>()

    fun onPlayerQuit(uuid: UUID) {
        lastSyncedUnlocked.remove(uuid)
    }

    fun clearRuntimeState() {
        lastSyncedUnlocked.clear()
    }

    class PonderUnlockSavedData : SavedData() {
        val players: HashMap<UUID, PlayerProgress> = HashMap()

        fun getOrCreate(uuid: UUID): PlayerProgress =
            players.getOrPut(uuid) { PlayerProgress() }

        override fun save(tag: CompoundTag): CompoundTag {
            val playersTag = CompoundTag()
            for ((uuid, prog) in players) {
                if (prog.manualUnlocked.isEmpty() && prog.forcedLocked.isEmpty() && prog.viewed.isEmpty()) continue
                val pTag = CompoundTag()
                pTag.put("manual_unlocked", writeRlList(prog.manualUnlocked))
                pTag.put("forced_locked", writeRlList(prog.forcedLocked))
                pTag.put("viewed", writeRlList(prog.viewed))
                playersTag.put(uuid.toString(), pTag)
            }
            tag.put("players", playersTag)
            return tag
        }

        companion object {
            fun load(tag: CompoundTag): PonderUnlockSavedData {
                val data = PonderUnlockSavedData()
                val playersTag = tag.getCompound("players")
                for (key in playersTag.allKeys) {
                    val uuid = runCatching { UUID.fromString(key) }.getOrNull() ?: continue
                    val pTag = playersTag.getCompound(key)
                    val prog = PlayerProgress()
                    // 不再将旧版 "unlocked" 自动缓存迁移为永久解锁，避免撤回进度或后来加锁时无法重新上锁
                    readRlList(pTag.getList("manual_unlocked", Tag.TAG_STRING.toInt()), prog.manualUnlocked)
                    readRlList(pTag.getList("forced_locked", Tag.TAG_STRING.toInt()), prog.forcedLocked)
                    readRlList(pTag.getList("viewed", Tag.TAG_STRING.toInt()), prog.viewed)
                    data.players[uuid] = prog
                }
                return data
            }

            private fun writeRlList(set: Set<ResourceLocation>): ListTag {
                val list = ListTag()
                for (rl in set) list.add(StringTag.valueOf(rl.toString()))
                return list
            }

            private fun readRlList(list: ListTag, out: MutableSet<ResourceLocation>) {
                for (i in 0 until list.size) {
                    ResourceLocation.tryParse(list.getString(i))?.let { out.add(it) }
                }
            }
        }
    }

    private fun getSavedData(server: MinecraftServer): PonderUnlockSavedData {
        val overworld: ServerLevel = server.overworld()
        return overworld.dataStorage.computeIfAbsent(
            PonderUnlockSavedData::load,
            ::PonderUnlockSavedData,
            DATA_NAME,
        )
    }

    fun isUnlocked(player: ServerPlayer, scene: PonderSceneDef): Boolean {
        val data = getSavedData(player.server)
        val prog = data.getOrCreate(player.uuid)
        return isUnlockedWithProgress(player, scene, prog)
    }

    private fun isUnlockedWithProgress(
        player: ServerPlayer,
        scene: PonderSceneDef,
        prog: PlayerProgress,
    ): Boolean {
        if (prog.forcedLocked.contains(scene.id)) return false
        if (!scene.unlock.locked) return true
        if (prog.manualUnlocked.contains(scene.id)) return true
        return evaluateUnlockRule(player, scene.unlock, prog)
    }

    fun recordSyncedState(player: ServerPlayer, unlockedIds: Set<ResourceLocation>) {
        lastSyncedUnlocked[player.uuid] = HashSet(unlockedIds)
    }

    fun evaluateAndSyncIfChanged(player: ServerPlayer, sendToast: Boolean) {
        val scenes = PonderSceneLoader.scenes.values
        if (scenes.isEmpty()) return

        val prev = lastSyncedUnlocked[player.uuid]
        val prog = getSavedData(player.server).getOrCreate(player.uuid)
        val current = LinkedHashSet<ResourceLocation>()
        for (scene in scenes) {
            if (isUnlockedWithProgress(player, scene, prog)) {
                current.add(scene.id)
            }
        }

        if (prev == null) {
            PonderSceneLoader.syncIndexTo(player)
            return
        }
        if (prev == current) return

        val newlyUnlocked = scenes.filter { it.unlock.locked && it.id in current && it.id !in prev }
        PonderSceneLoader.syncIndexTo(player)

        if (sendToast && newlyUnlocked.isNotEmpty()) {
            sendUnlockToasts(player, newlyUnlocked)
        }
    }

    private fun sendUnlockToasts(player: ServerPlayer, newlyUnlocked: List<PonderSceneDef>) {
        if (newlyUnlocked.isEmpty()) return
        if (newlyUnlocked.size <= 2) {
            for (scene in newlyUnlocked) {
                MsgPonderUnlockToastS2C(
                    unlockedCount = 1,
                    titleKey = scene.title,
                    iconItem = scene.iconItem,
                ).sendToPlayer(player)
            }
        } else {
            MsgPonderUnlockToastS2C(
                unlockedCount = newlyUnlocked.size,
                titleKey = "",
                iconItem = PonderSceneLoader.DEFAULT_CURSOR_ITEM,
            ).sendToPlayer(player)
        }
    }

    fun markViewed(player: ServerPlayer, sceneId: ResourceLocation) {
        val data = getSavedData(player.server)
        val prog = data.getOrCreate(player.uuid)
        if (prog.viewed.add(sceneId)) {
            data.setDirty()
        }
        evaluateAndSyncIfChanged(player, sendToast = true)
    }

    fun unlockScene(player: ServerPlayer, sceneId: ResourceLocation, sendToast: Boolean = true) {
        val data = getSavedData(player.server)
        val prog = data.getOrCreate(player.uuid)
        val scene = PonderSceneLoader.getScene(sceneId)
        val wasUnlocked = scene != null && isUnlockedWithProgress(player, scene, prog)
        prog.forcedLocked.remove(sceneId)
        prog.manualUnlocked.add(sceneId)
        data.setDirty()
        PonderSceneLoader.syncIndexTo(player)
        if (sendToast && scene != null && !wasUnlocked) {
            sendUnlockToasts(player, listOf(scene))
        }
    }

    fun unlockAll(player: ServerPlayer, sendToast: Boolean = true) {
        val data = getSavedData(player.server)
        val prog = data.getOrCreate(player.uuid)
        val newlyUnlocked = PonderSceneLoader.scenes.values.filter { !isUnlockedWithProgress(player, it, prog) }
        prog.forcedLocked.clear()
        for (id in PonderSceneLoader.scenes.keys) {
            prog.manualUnlocked.add(id)
        }
        data.setDirty()
        PonderSceneLoader.syncIndexTo(player)
        if (sendToast && newlyUnlocked.isNotEmpty()) {
            sendUnlockToasts(player, newlyUnlocked)
        }
    }

    fun lockScene(player: ServerPlayer, sceneId: ResourceLocation) {
        val data = getSavedData(player.server)
        val prog = data.getOrCreate(player.uuid)
        prog.manualUnlocked.remove(sceneId)
        prog.forcedLocked.add(sceneId)
        data.setDirty()
        PonderSceneLoader.syncIndexTo(player)
    }

    fun resetPlayer(player: ServerPlayer) {
        val data = getSavedData(player.server)
        data.players.remove(player.uuid)
        data.setDirty()
        lastSyncedUnlocked.remove(player.uuid)
        PonderSceneLoader.syncIndexTo(player)
    }

    private fun evaluateUnlockRule(
        player: ServerPlayer,
        rule: PonderUnlockDef,
        prog: PlayerProgress,
    ): Boolean {
        if (!rule.locked) return true
        if (rule.conditions.isEmpty()) return false
        return if (rule.mode.equals("any", ignoreCase = true)) {
            rule.conditions.any { isConditionMet(player, it, prog) }
        } else {
            rule.conditions.all { isConditionMet(player, it, prog) }
        }
    }

    private fun isConditionMet(
        player: ServerPlayer,
        cond: PonderUnlockCondition,
        prog: PlayerProgress,
    ): Boolean {
        val target = ResourceLocation.tryParse(cond.id)
        return when (cond.type.lowercase()) {
            "advancement" -> {
                val rl = target ?: return false
                val adv = player.server.advancements.getAdvancement(rl) ?: return false
                player.advancements.getOrStartProgress(adv).isDone
            }
            "item" -> {
                val rl = target ?: return false
                val item = BuiltInRegistries.ITEM.get(rl)
                if (item == Items.AIR) return false
                for (i in 0 until player.inventory.containerSize) {
                    val stack = player.inventory.getItem(i)
                    if (!stack.isEmpty && stack.`is`(item)) return true
                }
                player.stats.getValue(Stats.ITEM_PICKED_UP.get(item)) > 0 ||
                    player.stats.getValue(Stats.ITEM_CRAFTED.get(item)) > 0
            }
            "item_tag" -> {
                val rl = target ?: return false
                val tagKey = TagKey.create(Registries.ITEM, rl)
                for (i in 0 until player.inventory.containerSize) {
                    val stack = player.inventory.getItem(i)
                    if (!stack.isEmpty && stack.`is`(tagKey)) return true
                }
                false
            }
            "scene" -> {
                val rl = target ?: return false
                prog.viewed.contains(rl)
            }
            "manual" -> false
            else -> customEvaluators[cond.type.lowercase()]?.invoke(player, cond.id) ?: false
        }
    }
}
