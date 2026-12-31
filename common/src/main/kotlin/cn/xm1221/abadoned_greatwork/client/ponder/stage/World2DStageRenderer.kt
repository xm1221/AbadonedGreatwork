package cn.xm1221.abadoned_greatwork.client.ponder.stage

import cn.xm1221.abadoned_greatwork.api.tianwen.TianwenApi
import cn.xm1221.abadoned_greatwork.api.tianwen.TianwenStageRenderer
import cn.xm1221.abadoned_greatwork.client.ponder.PonderGuiDraw
import cn.xm1221.abadoned_greatwork.ponder.data.StepSnapshot
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.mojang.blaze3d.systems.RenderSystem
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.renderer.texture.TextureAtlasSprite
import net.minecraft.client.resources.language.I18n
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.Direction
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.minecraft.util.Mth
import net.minecraft.util.RandomSource
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.Property
import net.minecraft.world.phys.Vec2
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 内置「2D 横版侧视图（world_2d）」舞台渲染器。
 *
 * 核心特性：
 * - 使用 Minecraft 注册方块真实 16×16 贴图渲染横版剖面（支持 `layer < 0` 背景压暗景深、`drop`/`pop`/`break` 动画）；
 * - 支持 Q 版实体小纸人（[PaperDollRenderer]）跨步平滑插值移动、朝向、挥杖与手持物品；
 * - 支持咒法矢量叠加层：视线/射线（`rays` + 表面法向量）、范围圈/选区（`areas`）、高亮框（`highlights`）、脉冲连线（`links`）、爆炸/造光/破坏特效（`effects`）；
 * - 鼠标左键拖拽平移视角、滚轮缩放、双击复位，默认保留左侧施法栈栏并支持 `show_stack: false` 折叠。
 */
class World2DStageRenderer : TianwenStageRenderer {

    override val id: String = TianwenApi.STAGE_WORLD_2D
    override val hasLeftPanel: Boolean = true

    private var innerX = 0
    private var innerY = 0
    private var innerW = 240
    private var innerH = 180

    private var panX = 0f
    private var panY = 0f
    private var zoom = 1.0f
    private var userAdjustedCamera = false
    private var lastCameraStep = -1
    private var dragging = false
    private var lastClickMs = 0L

    private var hoveredTooltip: List<Component>? = null
    private val lastHitBoxes = ArrayList<PaperDollRenderer.HitBox>()
    private var cachedSnapshotsRef: List<StepSnapshot>? = null
    private var cachedStepIndex: Int = -1
    private var cachedWorld: AccumulatedWorld2D? = null

    private data class BlockEntry(
        val x: Int,
        val y: Int,
        val layer: Int,
        val state: BlockState,
        val animate: String = "none",
        val placedAtStep: Int = 0,
    )

    private data class RayEntry(
        val fromX: Float,
        val fromY: Float,
        val toX: Float,
        val toY: Float,
        val color: Int,
        val style: String,
        val animate: Boolean,
        val hitNormalX: Float?,
        val hitNormalY: Float?,
    )

    private data class AreaEntry(
        val shape: String,
        val cx: Float,
        val cy: Float,
        val radius: Float,
        val minX: Float,
        val minY: Float,
        val maxX: Float,
        val maxY: Float,
        val color: Int,
        val label: String,
    )

    private data class HighlightEntry(
        val x: Int,
        val y: Int,
        val color: Int,
    )

    private data class LinkEntry(
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float,
        val color: Int,
        val pulse: Boolean,
    )

    private data class EffectEntry(
        val kind: String,
        val x: Float,
        val y: Float,
        val radius: Float,
        val color: Int,
    )

    private data class UseItemEntry(
        val x: Float,
        val y: Float,
        val itemId: String,
    )

    private data class AccumulatedWorld2D(
        val blocks: Map<Triple<Int, Int, Int>, BlockEntry>,
        val entities: Map<String, PaperDollRenderer.EntityEntry>,
        val rays: List<RayEntry>,
        val areas: List<AreaEntry>,
        val highlights: List<HighlightEntry>,
        val links: List<LinkEntry>,
        val effects: List<EffectEntry>,
        val useItem: UseItemEntry?,
        val caption: String,
        val showStack: Boolean,
        val camCx: Float?,
        val camCy: Float?,
        val camZoom: Float?,
    )

    private data class ViewportTransform(
        val centerWorldX: Float,
        val centerWorldY: Float,
        val tilePx: Float,
        val originScreenX: Float,
        val originScreenY: Float,
    ) {
        fun worldToScreenX(wx: Float): Float = originScreenX + (wx - centerWorldX) * tilePx
        fun worldToScreenY(wy: Float): Float = originScreenY - (wy - centerWorldY) * tilePx
    }

    override fun shouldShowLeftPanel(snapshots: List<StepSnapshot>, currentStepIndex: Int): Boolean {
        val world = accumulateWorld(snapshots, currentStepIndex)
        return world.showStack
    }

    override fun onLayout(innerX: Int, innerY: Int, innerW: Int, innerH: Int) {
        this.innerX = innerX
        this.innerY = innerY
        this.innerW = innerW
        this.innerH = innerH
    }

    override fun renderStage(
        mc: Minecraft,
        font: Font,
        g: GuiGraphics,
        innerX: Int,
        innerY: Int,
        innerW: Int,
        innerH: Int,
        snapshots: List<StepSnapshot>,
        currentStepIndex: Int,
        stepTicks: Float,
        partialTick: Float,
        playing: Boolean,
        speed: Float,
        mouseX: Int,
        mouseY: Int,
    ) {
        this.innerX = innerX
        this.innerY = innerY
        this.innerW = innerW
        this.innerH = innerH
        hoveredTooltip = null
        lastHitBoxes.clear()

        val world = accumulateWorld(snapshots, currentStepIndex)
        if (currentStepIndex != lastCameraStep) {
            lastCameraStep = currentStepIndex
            if (!userAdjustedCamera) {
                world.camZoom?.let { zoom = it }
            }
        }

        val snap = snapshots.getOrNull(currentStepIndex)
        val strokeProg = if (snap != null) {
            val dt = if (playing || stepTicks < snap.strokeTicks) partialTick * speed else 0f
            ((stepTicks + dt) / snap.strokeTicks.coerceAtLeast(1)).coerceIn(0f, 1f)
        } else 1f
        val timeSec = (System.currentTimeMillis() % 100000L) / 1000f

        val vp = computeViewport(world)

        // 1. 微弱世界坐标网格与地面基准线 (y = 0)
        drawWorldGrid(g, vp)

        // 2. 背景层方块 (layer < 0，压暗做景深)
        val sortedBlocks = world.blocks.values.sortedBy { it.layer }
        for (blk in sortedBlocks) {
            if (blk.layer < 0) {
                drawBlock2D(mc, g, blk, vp, currentStepIndex, strokeProg, dim = true)
            }
        }

        // 3. 范围圈 / 选区框 (areas)
        for (area in world.areas) {
            drawArea(g, font, area, vp)
        }

        // 4. 主交互层方块 (layer == 0)
        var hoveredBlock: BlockEntry? = null
        for (blk in sortedBlocks) {
            if (blk.layer == 0) {
                val rect = drawBlock2D(mc, g, blk, vp, currentStepIndex, strokeProg, dim = false)
                if (mouseX in rect[0] until rect[2] && mouseY in rect[1] until rect[3]) {
                    hoveredBlock = blk
                }
            }
        }

        // 5. 实体小纸人
        for (ent in world.entities.values) {
            val (ex, ey) = PaperDollRenderer.interpolatePos(ent, strokeProg)
            val sx = vp.worldToScreenX(ex)
            val sy = vp.worldToScreenY(ey)
            val box = PaperDollRenderer.renderEntity(mc, font, g, ent, sx, sy, vp.tilePx, strokeProg, timeSec)
            lastHitBoxes.add(box)
            if (box.contains(mouseX, mouseY)) {
                val name = if (ent.label.isNotEmpty()) {
                    if (I18n.exists(ent.label)) I18n.get(ent.label) else ent.label
                } else {
                    ent.kind
                }
                hoveredTooltip = listOf(
                    Component.literal(name),
                    Component.literal(String.format("(%+.1f, %+.1f)", ex, ey)),
                )
            }
        }

        // 若未悬停到小纸人，再检查是否悬停在主层方块上
        if (hoveredTooltip == null && hoveredBlock != null) {
            hoveredTooltip = listOf(
                hoveredBlock.state.block.name,
                Component.literal("(${hoveredBlock.x}, ${hoveredBlock.y})"),
            )
        }

        // 6. 前景层方块 (layer > 0)
        for (blk in sortedBlocks) {
            if (blk.layer > 0) {
                drawBlock2D(mc, g, blk, vp, currentStepIndex, strokeProg, dim = false)
            }
        }

        // 7. 方块高亮框
        for (hl in world.highlights) {
            val bx = vp.worldToScreenX(hl.x.toFloat()).roundToInt()
            val by = vp.worldToScreenY((hl.y + 1).toFloat()).roundToInt()
            val sz = vp.tilePx.roundToInt().coerceAtLeast(8)
            val col = (0xEE shl 24) or (hl.color and 0xFFFFFF)
            drawPixelFrame(g, bx - 1, by - 1, sz + 2, sz + 2, col, thickness = 2)
        }

        // 8. 能量连线与脉冲 (links)
        val pulseFrac = ((System.currentTimeMillis() % 1400L) / 1400f)
        for (lnk in world.links) {
            val x1 = vp.worldToScreenX(lnk.x1).roundToInt()
            val y1 = vp.worldToScreenY(lnk.y1).roundToInt()
            val x2 = vp.worldToScreenX(lnk.x2).roundToInt()
            val y2 = vp.worldToScreenY(lnk.y2).roundToInt()
            val col = (0xDD shl 24) or (lnk.color and 0xFFFFFF)
            drawPixelLine(g, x1, y1, x2, y2, col, dashed = false)
            if (lnk.pulse) {
                val px = Mth.lerp(pulseFrac, x1.toFloat(), x2.toFloat()).roundToInt()
                val py = Mth.lerp(pulseFrac, y1.toFloat(), y2.toFloat()).roundToInt()
                g.fill(px - 3, py - 3, px + 4, py + 4, PonderGuiDraw.OUTLINE)
                g.fill(px - 2, py - 2, px + 3, py + 3, 0xFFFFEB8A.toInt())
            }
        }

        // 9. 视线与射线追踪向量 (rays)
        for (ray in world.rays) {
            val prog = if (ray.animate) strokeProg else 1f
            val x1 = vp.worldToScreenX(ray.fromX)
            val y1 = vp.worldToScreenY(ray.fromY)
            val tx = Mth.lerp(prog, ray.fromX, ray.toX)
            val ty = Mth.lerp(prog, ray.fromY, ray.toY)
            val x2 = vp.worldToScreenX(tx)
            val y2 = vp.worldToScreenY(ty)
            val col = (0xEE shl 24) or (ray.color and 0xFFFFFF)
            drawPixelLine(g, x1.roundToInt(), y1.roundToInt(), x2.roundToInt(), y2.roundToInt(), col, dashed = ray.style == "dashed")

            if (ray.style == "arrow" || (ray.style == "dashed" && prog >= 0.96f)) {
                drawArrowHead(g, x1, y1, x2, y2, col)
            }
            if (prog >= 0.96f && ray.hitNormalX != null && ray.hitNormalY != null) {
                val hx = vp.worldToScreenX(ray.toX)
                val hy = vp.worldToScreenY(ray.toY)
                val nx = vp.worldToScreenX(ray.toX + ray.hitNormalX * 0.75f)
                val ny = vp.worldToScreenY(ray.toY + ray.hitNormalY * 0.75f)
                drawPixelLine(g, hx.roundToInt(), hy.roundToInt(), nx.roundToInt(), ny.roundToInt(), PonderGuiDraw.TEXT_GOLD, dashed = false)
                drawArrowHead(g, hx, hy, nx, ny, PonderGuiDraw.TEXT_GOLD)
            }
        }

        // 10. 咒法世界特效 (explosion / light / break / particles)
        for (fx in world.effects) {
            drawEffect(g, fx, vp, strokeProg, timeSec)
        }

        // 11. 物品点击提示 (use_item)
        world.useItem?.let { ui ->
            val stack = PonderGuiDraw.resolveItemStack(ui.itemId)
            if (!stack.isEmpty) {
                val ux = vp.worldToScreenX(ui.x + 0.5f).roundToInt()
                val uy = vp.worldToScreenY(ui.y + 0.5f).roundToInt()
                val bob = (sin(timeSec * 5.2f) * 2.5f).roundToInt()
                g.renderItem(stack, ux - 8, uy - 20 + bob)
            }
        }

        // 12. 底部操作提示与图注
        g.drawString(
            font,
            I18n.get("hexponder.ui.world2d_hint"),
            innerX + 6,
            innerY + innerH - 12,
            0x889C8FC0.toInt(),
            false,
        )
        if (world.caption.isNotEmpty()) {
            val cap = if (I18n.exists(world.caption)) I18n.get(world.caption) else world.caption
            val cw = font.width(cap) + 10
            val capX = innerX + (innerW - cw) / 2
            val capY = innerY + innerH - 28
            PonderGuiDraw.drawRecessedBox(g, capX, capY, cw, 14, 0xCC120E1D.toInt())
            g.drawString(font, cap, capX + 5, capY + 3, PonderGuiDraw.TEXT_BODY, true)
        }
    }

    override fun renderOverlayTooltip(mc: Minecraft, font: Font, g: GuiGraphics, mouseX: Int, mouseY: Int) {
        hoveredTooltip?.let { lines ->
            g.renderComponentTooltip(font, lines, mouseX, mouseY)
        }
    }

    override fun resolveAnchorScreenPos(
        anchor: String,
        anchorQ: Int?,
        anchorR: Int?,
        innerX: Int,
        innerY: Int,
        innerW: Int,
        innerH: Int,
        snapshots: List<StepSnapshot>,
        currentStepIndex: Int,
    ): Vec2? {
        val world = accumulateWorld(snapshots, currentStepIndex)
        val vp = computeViewport(world)
        if (anchor == "entity" || anchor.startsWith("entity:")) {
            val targetId = anchor.removePrefix("entity:").takeIf { anchor.contains(":") }
            val ent = if (targetId != null) world.entities[targetId] else world.entities.values.firstOrNull()
            if (ent != null) {
                return Vec2(vp.worldToScreenX(ent.x), vp.worldToScreenY(ent.y + 1.0f))
            }
        }
        if ((anchor == "block" || anchor == "coord") && anchorQ != null && anchorR != null) {
            return Vec2(vp.worldToScreenX(anchorQ + 0.5f), vp.worldToScreenY(anchorR + 0.5f))
        }
        return null
    }

    override fun mouseClicked(mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (button == 0 && mouseX >= innerX && mouseX < innerX + innerW && mouseY >= innerY && mouseY < innerY + innerH) {
            val now = System.currentTimeMillis()
            if (now - lastClickMs < 260L) {
                userAdjustedCamera = false
                panX = 0f
                panY = 0f
                zoom = 1.0f
                lastClickMs = 0L
                return true
            }
            lastClickMs = now
            dragging = true
            return true
        }
        return false
    }

    override fun mouseDragged(mouseX: Double, mouseY: Double, button: Int, dragX: Double, dragY: Double): Boolean {
        if (dragging && button == 0) {
            userAdjustedCamera = true
            panX += dragX.toFloat()
            panY += dragY.toFloat()
            return true
        }
        return false
    }

    override fun mouseReleased(mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (dragging && button == 0) {
            dragging = false
            return true
        }
        return false
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, delta: Double): Boolean {
        if (mouseX >= innerX && mouseX < innerX + innerW && mouseY >= innerY && mouseY < innerY + innerH) {
            userAdjustedCamera = true
            zoom = (zoom + delta.toFloat() * 0.14f).coerceIn(0.45f, 2.6f)
            return true
        }
        return false
    }

    private fun computeViewport(world: AccumulatedWorld2D): ViewportTransform {
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY

        fun expand(x: Float, y: Float) {
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }

        for (b in world.blocks.values) {
            expand(b.x.toFloat(), b.y.toFloat())
            expand((b.x + 1).toFloat(), (b.y + 1).toFloat())
        }
        for (e in world.entities.values) {
            expand(e.x - 0.6f, e.y)
            expand(e.x + 0.6f, e.y + 1.8f)
        }
        for (r in world.rays) {
            expand(r.fromX, r.fromY)
            expand(r.toX, r.toY)
        }
        if (minX.isInfinite()) {
            minX = -2f; maxX = 6f; minY = 0f; maxY = 4f
        }

        val spanX = (maxX - minX).coerceAtLeast(3f)
        val spanY = (maxY - minY).coerceAtLeast(3f)
        val availW = (innerW - 44).coerceAtLeast(80).toFloat()
        val availH = (innerH - 56).coerceAtLeast(60).toFloat()
        val baseTile = min(availW / spanX, availH / spanY).coerceIn(14f, 40f)
        val tilePx = baseTile * zoom

        val cx = world.camCx ?: ((minX + maxX) * 0.5f)
        val cy = world.camCy ?: ((minY + maxY) * 0.5f)
        val ox = innerX + innerW * 0.5f + panX
        val oy = innerY + innerH * 0.52f + panY
        return ViewportTransform(cx, cy, tilePx, ox, oy)
    }

    private fun drawWorldGrid(g: GuiGraphics, vp: ViewportTransform) {
        val step = vp.tilePx
        if (step < 8f) return
        val x0 = innerX + 2
        val x1 = innerX + innerW - 2
        val y0 = innerY + 2
        val y1 = innerY + innerH - 2

        val startWorldX = kotlin.math.floor((x0 - vp.originScreenX) / step + vp.centerWorldX).toInt() - 1
        val endWorldX = kotlin.math.ceil((x1 - vp.originScreenX) / step + vp.centerWorldX).toInt() + 1
        for (wx in startWorldX..endWorldX) {
            val sx = vp.worldToScreenX(wx.toFloat()).roundToInt()
            if (sx in x0..x1) {
                g.fill(sx, y0, sx + 1, y1, if (wx == 0) 0x269D8EC4 else 0x129D8EC4)
            }
        }

        val startWorldY = kotlin.math.floor((vp.originScreenY - y1) / step + vp.centerWorldY).toInt() - 1
        val endWorldY = kotlin.math.ceil((vp.originScreenY - y0) / step + vp.centerWorldY).toInt() + 1
        for (wy in startWorldY..endWorldY) {
            val sy = vp.worldToScreenY(wy.toFloat()).roundToInt()
            if (sy in y0..y1) {
                g.fill(x0, sy, x1, sy + 1, if (wy == 0) 0x2E64C8FF else 0x129D8EC4)
            }
        }
    }

    private fun drawBlock2D(
        mc: Minecraft,
        g: GuiGraphics,
        blk: BlockEntry,
        vp: ViewportTransform,
        currentStepIndex: Int,
        strokeProg: Float,
        dim: Boolean,
    ): IntArray {
        var dropOffset = 0f
        var popScale = 1f
        var breaking = false
        if (blk.placedAtStep == currentStepIndex && strokeProg < 1f) {
            when (blk.animate) {
                "drop" -> dropOffset = (1f - strokeProg) * 0.85f
                "pop" -> popScale = 0.35f + 0.65f * strokeProg
                "break" -> breaking = true
            }
        }

        val fullSz = vp.tilePx
        val sz = (fullSz * popScale).roundToInt().coerceAtLeast(4)
        val bx = vp.worldToScreenX(blk.x + (1f - popScale) * 0.5f).roundToInt()
        val by = vp.worldToScreenY(blk.y + 1f - (1f - popScale) * 0.5f + dropOffset).roundToInt()

        val blockKey = BuiltInRegistries.BLOCK.getKey(blk.state.block).toString()
        val isWater = blk.state.`is`(Blocks.WATER)
        val isConjured = blockKey == "hexcasting:conjured_block"

        if (isConjured) {
            // 构筑方块为 BER 不可见模型，绘制通透的紫晶构筑体以防显示丢失贴图
            val alpha = if (breaking) ((1f - strokeProg * 0.6f) * 0x88).roundToInt().coerceIn(24, 0x88) else 0x78
            val fillCol = (alpha shl 24) or (if (dim) 0x4E3385 else 0x925CEB)
            val edgeCol = ((if (dim) 0x88 else 0xEE) shl 24) or 0xC89CFF
            g.fill(bx + 1, by + 1, bx + sz - 1, by + sz - 1, fillCol)
            drawPixelFrame(g, bx, by, sz, sz, edgeCol, thickness = 1)
            val midX = bx + sz / 2
            val midY = by + sz / 2
            g.fill(midX - 1, midY - 1, midX + 2, midY + 2, 0xCCF5E6FF.toInt())
        } else {
            val (sprite, baseTintCol) = resolveBlockSprite(mc, blk.state)
            val tintCol = if (isWater) 0xFF3F76E4.toInt() else baseTintCol
            val dimMul = if (dim) 0.55f else 1.0f
            val r = (((tintCol ushr 16) and 0xFF) / 255f) * dimMul
            val gr = (((tintCol ushr 8) and 0xFF) / 255f) * dimMul
            val b = ((tintCol and 0xFF) / 255f) * dimMul
            val baseAlpha = if (isWater) 0.78f else 1.0f
            val alpha = if (breaking) baseAlpha * (1f - strokeProg * 0.5f) else baseAlpha

            RenderSystem.enableBlend()
            RenderSystem.setShaderColor(r, gr, b, alpha)
            try {
                g.blit(bx, by, 0, sz, sz, sprite)
            } finally {
                RenderSystem.setShaderColor(1f, 1f, 1f, 1f)
            }

            // 轻量手绘像素描边（背景层淡描边，主层深色描边）
            drawPixelFrame(g, bx, by, sz, sz, if (dim) 0x88130F1B.toInt() else 0xCC0A0810.toInt(), thickness = 1)
        }
        if (breaking) {
            val crack = (sz * strokeProg * 0.4f).roundToInt()
            g.fill(bx + crack, by + crack, bx + sz - crack, by + sz - crack, 0x5508060D)
        }
        return intArrayOf(bx, by, bx + sz, by + sz)
    }

    private fun resolveBlockSprite(mc: Minecraft, state: BlockState): Pair<TextureAtlasSprite, Int> {
        val model = mc.blockRenderer.getBlockModel(state)
        val rng = RandomSource.create(42L)
        val quad = model.getQuads(state, Direction.SOUTH, rng).firstOrNull()
            ?: model.getQuads(state, Direction.NORTH, rng).firstOrNull()
            ?: model.getQuads(state, null, rng).firstOrNull()
        val sprite = quad?.sprite ?: model.particleIcon
        val tint = if (quad != null && quad.isTinted) {
            mc.blockColors.getColor(state, null, null, quad.tintIndex)
        } else {
            0xFFFFFF
        }
        return sprite to (0xFF000000.toInt() or (tint and 0xFFFFFF))
    }

    private fun drawArea(g: GuiGraphics, font: Font, area: AreaEntry, vp: ViewportTransform) {
        val fillCol = (0x24 shl 24) or (area.color and 0xFFFFFF)
        val edgeCol = (0xAA shl 24) or (area.color and 0xFFFFFF)
        if (area.shape == "rect") {
            val x0 = vp.worldToScreenX(area.minX).roundToInt()
            val y0 = vp.worldToScreenY(area.maxY).roundToInt()
            val x1 = vp.worldToScreenX(area.maxX).roundToInt()
            val y1 = vp.worldToScreenY(area.minY).roundToInt()
            val minX = min(x0, x1); val maxX = max(x0, x1)
            val minY = min(y0, y1); val maxY = max(y0, y1)
            g.fill(minX, minY, maxX, maxY, fillCol)
            drawPixelFrame(g, minX, minY, maxX - minX, maxY - minY, edgeCol, 1)
            if (area.label.isNotEmpty()) {
                val txt = if (I18n.exists(area.label)) I18n.get(area.label) else area.label
                g.drawString(font, txt, minX + 4, minY + 3, edgeCol, true)
            }
        } else {
            val cx = vp.worldToScreenX(area.cx).roundToInt()
            val cy = vp.worldToScreenY(area.cy).roundToInt()
            val rPx = (area.radius * vp.tilePx).roundToInt().coerceAtLeast(6)
            // 像素圆轮廓与稀疏半透明十字线填充
            val segs = 36
            var prevX = cx + rPx
            var prevY = cy
            for (i in 1..segs) {
                val a = (i / segs.toFloat()) * (Math.PI * 2.0)
                val nx = cx + (cos(a) * rPx).roundToInt()
                val ny = cy + (sin(a) * rPx).roundToInt()
                drawPixelLine(g, prevX, prevY, nx, ny, edgeCol, dashed = i % 2 == 0)
                prevX = nx
                prevY = ny
            }
            if (area.label.isNotEmpty()) {
                val txt = if (I18n.exists(area.label)) I18n.get(area.label) else area.label
                g.drawString(font, txt, cx - font.width(txt) / 2, cy - rPx - font.lineHeight - 2, edgeCol, true)
            }
        }
    }

    private fun drawEffect(g: GuiGraphics, fx: EffectEntry, vp: ViewportTransform, strokeProg: Float, timeSec: Float) {
        val cx = vp.worldToScreenX(fx.x).roundToInt()
        val cy = vp.worldToScreenY(fx.y).roundToInt()
        when (fx.kind.lowercase()) {
            "light" -> {
                val pulse = (4 + sin(timeSec * 6f) * 1.5f).roundToInt()
                val outer = (0x55 shl 24) or (fx.color and 0xFFFFFF)
                g.fill(cx - pulse - 3, cy - pulse - 3, cx + pulse + 3, cy + pulse + 3, outer)
                g.fill(cx - pulse, cy - pulse, cx + pulse, cy + pulse, (0xDD shl 24) or (fx.color and 0xFFFFFF))
                g.fill(cx - 2, cy - 2, cx + 2, cy + 2, 0xFFFFFFFF.toInt())
            }
            "explosion" -> {
                val rPx = ((fx.radius * vp.tilePx) * (0.35f + 0.65f * strokeProg)).roundToInt().coerceAtLeast(8)
                val alpha = ((1f - strokeProg * 0.45f) * 255f).roundToInt().coerceIn(80, 255)
                val ringCol = (alpha shl 24) or (fx.color and 0xFFFFFF)
                val segs = 24
                var prevX = cx + rPx
                var prevY = cy
                for (i in 1..segs) {
                    val a = (i / segs.toFloat()) * (Math.PI * 2.0)
                    val nx = cx + (cos(a) * rPx).roundToInt()
                    val ny = cy + (sin(a) * rPx).roundToInt()
                    drawPixelLine(g, prevX, prevY, nx, ny, ringCol, dashed = false)
                    prevX = nx
                    prevY = ny
                }
                for (k in 0 until 8) {
                    val a = (k / 8.0) * (Math.PI * 2.0) + timeSec * 0.4
                    val sx = cx + (cos(a) * rPx * 0.72).roundToInt()
                    val sy = cy + (sin(a) * rPx * 0.72).roundToInt()
                    g.fill(sx - 1, sy - 1, sx + 2, sy + 2, 0xFFFFE082.toInt())
                }
            }
            "break", "particles" -> {
                val spread = (vp.tilePx * (0.25f + 0.55f * strokeProg)).roundToInt().coerceAtLeast(6)
                for (k in 0 until 6) {
                    val a = k * 1.047 + timeSec * 1.2
                    val sx = cx + (cos(a) * spread).roundToInt()
                    val sy = cy + (sin(a) * spread).roundToInt()
                    g.fill(sx - 1, sy - 1, sx + 2, sy + 2, (0xEE shl 24) or (fx.color and 0xFFFFFF))
                }
            }
        }
    }

    private fun drawPixelFrame(g: GuiGraphics, x: Int, y: Int, w: Int, h: Int, col: Int, thickness: Int) {
        g.fill(x, y, x + w, y + thickness, col)
        g.fill(x, y + h - thickness, x + w, y + h, col)
        g.fill(x, y, x + thickness, y + h, col)
        g.fill(x + w - thickness, y, x + w, y + h, col)
    }

    private fun drawPixelLine(g: GuiGraphics, x0: Int, y0: Int, x1: Int, y1: Int, col: Int, dashed: Boolean) {
        val dx = abs(x1 - x0)
        val dy = abs(y1 - y0)
        val steps = max(dx, dy).coerceAtLeast(1)
        for (i in 0..steps) {
            if (dashed && (i / 4) % 2 == 1) continue
            val t = i.toFloat() / steps.toFloat()
            val px = Mth.lerp(t, x0.toFloat(), x1.toFloat()).roundToInt()
            val py = Mth.lerp(t, y0.toFloat(), y1.toFloat()).roundToInt()
            g.fill(px, py, px + 2, py + 2, col)
        }
    }

    private fun drawArrowHead(g: GuiGraphics, x1: Float, y1: Float, x2: Float, y2: Float, col: Int) {
        val dx = x2 - x1
        val dy = y2 - y1
        val len = sqrt(dx * dx + dy * dy)
        if (len < 3f) return
        val ux = dx / len
        val uy = dy / len
        val px = -uy
        val py = ux
        val tipX = x2.roundToInt()
        val tipY = y2.roundToInt()
        val b1x = (x2 - ux * 6f + px * 3.5f).roundToInt()
        val b1y = (y2 - uy * 6f + py * 3.5f).roundToInt()
        val b2x = (x2 - ux * 6f - px * 3.5f).roundToInt()
        val b2y = (y2 - uy * 6f - py * 3.5f).roundToInt()
        drawPixelLine(g, tipX, tipY, b1x, b1y, col, dashed = false)
        drawPixelLine(g, tipX, tipY, b2x, b2y, col, dashed = false)
    }

    private fun accumulateWorld(snapshots: List<StepSnapshot>, upTo: Int): AccumulatedWorld2D {
        if (cachedSnapshotsRef === snapshots && cachedStepIndex == upTo) {
            cachedWorld?.let { return it }
        }
        val blocks = LinkedHashMap<Triple<Int, Int, Int>, BlockEntry>()
        val entities = LinkedHashMap<String, PaperDollRenderer.EntityEntry>()
        var startIdx = upTo.coerceAtMost(snapshots.lastIndex).coerceAtLeast(0)
        while (startIdx > 0) {
            val s = snapshots[startIdx]
            if (s.stageId != id || s.clearCanvasBefore || s.stepType == "clear") break
            startIdx--
        }

        var rays: List<RayEntry> = emptyList()
        var areas: List<AreaEntry> = emptyList()
        var highlights: List<HighlightEntry> = emptyList()
        var links: List<LinkEntry> = emptyList()
        var effects: List<EffectEntry> = emptyList()
        var useItem: UseItemEntry? = null
        var caption = ""
        var showStack = true
        var camCx: Float? = null
        var camCy: Float? = null
        var camZoom: Float? = null

        for (i in startIdx..upTo.coerceAtMost(snapshots.lastIndex)) {
            val s = snapshots[i]
            if (s.stageId != id || s.stageDataJson.isBlank()) continue
            val obj = runCatching { JsonParser.parseString(s.stageDataJson).asJsonObject }.getOrNull() ?: continue

            if (obj.has("show_stack")) {
                showStack = obj.get("show_stack").asBoolean
            }
            if (obj.has("camera") && obj.get("camera").isJsonObject) {
                val c = obj.getAsJsonObject("camera")
                if (c.has("cx")) camCx = c.get("cx").asFloat
                if (c.has("cy")) camCy = c.get("cy").asFloat
                if (c.has("zoom")) camZoom = c.get("zoom").asFloat
            }
            if (obj.has("blocks") && obj.get("blocks").isJsonArray) {
                for (el in obj.getAsJsonArray("blocks")) {
                    if (!el.isJsonObject) continue
                    val bo = el.asJsonObject
                    val pos = bo.getAsJsonArray("pos") ?: continue
                    if (pos.size() < 2) continue
                    val x = pos[0].asInt
                    val y = pos[1].asInt
                    val layer = when {
                        bo.has("layer") -> bo.get("layer").asInt
                        pos.size() >= 3 -> pos[2].asInt
                        else -> 0
                    }
                    val blockId = bo.get("block")?.asString ?: "minecraft:air"
                    if (blockId == "minecraft:air") {
                        blocks.remove(Triple(x, y, layer))
                    } else {
                        val state = parseBlockState(blockId, bo.getAsJsonObject("props"))
                        val anim = bo.get("animate")?.asString ?: "none"
                        blocks[Triple(x, y, layer)] = BlockEntry(x, y, layer, state, anim, i)
                    }
                }
            }
            if (obj.has("entities") && obj.get("entities").isJsonArray) {
                for ((idx, el) in obj.getAsJsonArray("entities").withIndex()) {
                    if (!el.isJsonObject) continue
                    val eo = el.asJsonObject
                    val eid = eo.get("id")?.asString ?: "entity_$idx"
                    if (eo.has("remove") && eo.get("remove").asBoolean) {
                        entities.remove(eid)
                        continue
                    }
                    val prev = entities[eid]
                    val pos = eo.getAsJsonArray("pos")
                    val x = pos?.getOrNull(0)?.asFloat ?: prev?.x ?: 0f
                    val y = pos?.getOrNull(1)?.asFloat ?: prev?.y ?: 0f
                    val fromArr = eo.getAsJsonArray("from")
                    val fromX = fromArr?.getOrNull(0)?.asFloat ?: if (i == upTo && prev != null && (prev.x != x || prev.y != y)) prev.x else null
                    val fromY = fromArr?.getOrNull(1)?.asFloat ?: if (i == upTo && prev != null && (prev.x != x || prev.y != y)) prev.y else null
                    val aimArr = eo.getAsJsonArray("aim")
                    val aimX = aimArr?.getOrNull(0)?.asFloat ?: prev?.aimX
                    val aimY = aimArr?.getOrNull(1)?.asFloat ?: prev?.aimY
                    val facingRight = when (eo.get("facing")?.asString?.lowercase()) {
                        "left" -> false
                        "right" -> true
                        else -> prev?.facingRight ?: true
                    }
                    val kind = eo.get("kind")?.asString ?: prev?.kind ?: "player"
                    val handItem = eo.get("hand_item")?.asString ?: prev?.handItem ?: ""
                    val itemId = eo.get("item")?.asString ?: prev?.itemId ?: ""
                    val pose = eo.get("pose")?.asString ?: prev?.pose ?: "idle"
                    val label = eo.get("label")?.asString ?: prev?.label ?: ""
                    val hl = if (eo.has("highlight")) parseHexColor(eo.get("highlight").asString, 0) else (prev?.highlightColor ?: 0)
                    entities[eid] = PaperDollRenderer.EntityEntry(
                        id = eid,
                        kind = kind,
                        x = x,
                        y = y,
                        fromX = if (i == upTo) fromX else null,
                        fromY = if (i == upTo) fromY else null,
                        facingRight = facingRight,
                        aimX = aimX,
                        aimY = aimY,
                        handItem = handItem,
                        itemId = itemId,
                        pose = pose,
                        label = label,
                        highlightColor = hl,
                        stepIndex = i,
                    )
                }
            }
            if (i == upTo) {
                caption = obj.get("caption")?.asString ?: ""
                rays = parseRays(obj)
                areas = parseAreas(obj)
                highlights = parseHighlights(obj)
                links = parseLinks(obj)
                effects = parseEffects(obj)
                useItem = parseUseItem(obj)
            }
        }
        val result = AccumulatedWorld2D(blocks, entities, rays, areas, highlights, links, effects, useItem, caption, showStack, camCx, camCy, camZoom)
        cachedSnapshotsRef = snapshots
        cachedStepIndex = upTo
        cachedWorld = result
        return result
    }

    private fun com.google.gson.JsonArray.getOrNull(index: Int): com.google.gson.JsonElement? =
        if (index in 0 until size()) get(index) else null

    private fun parseRays(obj: JsonObject): List<RayEntry> {
        val arr = obj.getAsJsonArray("rays") ?: return emptyList()
        val out = ArrayList<RayEntry>(arr.size())
        for (el in arr) {
            if (!el.isJsonObject) continue
            val o = el.asJsonObject
            val from = o.getAsJsonArray("from") ?: continue
            val to = o.getAsJsonArray("to") ?: continue
            if (from.size() < 2 || to.size() < 2) continue
            val col = parseHexColor(o.get("color")?.asString, 0xFFFECBE6.toInt())
            val style = o.get("style")?.asString ?: "dashed"
            val anim = o.get("animate")?.asBoolean ?: true
            val norm = o.getAsJsonArray("hit_normal")
            out.add(
                RayEntry(
                    fromX = from[0].asFloat,
                    fromY = from[1].asFloat,
                    toX = to[0].asFloat,
                    toY = to[1].asFloat,
                    color = col,
                    style = style,
                    animate = anim,
                    hitNormalX = norm?.getOrNull(0)?.asFloat,
                    hitNormalY = norm?.getOrNull(1)?.asFloat,
                )
            )
        }
        return out
    }

    private fun parseAreas(obj: JsonObject): List<AreaEntry> {
        val arr = obj.getAsJsonArray("areas") ?: return emptyList()
        val out = ArrayList<AreaEntry>(arr.size())
        for (el in arr) {
            if (!el.isJsonObject) continue
            val o = el.asJsonObject
            val shape = o.get("shape")?.asString ?: "circle"
            val center = o.getAsJsonArray("center")
            val minArr = o.getAsJsonArray("min")
            val maxArr = o.getAsJsonArray("max")
            val col = parseHexColor(o.get("color")?.asString, 0xFFB886FF.toInt())
            val lbl = o.get("label")?.asString ?: ""
            out.add(
                AreaEntry(
                    shape = shape,
                    cx = center?.getOrNull(0)?.asFloat ?: 0f,
                    cy = center?.getOrNull(1)?.asFloat ?: 0f,
                    radius = o.get("radius")?.asFloat ?: 2f,
                    minX = minArr?.getOrNull(0)?.asFloat ?: 0f,
                    minY = minArr?.getOrNull(1)?.asFloat ?: 0f,
                    maxX = maxArr?.getOrNull(0)?.asFloat ?: 1f,
                    maxY = maxArr?.getOrNull(1)?.asFloat ?: 1f,
                    color = col,
                    label = lbl,
                )
            )
        }
        return out
    }

    private fun parseHighlights(obj: JsonObject): List<HighlightEntry> {
        val arr = obj.getAsJsonArray("highlights") ?: return emptyList()
        val out = ArrayList<HighlightEntry>(arr.size())
        for (el in arr) {
            if (!el.isJsonObject) continue
            val o = el.asJsonObject
            val pos = o.getAsJsonArray("pos") ?: continue
            if (pos.size() < 2) continue
            val col = parseHexColor(o.get("color")?.asString, 0xFF64C8FF.toInt())
            out.add(HighlightEntry(pos[0].asInt, pos[1].asInt, col))
        }
        return out
    }

    private fun parseLinks(obj: JsonObject): List<LinkEntry> {
        val arr = obj.getAsJsonArray("links") ?: return emptyList()
        val out = ArrayList<LinkEntry>(arr.size())
        for (el in arr) {
            if (!el.isJsonObject) continue
            val o = el.asJsonObject
            val from = o.getAsJsonArray("from") ?: continue
            val to = o.getAsJsonArray("to") ?: continue
            if (from.size() < 2 || to.size() < 2) continue
            val col = parseHexColor(o.get("color")?.asString, 0xFFB886FF.toInt())
            val pulse = o.get("pulse")?.asBoolean ?: true
            out.add(LinkEntry(from[0].asFloat, from[1].asFloat, to[0].asFloat, to[1].asFloat, col, pulse))
        }
        return out
    }

    private fun parseEffects(obj: JsonObject): List<EffectEntry> {
        val arr = obj.getAsJsonArray("effects") ?: return emptyList()
        val out = ArrayList<EffectEntry>(arr.size())
        for (el in arr) {
            if (!el.isJsonObject) continue
            val o = el.asJsonObject
            val pos = o.getAsJsonArray("pos") ?: continue
            if (pos.size() < 2) continue
            val kind = o.get("kind")?.asString ?: "light"
            val radius = o.get("radius")?.asFloat ?: 1.5f
            val col = parseHexColor(o.get("color")?.asString, 0xFFFFF5B0.toInt())
            out.add(EffectEntry(kind, pos[0].asFloat, pos[1].asFloat, radius, col))
        }
        return out
    }

    private fun parseUseItem(obj: JsonObject): UseItemEntry? {
        val u = obj.getAsJsonObject("use_item") ?: return null
        val pos = u.getAsJsonArray("pos") ?: return null
        if (pos.size() < 2) return null
        val item = u.get("item")?.asString ?: return null
        return UseItemEntry(pos[0].asFloat, pos[1].asFloat, item)
    }

    private fun parseBlockState(blockId: String, props: JsonObject?): BlockState {
        val rl = ResourceLocation.tryParse(blockId) ?: return Blocks.STONE.defaultBlockState()
        val blk = BuiltInRegistries.BLOCK.get(rl)
        var state = blk.defaultBlockState()
        if (props != null) {
            val def = blk.stateDefinition
            for ((k, v) in props.entrySet()) {
                val prop = def.getProperty(k) ?: continue
                state = applyProperty(state, prop, v.asString)
            }
        }
        return state
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Comparable<T>> applyProperty(state: BlockState, prop: Property<T>, raw: String): BlockState {
        val parsed = prop.getValue(raw)
        return if (parsed.isPresent) state.setValue(prop, parsed.get()) else state
    }

    private fun parseHexColor(s: String?, fallback: Int): Int {
        if (s.isNullOrBlank()) return fallback
        val clean = s.removePrefix("#").removePrefix("0x")
        val v = clean.toLongOrNull(16)?.toInt() ?: return fallback
        return if (clean.length <= 6) (0xFF shl 24) or v else v
    }
}
