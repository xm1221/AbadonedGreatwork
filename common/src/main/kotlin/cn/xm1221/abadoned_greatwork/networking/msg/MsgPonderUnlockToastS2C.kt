package cn.xm1221.abadoned_greatwork.networking.msg

import net.minecraft.network.FriendlyByteBuf

/**
 * 服务端通知客户端弹出类似原版进度的「问天新章解锁」右上角 Toast 提示。
 *
 * - 单章解锁（`unlockedCount == 1`）：展示 [titleKey] 与对应章节图标 [iconItem]；
 * - 批量解锁（`unlockedCount > 1`）：展示合并计数与快捷键提示，避免连续刷屏。
 */
data class MsgPonderUnlockToastS2C(
    val unlockedCount: Int,
    val titleKey: String,
    val iconItem: String,
) : Abadoned_greatworkMessageS2C {

    companion object : Abadoned_greatworkMessageCompanion<MsgPonderUnlockToastS2C> {
        override val type = MsgPonderUnlockToastS2C::class.java

        override fun decode(buf: FriendlyByteBuf): MsgPonderUnlockToastS2C = MsgPonderUnlockToastS2C(
            unlockedCount = buf.readVarInt().coerceAtLeast(1),
            titleKey = buf.readUtf(),
            iconItem = buf.readUtf(),
        )

        override fun MsgPonderUnlockToastS2C.encode(buf: FriendlyByteBuf) {
            buf.writeVarInt(unlockedCount)
            buf.writeUtf(titleKey)
            buf.writeUtf(iconItem)
        }
    }
}
