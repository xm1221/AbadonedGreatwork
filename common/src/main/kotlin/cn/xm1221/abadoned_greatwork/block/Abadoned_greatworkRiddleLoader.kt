package cn.xm1221.abadoned_greatwork.block

import com.google.gson.Gson
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.TagParser
import net.minecraft.server.packs.resources.ResourceManager
import java.io.InputStreamReader

/**
 * 数据驱动的谜题加载器。
 * 从 `data/<ns>/riddles/` 读取谜题定义，解析 SNBT 字符串为 [CompoundTag]。
 */
object Abadoned_greatworkRiddleLoader {

    data class RawRiddle(
        val name_key: String = "",
        val input0: String = "",
        val input1: String = "",
        val input2: String = "",
        val output0: String = "",
        val output1: String = "",
        val output2: String = "",
        val inputs: List<String> = emptyList(),
        val outputs: List<String> = emptyList(),
        val length_limit: Int = 0,
        val variant: Int = -1,
        /** 完整 ItemStack NBT（SNBT 字符串）。若不为空，优先使用此字段，忽略其他结构化字段。 */
        val nbt: String = "",
        /** 可选关联的思索知识点场景 ID 列表（只提示前置思路，不剧透答案）。 */
        val ponder_hints: List<String> = emptyList(),
    ) {
        /** 是否使用完整 NBT 模式 */
        // 兜底按可空处理：目前 Gson 会走 Kotlin 生成的全默认无参构造，缺失字段会取默认值；
        // 但若以后新增「无默认值」的字段，Gson 会写入 null，这里保持判空以免触发 NPE。
        val isRawNbt: Boolean get() = !nbt.isNullOrBlank()

        fun nbtTag(): CompoundTag? = parseTag(nbt)

        fun getAllInputTags(): List<CompoundTag> {
            if (!inputs.isNullOrEmpty()) {
                return inputs.mapNotNull(::parseTag)
            }
            return listOfNotNull(parseTag(input0), parseTag(input1), parseTag(input2))
        }

        fun getAllOutputTags(): List<CompoundTag> {
            if (!outputs.isNullOrEmpty()) {
                return outputs.mapNotNull(::parseTag)
            }
            return listOfNotNull(parseTag(output0), parseTag(output1), parseTag(output2))
        }

        fun input0Tag(): CompoundTag? = parseTag(input0)
        fun input1Tag(): CompoundTag? = parseTag(input1)
        fun output0Tag(): CompoundTag? = parseTag(output0)
        fun output1Tag(): CompoundTag? = parseTag(output1)

        private fun parseTag(snbt: String?): CompoundTag? {
            if (snbt.isNullOrBlank()) return null
            return try {
                TagParser.parseTag(snbt) as? CompoundTag
            } catch (e: Exception) {
                cn.xm1221.abadoned_greatwork.Abadoned_greatwork.LOGGER.error(
                    "Failed to parse riddle SNBT: {}",
                    e.message,
                )
                null
            }
        }
    }

    private val gson = Gson()
    private var cached: List<RawRiddle>? = null

    val riddles: List<RawRiddle> get() {
        cached?.let { return it }
        cached = load()
        return cached ?: emptyList()
    }

    fun reload(resourceManager: ResourceManager) {
        val result = mutableListOf<RawRiddle>()
        val resources = resourceManager.listResources("riddles") { it.path.endsWith(".json") }
        for ((id, resource) in resources) {
            try {
                resource.open().use { stream ->
                    val riddle = gson.fromJson(InputStreamReader(stream, Charsets.UTF_8), RawRiddle::class.java)
                    if (riddle != null) result.add(riddle)
                }
            } catch (e: Exception) {
                cn.xm1221.abadoned_greatwork.Abadoned_greatwork.LOGGER.warn(
                    "Failed to load riddle {}: {}",
                    id,
                    e.message,
                )
            }
        }
        if (result.isNotEmpty()) {
            cached = result
            TruthCrystalPuzzles.invalidateCache()
        }
    }

    private fun load(): List<RawRiddle> {
        val result = mutableListOf<RawRiddle>()
        val prefix = "data/abadoned_greatwork/riddles/"
        try {
            val classLoader = javaClass.classLoader
            val urls = classLoader.getResources(prefix) ?: return result
            while (urls.hasMoreElements()) {
                val url = urls.nextElement()
                if (url.protocol == "jar") {
                    val conn = url.openConnection()
                    val jarFile = (conn as? java.net.JarURLConnection)?.jarFile
                    jarFile?.entries()?.asIterator()?.forEach { entry ->
                        val name = entry.name
                        if (name.startsWith(prefix) && name.endsWith(".json")) {
                            jarFile.getInputStream(entry).use { stream ->
                                val riddle = gson.fromJson(InputStreamReader(stream, Charsets.UTF_8), RawRiddle::class.java)
                                if (riddle != null) result.add(riddle)
                            }
                        }
                    }
                } else {
                    java.io.File(url.toURI()).listFiles()?.forEach { file ->
                        if (file.name.endsWith(".json")) {
                            val riddle = gson.fromJson(file.reader(Charsets.UTF_8), RawRiddle::class.java)
                            if (riddle != null) result.add(riddle)
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // ignore
        }
        return result
    }
}
