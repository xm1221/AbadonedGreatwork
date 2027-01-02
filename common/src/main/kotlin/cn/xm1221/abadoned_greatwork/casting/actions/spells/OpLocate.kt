package cn.xm1221.abadoned_greatwork.casting.actions.spells

import at.petrak.hexcasting.api.casting.RenderedSpell
import at.petrak.hexcasting.api.casting.castables.SpellAction
import at.petrak.hexcasting.api.casting.eval.CastingEnvironment
import at.petrak.hexcasting.api.casting.getVec3
import at.petrak.hexcasting.api.casting.iota.Iota
import at.petrak.hexcasting.api.casting.mishaps.MishapInvalidIota
import at.petrak.hexcasting.api.casting.mishaps.MishapNotEnoughArgs
import at.petrak.hexcasting.api.misc.MediaConstants
import cn.xm1221.abadoned_greatwork.casting.iota.BiomeIota
import cn.xm1221.abadoned_greatwork.entity.EyeOfLocating
import cn.xm1221.abadoned_greatwork.locating.LocatingService
import cn.xm1221.abadoned_greatwork.registry.Abadoned_greatworkItems
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.item.ItemStack

/**
 * 探古寻迹：接受一个 [BiomeIota]（目标）与一个向量 Iota（召唤位置），
 * 在指定坐标召唤一只先原地盘旋探寻、找到后再飞向目标群系/结构的探古之眼（找不到则碎裂）。
 *
 * 栈序（从栈顶）：向量（召唤位置）在下，BiomeIota（目标）在顶。
 */
class OpLocate : SpellAction {
    override val argc: Int
        get() = 2

    override fun execute(
        args: List<Iota>,
        env: CastingEnvironment
    ): SpellAction.Result {
        // 栈次顶（args[0]）：召唤位置（向量）
        val spawnPos = args.getVec3(0, 2)
        // 栈顶（args[1]）：目标（BiomeIota）
        val iota = args.getOrElse(1) { throw MishapNotEnoughArgs(2, args.size) }
        if (iota !is BiomeIota) throw MishapInvalidIota.ofType(iota, 0, "biome")

        // 召唤位置必须在施法范围内
        env.assertVecInRange(spawnPos)

        val level = env.world as ServerLevel
        val id = iota.id
        val isStructure = iota.isStructure
        val originBlock = BlockPos.containing(spawnPos)
        val ownerKey = env.castingEntity?.uuid?.let { LocatingService.ownerKeyForPlayer(it) }
            ?: LocatingService.ownerKeyForPos(level, originBlock)

        // 前置防 DoS 守卫：禁用 / 冷却中 / 单施法者已有在途搜索 / 全服并发已满时直接抛事故
        val guard = LocatingService.checkCanSubmit(level.server, ownerKey, isStructure)
        if (!guard.allowed && guard.reason != null) {
            throw MishapLocateBlocked(guard.reason, guard.remainingTicks)
        }

        return SpellAction.Result(
            object : RenderedSpell {
                override fun cast(env: CastingEnvironment) {
                    val castLevel = env.world as ServerLevel
                    // cast 阶段再次检查，防止单 tick 内同法术或并发路径绕过
                    val recheck = LocatingService.checkCanSubmit(castLevel.server, ownerKey, isStructure)
                    if (!recheck.allowed) {
                        return
                    }

                    val eye = EyeOfLocating(castLevel, spawnPos.x, spawnPos.y, spawnPos.z)
                    eye.setItem(ItemStack(Abadoned_greatworkItems.EYE_OF_LOCATING.value))
                    env.castingEntity?.uuid?.let { eye.setOwner(it) }
                    castLevel.addFreshEntity(eye)
                    eye.beginAsyncSearch(castLevel, originBlock, id, isStructure, ownerKey)
                }
            },
            MediaConstants.CRYSTAL_UNIT,
            listOf()
        )
    }
}
