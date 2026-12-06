package cn.xm1221.abadoned_greatwork.registry

import cn.xm1221.abadoned_greatwork.Abadoned_greatwork
import cn.xm1221.abadoned_greatwork.item.ItemAmethystPen
import cn.xm1221.abadoned_greatwork.item.ItemEyeOfLocating
import cn.xm1221.abadoned_greatwork.item.ItemEyeOfTracking
import cn.xm1221.abadoned_greatwork.item.ItemEyeOfWaypoint
import cn.xm1221.abadoned_greatwork.item.ItemNoteScrap
import cn.xm1221.abadoned_greatwork.item.ItemTruthCrystal
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.Item
import net.minecraft.world.level.block.Block

/**
 * 物品注册器
 *
 * 负责注册本模组所有物品（含 BlockItem）。继承 [Abadoned_greatworkRegistrar]，
 * 使用 Minecraft 原版 Registries.ITEM 注册表。
 *
 * 与 [Abadoned_greatworkBlocks] 配合使用：方块注册器只注册 Block 本身，
 * BlockItem 需要在此注册器中单独注册。
 *
 * 使用示例：
 * ```kotlin
 * // 1. 注册普通物品
 * val myItem = Abadoned_greatworkItems.registerItem("my_item") {
 *     Item(Item.Properties())
 * }
 *
 * // 2. 为已注册方块注册 BlockItem
 * val myBlockItem = Abadoned_greatworkItems.registerBlockItem(myBlockEntry)
 *
 * // 3. 通过方块条目绑定方式（推荐，配合 registerBlockWithItem 使用）
 * val (blockEntry, itemSupplier) = Abadoned_greatworkBlocks.registerBlockWithItem("my_block") { ... }
 * val blockItemEntry = Abadoned_greatworkItems.registerItem(blockEntry.id) { itemSupplier() }
 * ```
 *
 * @see Abadoned_greatworkRegistrar 父类注册器框架
 * @see Abadoned_greatworkBlocks 方块注册器
 */
object Abadoned_greatworkItems : Abadoned_greatworkRegistrar<Item>(
    Registries.ITEM,
    { BuiltInRegistries.ITEM },
) {

    // ==================== 物品注册 ====================

    /** 真理水晶的 BlockItem */
    val TRUTH_CRYSTAL = registerBlockItem(Abadoned_greatworkBlocks.TRUTH_CRYSTAL)

    /** 多向导引石的 BlockItem */
    val MULTI_DIRECTRIX = registerBlockItem(Abadoned_greatworkBlocks.MULTI_DIRECTRIX)

    /** 多向导引石·核心的 BlockItem */
    val MULTI_DIRECTRIX_P = registerBlockItem(Abadoned_greatworkBlocks.MULTI_DIRECTRIX_P)

    /** 插接石板的 BlockItem */
    val PLUG_SLATE = registerBlockItem(Abadoned_greatworkBlocks.PLUG_SLATE)

    /** 队长发信石的 BlockItem */
    val WAVE_TRANSMITTER = registerBlockItem(Abadoned_greatworkBlocks.WAVE_TRANSMITTER)

    /** 谐振收信石的 BlockItem */
    val WAVE_RECEIVER = registerBlockItem(Abadoned_greatworkBlocks.WAVE_RECEIVER)

    /** 号角中继器的 BlockItem */
    val WAVE_REPEATER = registerBlockItem(Abadoned_greatworkBlocks.WAVE_REPEATER)

    /** 媒质池的 BlockItem */
    val MEDIA_POOL = registerBlockItem(Abadoned_greatworkBlocks.MEDIA_POOL)

    /** 域形切换件的 BlockItem */
    val AMBIT_SWITCH = registerBlockItem(Abadoned_greatworkBlocks.AMBIT_SWITCH)

    /** 域形锚点的 BlockItem */
    val AMBIT_ANCHOR = registerBlockItem(Abadoned_greatworkBlocks.AMBIT_ANCHOR)

    /** 板岩装饰与红石衍生方块的 BlockItem */
    val SLATE_DECO_BLOCKS = registerBlockItems(*Abadoned_greatworkBlocks.SLATE_DECO_BLOCKS.toTypedArray())

    /** 真理水晶（变体 0） */
    val TRUTH_CRYSTAL_0 = registerItem("item_truth_crystal_0", ItemTruthCrystal::create0)

    /** 真理水晶（变体 1） */
    val TRUTH_CRYSTAL_1 = registerItem("item_truth_crystal_1", ItemTruthCrystal::create1)

    /** 真理水晶（变体 2） */
    val TRUTH_CRYSTAL_2 = registerItem("item_truth_crystal_2", ItemTruthCrystal::create2)

    /** 探古之眼（可抛出，召唤狩猎之眼） */
    val EYE_OF_LOCATING = registerItem("eye_of_locating") { ItemEyeOfLocating(Item.Properties().stacksTo(16)) }

    /** 追踪之眼（可抛出，NBT 记录目标实体） */
    val EYE_OF_TRACKING = registerItem("eye_of_tracking") { ItemEyeOfTracking(Item.Properties().stacksTo(16)) }

    /** 路标之眼（可抛出，NBT 记录目标坐标） */
    val EYE_OF_WAYPOINT = registerItem("eye_of_waypoint") { ItemEyeOfWaypoint(Item.Properties().stacksTo(16)) }

    /** 紫水晶笔（打开个人笔记库与贴图驱动编辑器） */
    val AMETHYST_PEN = registerItem("amethyst_pen") { ItemAmethystPen(Item.Properties().stacksTo(1)) }

    /** 笔记残页（携带 NoteIota 的分享载体） */
    val NOTE_SCRAP = registerItem("note_scrap") { ItemNoteScrap(Item.Properties().stacksTo(1)) }

    /**
     * 注册一个普通物品。
     *
     * @param name 物品注册名，会自动补全为 [MODID]:[name] 格式的 ResourceLocation
     * @param itemSupplier 物品的懒加载工厂函数
     * @return 物品注册条目
     */
    fun registerItem(name: String, itemSupplier: () -> Item): RegistrarEntry<Item> =
        register(name, itemSupplier)

    /**
     * 为一个已注册的方块条目注册对应的 BlockItem。
     *
     * BlockItem 的注册 ID 与方块 ID 相同（这是 Minecraft 惯例）。
     *
     * @param blockEntry 来自 [Abadoned_greatworkBlocks] 的方块注册条目
     * @param properties BlockItem 的属性设置，默认使用默认属性
     * @return BlockItem 注册条目
     */
    fun registerBlockItem(
        blockEntry: RegistrarEntry<Block>,
        properties: Item.Properties = Item.Properties(),
    ): RegistrarEntry<Item> = register(blockEntry.id) {
        BlockItem(blockEntry.value, properties)
    }

    /**
     * 为多个方块条目批量注册 BlockItem。
     *
     * 所有 BlockItem 都使用默认的 [Item.Properties]。
     *
     * @param blockEntries 方块注册条目列表
     * @return BlockItem 注册条目列表
     */
    fun registerBlockItems(vararg blockEntries: RegistrarEntry<Block>): List<RegistrarEntry<Item>> =
        blockEntries.map { registerBlockItem(it) }
}
