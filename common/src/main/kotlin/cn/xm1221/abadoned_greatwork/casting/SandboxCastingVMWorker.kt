package cn.xm1221.abadoned_greatwork.casting

import at.petrak.hexcasting.api.casting.PatternShapeMatch
import at.petrak.hexcasting.api.casting.castables.SpellAction
import at.petrak.hexcasting.api.casting.eval.CastResult
import at.petrak.hexcasting.api.casting.eval.ResolvedPatternType
import at.petrak.hexcasting.api.casting.eval.vm.CastingVM
import at.petrak.hexcasting.api.casting.eval.vm.SpellContinuation
import at.petrak.hexcasting.api.casting.iota.Iota
import at.petrak.hexcasting.api.casting.iota.PatternIota
import at.petrak.hexcasting.common.casting.PatternRegistryManifest
import at.petrak.hexcasting.common.lib.hex.HexEvalSounds
import at.petrak.hexcasting.xplat.IXplatAbstractions
import cn.xm1221.MieLib.worker.CastingVMCall
import cn.xm1221.MieLib.worker.CastingVMWorker
import cn.xm1221.abadoned_greatwork.casting.actions.notes.OpNoteDelete
import cn.xm1221.abadoned_greatwork.casting.actions.notes.OpNoteImport
import cn.xm1221.abadoned_greatwork.ponder.sim.PonderCastEnv
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel

/**
 * 沙箱施法保护（通过 MieLib [cn.xm1221.MieLib.registry.CastingVMHook] 注册，替代旧 `PatternIotaMixin`）：
 * - 仅对 [TestCastingEnv]（真理水晶验证）与 [PonderCastEnv]（问天预模拟）生效，正常施法零开销、零副作用；
 * - 处于转义（`escapeNext`）或内省括号（`parenCount > 0`）期间将图案按数据压栈，不误拦；
 * - 拦截实际执行的 [SpellAction] 以及会改写玩家持久数据的笔记写删动作，防止沙箱泄漏到真实世界。
 */
object SandboxCastingVMWorker : CastingVMWorker(isAfter = false, priority = -100) {

    override fun execute(
        iota: Iota,
        world: ServerLevel,
        cont: SpellContinuation,
        call: CastingVMCall,
        vm: CastingVM,
    ): CastingVMCall {
        val env = vm.env
        if (env !is TestCastingEnv && env !is PonderCastEnv) return call
        if (vm.image.escapeNext || vm.image.parenCount > 0) return call
        if (iota !is PatternIota) return call

        val lookup = PatternRegistryManifest.matchPattern(iota.pattern, env, false)
        val key = when (lookup) {
            is PatternShapeMatch.Normal -> lookup.key
            is PatternShapeMatch.PerWorld -> lookup.key
            else -> return call
        }

        val action = IXplatAbstractions.INSTANCE.getActionRegistry().get(key)?.action() ?: return call
        if (action is SpellAction || action is OpNoteImport || action is OpNoteDelete) {
            env.printMessage(Component.translatable("abandoned_greatwork.test.mishap"))
            call.cancel(
                CastResult(
                    iota,
                    cont,
                    null,
                    emptyList(),
                    ResolvedPatternType.ERRORED,
                    HexEvalSounds.MISHAP,
                )
            )
        }
        return call
    }
}
