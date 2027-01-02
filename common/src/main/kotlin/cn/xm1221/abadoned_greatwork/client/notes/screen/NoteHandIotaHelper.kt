package cn.xm1221.abadoned_greatwork.client.notes.screen

import at.petrak.hexcasting.api.casting.math.HexPattern
import at.petrak.hexcasting.api.item.IotaHolderItem
import at.petrak.hexcasting.common.items.magic.ItemPackagedHex
import at.petrak.hexcasting.common.lib.hex.HexIotaTypes
import at.petrak.hexcasting.xplat.IXplatAbstractions
import net.minecraft.client.Minecraft
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import net.minecraft.world.item.ItemStack

/**
 * 客户端手持物品 Iota / 图案读取辅助（严格 Tag-Only，绝不在客户端反序列化实体/世界 Iota）。
 *
 * 读取优先级：副手优先、主手其次（与咒法学施法/紫晶羽笔主手执笔的使用习惯一致）。
 */
object NoteHandIotaHelper {

    private const val MAX_EXTRACT_DEPTH = 4
    private const val MAX_EXTRACT_COUNT = 64

    /** 从单个原始 Iota NBT 标签中提取图案（支持单一图案与嵌套列表，严格 Tag-Only）。 */
    fun extractPatternsFromIotaTag(tag: CompoundTag, maxCount: Int = MAX_EXTRACT_COUNT): List<HexPattern> {
        val out = ArrayList<HexPattern>()
        collectPatterns(tag, depth = 0, limit = maxCount.coerceAtLeast(1), out = out)
        return out
    }

    private fun collectPatterns(tag: CompoundTag, depth: Int, limit: Int, out: MutableList<HexPattern>) {
        if (depth > MAX_EXTRACT_DEPTH || out.size >= limit) return
        val typeId = tag.getString(HexIotaTypes.KEY_TYPE)
        when (typeId) {
            "hexcasting:pattern" -> {
                if (tag.contains(HexIotaTypes.KEY_DATA, Tag.TAG_COMPOUND.toInt())) {
                    val data = tag.getCompound(HexIotaTypes.KEY_DATA)
                    runCatching { HexPattern.fromNBT(data) }.getOrNull()?.let { out.add(it) }
                }
            }
            "hexcasting:list" -> {
                if (tag.contains(HexIotaTypes.KEY_DATA, Tag.TAG_LIST.toInt())) {
                    val list = tag.getList(HexIotaTypes.KEY_DATA, Tag.TAG_COMPOUND.toInt())
                    for (i in 0 until list.size) {
                        if (out.size >= limit) break
                        collectPatterns(list.getCompound(i), depth + 1, limit, out)
                    }
                }
            }
        }
    }

    /** 从物品栈读取原始 Iota NBT（兼容核心、法术书、卷轴、石板及任意实现 IotaHolder 的附属物品）。 */
    fun readIotaTagFromStack(stack: ItemStack): CompoundTag? {
        if (stack.isEmpty) return null
        val holder = runCatching { IXplatAbstractions.INSTANCE.findDataHolder(stack) }.getOrNull()
        val fromCap = runCatching { holder?.readIotaTag() }.getOrNull()
        if (fromCap != null) return fromCap.copy()
        val item = stack.item
        if (item is IotaHolderItem) {
            return runCatching { item.readIotaTag(stack) }.getOrNull()?.copy()
        }
        return null
    }

    /** 从物品栈提取图案列表（支持 IotaHolderItem 与 ItemPackagedHex）。 */
    fun extractPatternsFromStack(stack: ItemStack, maxCount: Int = MAX_EXTRACT_COUNT): List<HexPattern> {
        if (stack.isEmpty) return emptyList()
        val iotaTag = readIotaTagFromStack(stack)
        if (iotaTag != null) {
            val fromIota = extractPatternsFromIotaTag(iotaTag, maxCount)
            if (fromIota.isNotEmpty()) return fromIota
        }
        if (stack.item is ItemPackagedHex) {
            val root = stack.tag ?: return emptyList()
            if (root.contains(ItemPackagedHex.TAG_PROGRAM, Tag.TAG_LIST.toInt())) {
                val list = root.getList(ItemPackagedHex.TAG_PROGRAM, Tag.TAG_COMPOUND.toInt())
                val out = ArrayList<HexPattern>()
                for (i in 0 until list.size) {
                    if (out.size >= maxCount) break
                    collectPatterns(list.getCompound(i), depth = 0, limit = maxCount, out = out)
                }
                if (out.isNotEmpty()) return out
            }
        }
        return emptyList()
    }

    /** 从玩家手中（副手优先，其次主手）提取图案列表。 */
    fun readHeldPatterns(maxCount: Int = MAX_EXTRACT_COUNT): List<HexPattern> {
        val player = Minecraft.getInstance().player ?: return emptyList()
        val off = extractPatternsFromStack(player.offhandItem, maxCount)
        if (off.isNotEmpty()) return off
        return extractPatternsFromStack(player.mainHandItem, maxCount)
    }

    /** 从玩家手中（副手优先，其次主手）读取原始 Iota NBT（Tag-Only）。 */
    fun readHeldIotaTag(): CompoundTag? {
        val player = Minecraft.getInstance().player ?: return null
        readIotaTagFromStack(player.offhandItem)?.let { return it }
        return readIotaTagFromStack(player.mainHandItem)
    }
}
