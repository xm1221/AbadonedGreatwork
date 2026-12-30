package cn.xm1221.abadoned_greatwork.block

import cn.xm1221.abadoned_greatwork.item.ItemTruthCrystal
import dev.architectury.event.events.common.LootEvent
import net.minecraft.world.level.storage.loot.LootPool
import net.minecraft.world.level.storage.loot.entries.LootItem
import net.minecraft.world.level.storage.loot.functions.SetNbtFunction
import net.minecraft.world.level.storage.loot.providers.number.ConstantValue

/**
 * 将预定义谜题真理水晶按遗迹梯度（主世界初阶 → 沙漠/下界中阶 → 伟业遗址/古城/末地高阶）
 * 注入本模组结构箱子战利品表。
 */
object Abadoned_greatworkLootInjector {

    /** 结构箱子路径（位于 minecraft:chests/ 下） → 各难度变体 [variant 0, variant 1, variant 2] 的权重 */
    private val CHEST_TIER_WEIGHTS: Map<String, IntArray> = mapOf(
        "chests/ruined_circles_overworld" to intArrayOf(5, 1, 0),
        "chests/ruined_circles_desert" to intArrayOf(1, 5, 1),
        "chests/ruined_circles_nether" to intArrayOf(1, 5, 1),
        "chests/abadoned_greatwork_room" to intArrayOf(1, 3, 3),
        "chests/abadoned_akasha" to intArrayOf(1, 3, 3),
        "chests/ruined_circles_shulk" to intArrayOf(0, 1, 5),
        "chests/ruined_circles_end" to intArrayOf(0, 1, 5),
    )

    fun register() {
        LootEvent.MODIFY_LOOT_TABLE.register { _, id, context, _ ->
            if (id.namespace != "minecraft") return@register
            val weights = CHEST_TIER_WEIGHTS[id.path] ?: return@register

            val stacks = TruthCrystalPuzzles.ALL
            if (stacks.isEmpty()) return@register

            val weighted = stacks.mapNotNull { stack ->
                val tier = (stack.item as? ItemTruthCrystal)?.lootTableIndex ?: 0
                val w = weights.getOrElse(tier) { 1 }
                if (w > 0) stack to w else null
            }.ifEmpty {
                stacks.map { it to 1 }
            }

            val pool = LootPool.lootPool()
                .setRolls(ConstantValue.exactly(1f))

            for ((stack, weight) in weighted) {
                val entry = LootItem.lootTableItem(stack.item).setWeight(weight)
                if (stack.hasTag()) {
                    entry.apply(SetNbtFunction.setTag(stack.tag!!))
                }
                pool.add(entry)
            }

            context.addPool(pool.build())
        }
    }
}
