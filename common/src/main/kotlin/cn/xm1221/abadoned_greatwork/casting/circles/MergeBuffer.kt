package cn.xm1221.abadoned_greatwork.casting.circles

import at.petrak.hexcasting.api.casting.circles.BlockEntityAbstractImpetus
import at.petrak.hexcasting.api.casting.circles.CircleExecutionState
import cn.xm1221.abadoned_greatwork.block.MultiDirectrixBlock
import cn.xm1221.abadoned_greatwork.block.MultiDirectrixPBlock
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag
import net.minecraft.server.level.ServerLevel

/**
 * 一个合并点的「到达登记表」。
 *
 * ## 为什么要有这个东西
 * 引擎里一条波**没有等待态**：`CircleExecutionState.tick` 要求 `acceptControlFlow` 当场
 * 返回 `Continue` 或 `Stop`。所以「多路汇一路」只能让先到的波 `Stop()` 掉，把它的
 * [CircleExecutionState]（其实只需要 `currentImage`）留在这里，等凑齐了再由**最后到达的那条**
 * 带着合并结果继续走。
 *
 * ## 凑不齐怎么办
 * 靠促动石的「**栅栏**」兜底：一旦全环一条活波都没有了，就说明再也不会有人来了，
 * 由 `ImpetusBranchMixin` 调 [flushToBranch] 把已经到手的凑合出一份放出去。
 * 因为每条波都必然在有限时间内死掉，这个状态一定会出现，不会死锁。
 *
 * @property pos 合并点自己的坐标（`Stop` 的那一格）
 * @property outDir 唯一的可行出口方向，栅栏放行时要从这一面外面一格造新波
 */
class MergeBuffer(val pos: BlockPos, val outDir: Direction) {

    /**
     * 已经停在这儿等着的波，**按到达顺序**。
     *
     * 存整个状态而不是只存 [CircleExecutionState.currentImage]，是因为新造一条波需要
     * 一个父状态来共享 `knownPositions` / `reachedPositions`（见 [ForkedExecutionState.fork]）。
     */
    val arrivals: MutableList<CircleExecutionState> = ArrayList()

    /**
     * 栅栏兜底：不到期望到达数也放行。
     *
     * 优先按当前坐标上实际方块类型（[MultiDirectrixPBlock] / [MultiDirectrixBlock]）走完整合并与多出口逻辑，
     * 保证可编程分合石的写入图案、染色及多输出分叉不会在栅栏兜底时被跳过；若方块已被拆则退回单出口 [flushToBranch]。
     */
    fun flushToBranches(level: ServerLevel, impetus: BlockEntityAbstractImpetus): List<ForkedExecutionState> {
        if (arrivals.isEmpty()) return emptyList()
        val bs = level.getBlockState(pos)
        return when (val block = bs.block) {
            is MultiDirectrixPBlock -> block.flushMergedArrivals(arrivals, pos, bs, level, impetus)
            is MultiDirectrixBlock -> block.flushMergedArrivals(arrivals, pos, bs, level)
            else -> listOfNotNull(flushToBranch())
        }
    }

    /**
     * 栅栏兜底（兼容单出口路径）：以第一个到的为底合并，并在 [outDir] 外面一格造一条新波。
     */
    fun flushToBranch(): ForkedExecutionState? {
        val first = arrivals.firstOrNull() ?: return null
        val merged = CircleImageMerge.mergeStates(arrivals)
        return ForkedExecutionState.fork(
            parent = first,
            currentPos = pos.relative(outDir),
            enteredFrom = outDir,
            image = merged,
        )
    }

    fun save(): CompoundTag {
        val tag = CompoundTag()
        tag.putLong(TAG_POS, pos.asLong())
        tag.putString(TAG_OUT_DIR, outDir.name)
        val list = ListTag()
        for (arrival in arrivals) {
            list.add(arrival.save())
        }
        tag.put(TAG_ARRIVALS, list)
        return tag
    }

    companion object {
        private const val TAG_POS = "pos"
        private const val TAG_OUT_DIR = "out_dir"
        private const val TAG_ARRIVALS = "arrivals"

        @JvmStatic
        fun load(tag: CompoundTag, level: ServerLevel): MergeBuffer? {
            if (!tag.contains(TAG_POS, Tag.TAG_LONG.toInt())) return null
            val pos = BlockPos.of(tag.getLong(TAG_POS))
            val dirName = tag.getString(TAG_OUT_DIR)
            val outDir = Direction.values().firstOrNull { it.name == dirName } ?: return null
            val list = tag.getList(TAG_ARRIVALS, Tag.TAG_COMPOUND.toInt())
            val buffer = MergeBuffer(pos, outDir)
            for (index in 0 until list.size) {
                val arrival = try {
                    CircleExecutionState.load(list.getCompound(index), level)
                } catch (_: Exception) {
                    null
                } ?: continue
                buffer.arrivals.add(arrival)
            }
            return if (buffer.arrivals.isEmpty()) null else buffer
        }
    }
}
