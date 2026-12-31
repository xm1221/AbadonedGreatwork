package cn.xm1221.abadoned_greatwork.client.ponder

import at.petrak.hexcasting.api.HexAPI
import at.petrak.hexcasting.common.lib.hex.HexActions
import cn.xm1221.abadoned_greatwork.client.notes.patchouli.UserNoteBookInjector
import cn.xm1221.abadoned_greatwork.notes.ClientNoteLibrary
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import dev.architectury.platform.Platform
import net.minecraft.client.Minecraft
import net.minecraft.client.resources.language.I18n
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import vazkii.patchouli.client.book.BookCategory
import vazkii.patchouli.client.book.BookContents
import vazkii.patchouli.client.book.BookEntry
import vazkii.patchouli.client.book.ClientBookRegistry
import vazkii.patchouli.common.book.BookRegistry
import java.util.Locale

/**
 * 可选《帕秋莉手册》（Patchouli）《咒术笔记》检索与直达兼容层。
 *
 * 严格遵循可选依赖隔离契约：外部只应调用本对象，
 * 所有 `vazkii.patchouli.*` 类引用全部隔离在 [PonderPatchouliBridge] 内并仅于 `Platform.isModLoaded("patchouli")` 时加载。
 */
object PonderPatchouliCompat {

    data class ManualHit(
        val entryId: ResourceLocation,
        val pageIndex: Int,
        val entryName: String,
        val snippet: String,
        val opId: String?,
        val patternSigs: List<String>,
        val searchText: String,
    )

    fun isAvailable(): Boolean = Platform.isModLoaded("patchouli")

    fun invalidateCache() {
        if (isAvailable()) {
            PonderPatchouliBridge.invalidate()
        }
    }

    fun searchManual(query: String): List<ManualHit> {
        if (!isAvailable()) return emptyList()
        return PonderPatchouliBridge.searchText(query)
    }

    fun searchByPattern(sig: String, actionId: ResourceLocation?): List<ManualHit> {
        if (!isAvailable()) return emptyList()
        return PonderPatchouliBridge.searchByPattern(sig, actionId)
    }

    fun openManualPage(entryId: ResourceLocation, pageIndex: Int) {
        if (!isAvailable()) return
        PonderPatchouliBridge.openPage(entryId, pageIndex)
    }

    fun getManualBookStack(): ItemStack {
        if (!isAvailable()) return ItemStack.EMPTY
        return PonderPatchouliBridge.getBookStack()
    }

    fun cacheVersion(): Int {
        if (!isAvailable()) return 0
        return PonderPatchouliBridge.cacheVersion()
    }

    fun refreshLocks() {
        if (isAvailable()) {
            PonderPatchouliBridge.refreshLocks()
        }
    }
}

private object PonderPatchouliBridge {

    private val HEXBOOK_ID: ResourceLocation = HexAPI.modLoc("thehexbook")
    private val PATCHOULI_BREAK_REGEX = Regex("""\$\((?:br2?|li|p)[^)]*\)""")
    private val PATCHOULI_TAG_REGEX = Regex("""\$\([^)]*\)|/\$""")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private var cachedHits: List<PonderPatchouliCompat.ManualHit>? = null
    private var cachedLang: String = ""
    private var cachedContentsRef: BookContents? = null
    private var version: Int = 0

    fun getBookStack(): ItemStack =
        BookRegistry.INSTANCE.books[HEXBOOK_ID]?.bookItem?.takeUnless { it.isEmpty }
            ?: ItemStack(Items.BOOK)

    fun cacheVersion(): Int = version

    fun invalidate() {
        cachedHits = null
        cachedLang = ""
        cachedContentsRef = null
        version++
    }

    fun refreshLocks() {
        BookRegistry.INSTANCE.books[HEXBOOK_ID]?.reloadLocks(false)
    }

    private fun ensureIndex(): List<PonderPatchouliCompat.ManualHit> {
        if (ClientNoteLibrary.dirtyForBook) {
            UserNoteBookInjector.refreshBookIfNeeded()
        }
        val book = BookRegistry.INSTANCE.books[HEXBOOK_ID] ?: return emptyList()
        val contents = book.contents ?: return emptyList()
        val currentLang = runCatching { Minecraft.getInstance().languageManager.selected }.getOrDefault("")
        val existing = cachedHits
        if (existing != null && cachedLang == currentLang && cachedContentsRef === contents) {
            return existing
        }

        val out = ArrayList<PonderPatchouliCompat.ManualHit>()
        // 遍历全部条目（含子分类），不在建索引时过滤锁定状态，改为查询时按当前解锁/创造状态动态判定
        val allEntries = if (contents.entries.isNotEmpty()) {
            contents.entries.values
        } else {
            contents.categories.values.flatMap { it.entries }
        }
        val seenEntries = LinkedHashSet<ResourceLocation>()
        for (entry in allEntries) {
            if (!seenEntries.add(entry.id)) continue
            val entryName = entry.name.string
            val entryId = entry.id
            val isUserNote = UserNoteBookInjector.isUserNote(entryId)
            val pages = entry.pages
            for (pi in pages.indices) {
                val root = pages[pi].sourceObject ?: continue
                val sb = StringBuilder(entryName).append(' ')
                var pageOpId: String? = null
                val sigs = LinkedHashSet<String>()

                val ty = root.strOrEmpty("type")
                if (root.has("op_id") && root.get("op_id").isJsonPrimitive) {
                    val op = root.get("op_id").asString
                    pageOpId = op
                    sb.append(op).append(' ')
                    val actName = resolveText("hexcasting.action.$op")
                    if (actName != "hexcasting.action.$op") {
                        sb.append(actName).append(' ')
                    }
                    val bookActName = resolveText("hexcasting.action.book.$op")
                    if (bookActName != "hexcasting.action.book.$op") {
                        sb.append(bookActName).append(' ')
                    }
                    ResourceLocation.tryParse(op)?.let { rl ->
                        runCatching { HexActions.REGISTRY.get(rl)?.prototype()?.anglesSignature() }
                            .getOrNull()
                            ?.takeIf { it.isNotEmpty() }
                            ?.let {
                                sigs.add(it)
                                sb.append(it).append(' ')
                            }
                    }
                }

                if (root.has("patterns") && root.get("patterns").isJsonArray) {
                    for (el in root.getAsJsonArray("patterns")) {
                        if (el.isJsonObject) {
                            val obj = el.asJsonObject
                            if (obj.has("signature") && obj.get("signature").isJsonPrimitive) {
                                val sig = obj.get("signature").asString
                                if (sig.isNotEmpty()) {
                                    sigs.add(sig)
                                    sb.append(sig).append(' ')
                                }
                            }
                        }
                    }
                }

                val headerTxt = extractJsonText(root.get("header"), translate = !isUserNote)
                val titleTxt = extractJsonText(root.get("title"), translate = !isUserNote)
                val bodyTxt = extractJsonText(root.get("text"), translate = !isUserNote)
                val inTxt = if (ty == "hexcasting:pattern") extractJsonText(root.get("input"), translate = !isUserNote) else ""
                val outTxt = if (ty == "hexcasting:pattern") extractJsonText(root.get("output"), translate = !isUserNote) else ""

                if (headerTxt.isNotEmpty()) sb.append(headerTxt).append(' ')
                if (titleTxt.isNotEmpty()) sb.append(titleTxt).append(' ')
                if (inTxt.isNotEmpty()) sb.append(inTxt).append(' ')
                if (outTxt.isNotEmpty()) sb.append(outTxt).append(' ')
                if (bodyTxt.isNotEmpty()) sb.append(bodyTxt).append(' ')

                val rawPreview = when {
                    bodyTxt.isNotEmpty() -> bodyTxt
                    headerTxt.isNotEmpty() -> headerTxt
                    titleTxt.isNotEmpty() -> titleTxt
                    pageOpId != null -> resolveText("hexcasting.action.$pageOpId")
                    else -> ""
                }
                val snippet = cleanPatchouliMarkup(rawPreview)
                out.add(
                    PonderPatchouliCompat.ManualHit(
                        entryId = entryId,
                        pageIndex = pi,
                        entryName = entryName,
                        snippet = snippet,
                        opId = pageOpId,
                        patternSigs = sigs.toList(),
                        searchText = cleanPatchouliMarkup(sb.toString()).lowercase(Locale.ROOT),
                    )
                )
            }
        }
        cachedHits = out
        cachedLang = currentLang
        cachedContentsRef = contents
        version++
        return out
    }

    private fun isEntryHiddenOrLocked(entry: BookEntry): Boolean {
        if (entry.isLocked || entry.shouldHide()) return true
        var cat: BookCategory? = entry.category
        while (cat != null) {
            if (cat.isLocked || cat.shouldHide()) return true
            cat = cat.parentCategory
        }
        return false
    }

    private fun visibleIndex(): List<PonderPatchouliCompat.ManualHit> {
        val all = ensureIndex()
        if (all.isEmpty()) return emptyList()
        // 与 Patchouli 自身保持一致（不按创造模式绕过进度锁），严格过滤条目与祖先分类的锁定/隐藏状态
        val entries = BookRegistry.INSTANCE.books[HEXBOOK_ID]?.contents?.entries ?: return emptyList()
        return all.filter { hit ->
            val entry = entries[hit.entryId] ?: return@filter false
            !isEntryHiddenOrLocked(entry)
        }
    }

    fun searchText(query: String): List<PonderPatchouliCompat.ManualHit> {
        val all = visibleIndex()
        val terms = query.trim().lowercase(Locale.ROOT).split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
        if (terms.isEmpty()) return all
        return all.filter { hit -> terms.all { hit.searchText.contains(it) } }
    }

    private fun matchesActionName(searchText: String, name: String): Boolean {
        if (name.length < 2) return false
        return if (name.all { it.code < 128 }) {
            Regex("\\b${Regex.escape(name)}\\b").containsMatchIn(searchText)
        } else {
            searchText.contains(name)
        }
    }

    fun searchByPattern(sig: String, actionId: ResourceLocation?): List<PonderPatchouliCompat.ManualHit> {
        val all = visibleIndex()
        val actStr = actionId?.toString()
        val actName = if (actionId != null) {
            resolveText("hexcasting.action.$actionId").lowercase(Locale.ROOT)
        } else {
            null
        }
        val bookActName = if (actionId != null) {
            resolveText("hexcasting.action.book.$actionId").lowercase(Locale.ROOT)
        } else {
            null
        }

        val ordered = LinkedHashSet<PonderPatchouliCompat.ManualHit>()
        // 1) op_id 精确命中
        if (actStr != null) {
            all.filterTo(ordered) { it.opId == actStr }
        }
        // 2) 图案角度签名精确命中
        if (sig.isNotEmpty()) {
            all.filterTo(ordered) { it.patternSigs.contains(sig) }
        }
        // 3) 动作本地化名称引用命中（纯 ASCII 词边界匹配，避免短英文词误命中正文）
        if (actName != null && !actName.startsWith("hexcasting.action.")) {
            all.filterTo(ordered) { matchesActionName(it.searchText, actName) }
        }
        if (bookActName != null && !bookActName.startsWith("hexcasting.action.book.")) {
            all.filterTo(ordered) { matchesActionName(it.searchText, bookActName) }
        }
        return ordered.toList()
    }

    fun openPage(entryId: ResourceLocation, pageIndex: Int) {
        // 实测 Patchouli BookContents.setTopEntry(entry, page) 内部会将 page 除以 2 转为 spread，因此直接传入 pageIndex
        ClientBookRegistry.INSTANCE.displayBookGui(HexAPI.modLoc("thehexbook"), entryId, pageIndex)
    }

    private fun JsonObject.strOrEmpty(key: String): String =
        if (has(key) && get(key).isJsonPrimitive) get(key).asString else ""

    private fun resolveText(key: String): String =
        if (I18n.exists(key)) I18n.get(key) else key

    private fun extractJsonText(el: JsonElement?, translate: Boolean): String {
        if (el == null || el.isJsonNull) return ""
        if (el.isJsonPrimitive) {
            val p = el.asJsonPrimitive
            return if (p.isString) {
                val s = p.asString
                if (translate) resolveText(s) else s
            } else {
                p.toString()
            }
        }
        if (el.isJsonObject) {
            val o = el.asJsonObject
            if (o.has("translate") && o.get("translate").isJsonPrimitive) {
                return resolveText(o.get("translate").asString)
            }
            if (o.has("text") && o.get("text").isJsonPrimitive) {
                return o.get("text").asString
            }
            return o.toString()
        }
        return el.toString()
    }

    private fun cleanPatchouliMarkup(raw: String): String =
        raw.replace("%%", "%")
            .replace(PATCHOULI_BREAK_REGEX, " ")
            .replace(PATCHOULI_TAG_REGEX, "")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
}
