package cn.xm1221.abadoned_greatwork.casting.actions.spells

import at.petrak.hexcasting.api.casting.eval.CastingEnvironment
import at.petrak.hexcasting.api.casting.iota.Iota
import at.petrak.hexcasting.api.casting.mishaps.Mishap
import at.petrak.hexcasting.api.pigment.FrozenPigment
import cn.xm1221.abadoned_greatwork.locating.LocatingService
import net.minecraft.network.chat.Component
import net.minecraft.world.item.DyeColor

/**
 * 探古寻迹被服务端安全策略拦截（禁用 / 冷却中 / 并发繁忙）。
 */
class MishapLocateBlocked(
    private val reason: LocatingService.BlockReason,
    private val remainingTicks: Int = 0
) : Mishap() {
    override fun accentColor(ctx: CastingEnvironment, errorCtx: Context): FrozenPigment =
        dyeColor(DyeColor.ORANGE)

    override fun execute(env: CastingEnvironment, errorCtx: Context, stack: MutableList<Iota>) {
    }

    override fun errorMessage(ctx: CastingEnvironment, errorCtx: Context): Component = when (reason) {
        LocatingService.BlockReason.DISABLED ->
            Component.translatable("hexcasting.mishap.abadoned_greatwork.locate_disabled")
        LocatingService.BlockReason.COOLDOWN -> {
            val secs = String.format("%.1f", (remainingTicks.coerceAtLeast(1)) / 20.0)
            Component.translatable("hexcasting.mishap.abadoned_greatwork.locate_cooldown", secs)
        }
        LocatingService.BlockReason.OWNER_BUSY ->
            Component.translatable("hexcasting.mishap.abadoned_greatwork.locate_owner_busy")
        LocatingService.BlockReason.SERVER_BUSY ->
            Component.translatable("hexcasting.mishap.abadoned_greatwork.locate_server_busy")
    }
}
