package cn.xm1221.abadoned_greatwork.casting.circles;

import at.petrak.hexcasting.api.casting.circles.CircleExecutionState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.Collection;
import java.util.List;

/**
 * 「能被真并行分流 / 合并寄生的促动石」鸭子接口。
 *
 * <p>由 {@code cn.xm1221.abadoned_greatwork.mixin.ImpetusBranchMixin} 织进 HexCasting 的
 * {@link at.petrak.hexcasting.api.casting.circles.BlockEntityAbstractImpetus}：
 * 促动石本来只存一条 {@code executionState}，这里给它加
 * <ul>
 *   <li>一张「分支波」列表，每 tick 跟着主波一起走（真并行分流）；</li>
 *   <li>一张「合并点到达登记表」，供多路汇一路攒够数量（{@link MergeBuffer}）。</li>
 * </ul>
 *
 * <p>拿不到这个接口时（比如别家的促动石），分流器会退化成老老实实交出全部出口，
 * 让引擎自己报 {@code many_exits}，不会静默丢路；合并则退化成普通直通。
 */
public interface ImpetusBranchHost {

    /** 单颗促动石同时存活的分支波上限，防止回环内误接分合石导致指数级分叉。 */
    int MAX_ACTIVE_BRANCHES = 64;

    /** 活着（还没走完）的分支波。**可能为空表，不要缓存引用**。 */
    List<CircleExecutionState> abwBranches();

    /** 当前分支表还能否再容纳 {@code count} 条新分支（含读档后尚未物化的分支）。 */
    boolean abwCanAddBranches(int count);

    /**
     * 挂一条新分支上去，下一 tick 开始跟着走。
     *
     * @return 已达 {@link #MAX_ACTIVE_BRANCHES} 时返回 {@code false} 且不加入；调用方应先用
     *         {@link #abwCanAddBranches(int)} 校验并触发事故，而不是依赖这里的返回值。
     */
    boolean abwAddBranch(CircleExecutionState branch);

    /**
     * 是否还有未跑完的分支 / 合并点，**包括读档后首个 tick 前尚未反序列化的暂存状态**。
     * 冲突检测与无线接收判定应使用它，而不是只看 {@link #abwBranches()} / {@link #abwMergeBuffers()}。
     */
    boolean abwHasPendingWork();

    /**
     * 取（必要时新建）某个合并点的登记表。
     *
     * @param pos    合并点坐标
     * @param outDir 那一格唯一的可行出口，栅栏放行时用
     */
    MergeBuffer abwMergeBuffer(BlockPos pos, Direction outDir);

    /** 合并完成（或放弃）后清掉这个点的登记表。 */
    void abwClearMergeBuffer(BlockPos pos);

    /** 当前所有还没凑齐的合并点。栅栏判定要遍历它。 */
    Collection<MergeBuffer> abwMergeBuffers();
}
