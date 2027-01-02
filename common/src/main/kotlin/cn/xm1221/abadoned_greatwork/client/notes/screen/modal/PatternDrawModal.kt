package cn.xm1221.abadoned_greatwork.client.notes.screen.modal

import at.petrak.hexcasting.api.casting.eval.ResolvedPatternType
import at.petrak.hexcasting.api.casting.math.HexCoord
import at.petrak.hexcasting.api.casting.math.HexPattern
import at.petrak.hexcasting.api.mod.HexConfig
import at.petrak.hexcasting.client.gui.GuiSpellcasting
import at.petrak.hexcasting.common.lib.HexSounds
import cn.xm1221.MieLib.client.mielib
import cn.xm1221.abadoned_greatwork.client.gui.skin.BaseSkinModal
import cn.xm1221.abadoned_greatwork.client.gui.skin.SkinButton
import cn.xm1221.abadoned_greatwork.client.gui.skin.SkinRenderer
import cn.xm1221.abadoned_greatwork.client.notes.screen.NoteHandIotaHelper
import cn.xm1221.abadoned_greatwork.client.notes.screen.NoteVisualHelpers
import com.mojang.blaze3d.systems.RenderSystem
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.network.chat.Component
import net.minecraft.util.Mth
import net.minecraft.world.InteractionHand
import net.minecraft.world.phys.Vec2
import org.lwjgl.glfw.GLFW
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * 嵌入原生六边形法杖网格（`GuiSpellcasting` + MieLib `SpellcastingGuiAccess`）的手绘图案弹窗。
 *
 * 参考万法之杖 `HexGridPanel` / `StaffDrawScreen`：
 * - 每帧 `driveDrag` 兜底（兼容 Forge 包装屏、ASCode 内嵌宿主与点击切换绘图模式）；
 * - 顶部图标工具栏提供 `-` / `+` / 居中 / 从手中导入 / 清空，同时支持滚轮缩放与右键/中键平移；
 * - 重新起笔自动清除旧图案占位，ESC 优先取消未完成笔划。
 */
class PatternDrawModal(
    private val initialPattern: HexPattern?,
    onDismiss: () -> Unit,
    private val onConfirm: (HexPattern) -> Unit,
) : BaseSkinModal(
    title = Component.translatable("abadoned_greatwork.notes.draw.title"),
    regionKey = "pattern_draw_modal",
    defaultW = 288,
    defaultH = 212,
    onDismiss = onDismiss,
) {
    private var spellcasting: GuiSpellcasting? = null
    private var capturedPattern: HexPattern? = initialPattern
    private var confirmBtn: SkinButton? = null
    private var centerBtn: SkinButton? = null
    private var importBtn: SkinButton? = null
    private var clearBtn: SkinButton? = null

    private var modalScreenW: Int = 0
    private var modalScreenH: Int = 0

    private var hexSize: Float = 18f
    private var panX: Float = 0f
    private var panY: Float = 0f
    private var mouseHeld: Boolean = false
    private var panning: Boolean = false

    private val tbY: Int get() = winY + 24
    private val padX: Int get() = winX + 10
    private val padY: Int get() = winY + 43
    private val padW: Int get() = winW - 20
    private val padH: Int get() = (winH - 70).coerceAtLeast(64)

    override fun init(screenW: Int, screenH: Int) {
        modalScreenW = screenW
        modalScreenH = screenH
        super.init(screenW, screenH)
    }

    override fun buildContent() {
        val mc = Minecraft.getInstance()
        val initW = maxOf(modalScreenW, mc.window.guiScaledWidth).coerceAtLeast(winW + 16)
        val initH = maxOf(modalScreenH, mc.window.guiScaledHeight).coerceAtLeast(winH + 16)

        val sc = GuiSpellcasting(InteractionHand.MAIN_HAND, ArrayList(), emptyList(), null, 0)
        sc.init(mc, initW, initH)
        stopSound()

        val access = sc.mielib()
        access.setTickEnabled(false)
        access.setSendPatternPackets(false)
        access.setKeepOpenOnStackClear(true)
        access.setOnDrawPattern { pattern ->
            capturedPattern = pattern
            syncButtonStates()
            access.setLastPatternType(ResolvedPatternType.EVALUATED)
        }
        spellcasting = sc
        mouseHeld = false
        panning = false
        updateViewport()

        // 顶部图标工具栏：[-] [18] [+] [居中图标] [导入图标] ... [清空图标]
        addWidget(
            SkinButton({ skin }, winX + 10, tbY, 16, 16, Component.literal("-"), "button") {
                adjustZoom(-2f)
            }
        )
        addWidget(
            SkinButton({ skin }, winX + 54, tbY, 16, 16, Component.literal("+"), "button") {
                adjustZoom(2f)
            }
        )
        centerBtn = addWidget(
            SkinButton({ skin }, winX + 74, tbY, 16, 16, Component.empty(), "button") {
                panX = 0f
                panY = 0f
                updateViewport()
            }
        )
        importBtn = addWidget(
            SkinButton({ skin }, winX + 94, tbY, 16, 16, Component.empty(), "button", "icon.import") {
                importFromHand()
            }
        )
        clearBtn = addWidget(
            SkinButton({ skin }, winX + winW - 26, tbY, 16, 16, Component.empty(), "button", "icon.delete") {
                spellcasting?.mielib()?.let {
                    it.cancelStroke()
                    it.clearPatterns()
                }
                capturedPattern = null
                mouseHeld = false
                syncButtonStates()
            }
        )

        // 底部确认栏
        val btnY = winY + winH - 23
        addWidget(
            SkinButton({ skin }, winX + winW - 134, btnY, 58, 16, Component.translatable("abadoned_greatwork.notes.btn.cancel"), "button") {
                dismiss()
            }
        )
        confirmBtn = addWidget(
            SkinButton({ skin }, winX + winW - 72, btnY, 62, 16, Component.translatable("abadoned_greatwork.notes.btn.confirm"), "button_accent") {
                val result = capturedPattern ?: return@SkinButton
                dismiss()
                onConfirm(result)
            }
        )
        syncButtonStates()
    }

    private fun syncButtonStates() {
        val hasPattern = capturedPattern != null
        val hasStrokes = spellcasting?.mielib()?.let { it.patterns.isNotEmpty() || it.isStrokeActive } == true
        confirmBtn?.active = hasPattern
        clearBtn?.active = hasPattern || hasStrokes
        importBtn?.active = NoteHandIotaHelper.readHeldPatterns(1).isNotEmpty()
    }

    private fun updateViewport() {
        val sc = spellcasting ?: return
        sc.mielib().setViewport(
            hexSize,
            Vec2(padX + padW / 2f + panX, padY + padH / 2f + panY),
        )
    }

    private fun adjustZoom(delta: Float) {
        hexSize = Mth.clamp(hexSize + delta, MIN_HEX_SIZE, MAX_HEX_SIZE)
        updateViewport()
    }

    private fun importFromHand() {
        val first = NoteHandIotaHelper.readHeldPatterns(1).firstOrNull() ?: return
        spellcasting?.mielib()?.let {
            it.cancelStroke()
            it.clearPatterns()
        }
        capturedPattern = first
        mouseHeld = false
        syncButtonStates()
    }

    override fun tick() {
        syncButtonStates()
    }

    override fun renderContent(graphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTicks: Float) {
        val mc = Minecraft.getInstance()
        val font = mc.font
        val s = skin

        // 格距读数（位于 - 与 + 之间）
        SkinRenderer.drawSprite(graphics, s, "sub_panel", winX + 27, tbY + 1, 26, 14)
        SkinRenderer.drawCenteredNoShadow(
            graphics,
            font,
            "${hexSize.roundToInt()}",
            winX + 40,
            tbY + 4,
            s.color("text", 0xFF_F2EBF9.toInt()),
        )

        SkinRenderer.drawSprite(graphics, s, "sub_panel", padX, padY, padW, padH)

        val sc = spellcasting
        val pat = capturedPattern
        graphics.enableScissor(padX + 2, padY + 2, padX + padW - 2, padY + padH - 2)
        if (sc != null) {
            renderLatticeDots(graphics, sc)
        }
        // 刷新延迟缓冲，确保格点画在即时模式渲染的图案线条下方
        graphics.flush()

        val access = sc?.mielib()
        if (pat != null && access != null && access.patterns.isEmpty() && !access.isStrokeActive) {
            NoteVisualHelpers.renderHexPattern(
                graphics = graphics,
                pattern = pat,
                x = padX + 16,
                y = padY + 10,
                w = padW - 32,
                h = padH - 20,
                stroke = 2.8,
                hexSize = hexSize.toDouble(),
                key = "abw_draw_init",
            )
            graphics.flush()
        }

        if (sc != null) {
            try {
                sc.render(graphics, mouseX, mouseY, partialTicks)
            } finally {
                RenderSystem.enableCull()
                RenderSystem.enableDepthTest()
                RenderSystem.defaultBlendFunc()
            }
        }
        graphics.disableScissor()

        driveDrag(mouseX, mouseY)

        if (pat != null) {
            val sigText = Component.translatable(
                "abadoned_greatwork.notes.draw.captured",
                pat.startDir.name,
                pat.anglesSignature().ifEmpty { "-" },
            ).string
            val maxW = (winW - 150).coerceAtLeast(40)
            graphics.drawString(
                font,
                font.plainSubstrByWidth(sigText, maxW),
                winX + 10,
                winY + winH - 19,
                s.color("ok", 0xFF_78E092.toInt()),
                false,
            )
        }
    }

    override fun renderOverlay(graphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTicks: Float) {
        val s = skin
        val font = Minecraft.getInstance().font

        // 在居中图标按钮上绘制 8x8 像素准星（与万法之杖 CENTER_RESET 一致）
        centerBtn?.let { btn ->
            val cx = btn.x + btn.width / 2
            val cy = btn.y + btn.height / 2
            val col = s.color("button_text", 0xFF_F4EEFC.toInt())
            graphics.fill(cx - 4, cy, cx - 1, cy + 1, col)
            graphics.fill(cx + 2, cy, cx + 5, cy + 1, col)
            graphics.fill(cx, cy - 4, cx + 1, cy - 1, col)
            graphics.fill(cx, cy + 2, cx + 1, cy + 5, col)
            graphics.fill(cx, cy, cx + 1, cy + 1, col)
        }

        val tip = when {
            centerBtn?.isMouseOver(mouseX.toDouble(), mouseY.toDouble()) == true ->
                Component.translatable("abadoned_greatwork.notes.draw.center")
            importBtn?.isMouseOver(mouseX.toDouble(), mouseY.toDouble()) == true ->
                Component.translatable("abadoned_greatwork.notes.draw.import_hand")
            clearBtn?.isMouseOver(mouseX.toDouble(), mouseY.toDouble()) == true ->
                Component.translatable("abadoned_greatwork.notes.draw.clear")
            else -> null
        }
        if (tip != null) {
            graphics.renderComponentTooltip(font, listOf(tip), mouseX, mouseY)
        }
    }

    private fun renderLatticeDots(graphics: GuiGraphics, sc: GuiSpellcasting) {
        val corners = arrayOf(
            sc.pxToCoord(Vec2(padX.toFloat(), padY.toFloat())),
            sc.pxToCoord(Vec2((padX + padW).toFloat(), padY.toFloat())),
            sc.pxToCoord(Vec2(padX.toFloat(), (padY + padH).toFloat())),
            sc.pxToCoord(Vec2((padX + padW).toFloat(), (padY + padH).toFloat())),
        )
        var q0 = Int.MAX_VALUE
        var q1 = Int.MIN_VALUE
        var r0 = Int.MAX_VALUE
        var r1 = Int.MIN_VALUE
        for (c in corners) {
            if (c.q < q0) q0 = c.q
            if (c.q > q1) q1 = c.q
            if (c.r < r0) r0 = c.r
            if (c.r > r1) r1 = c.r
        }
        for (q in (q0 - 1)..(q1 + 1)) {
            for (r in (r0 - 1)..(r1 + 1)) {
                val p = sc.coordToPx(HexCoord(q, r))
                val ix = p.x.roundToInt()
                val iy = p.y.roundToInt()
                if (ix in (padX + 4)..(padX + padW - 5) && iy in (padY + 4)..(padY + padH - 5)) {
                    graphics.fill(ix - 1, iy - 1, ix + 1, iy + 1, 0x3A_A896CE)
                }
            }
        }
    }

    /**
     * 每帧驱动嵌套 `GuiSpellcasting` 续线：
     * 独立全屏优先用 `mouseHandler` 亚像素坐标，内嵌宿主（坐标经缩放平移）用本地 `mouseX`/`mouseY`。
     */
    private fun driveDrag(mouseX: Int, mouseY: Int) {
        val sc = spellcasting ?: return
        val access = sc.mielib()
        val toggleMode = HexConfig.client().clickingTogglesDrawing()
        val shouldDriveDrag = mouseHeld && !panning && !toggleMode
        val shouldDriveToggle = toggleMode && access.isStrokeActive && !panning
        if (!shouldDriveDrag && !shouldDriveToggle) return
        if (mouseX < -1000 || mouseY < -1000) return

        val mc = Minecraft.getInstance()
        val win = mc.window
        val mh = mc.mouseHandler
        val rawX = mh.xpos() * win.guiScaledWidth / win.screenWidth.coerceAtLeast(1)
        val rawY = mh.ypos() * win.guiScaledHeight / win.screenHeight.coerceAtLeast(1)
        val useRaw = abs(rawX - mouseX) <= 1.5 && abs(rawY - mouseY) <= 1.5
        val x = if (useRaw) rawX else mouseX.toDouble()
        val y = if (useRaw) rawY else mouseY.toDouble()

        if (shouldDriveDrag) {
            sc.mouseDragged(x, y, 0, 0.0, 0.0)
        } else {
            sc.mouseMoved(x, y)
        }
    }

    private fun isInsidePad(mx: Double, my: Double): Boolean =
        mx >= padX && mx < padX + padW && my >= padY && my < padY + padH

    override fun mouseClicked(mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (mouseX < winX || mouseX >= winX + winW || mouseY < winY || mouseY >= winY + winH) {
            return super.mouseClicked(mouseX, mouseY, button)
        }
        for (w in widgets.asReversed()) {
            if (w.mouseClicked(mouseX, mouseY, button)) {
                setModalFocus(w)
                return true
            }
        }
        if (isInsidePad(mouseX, mouseY)) {
            if (button == 1 || button == 2) {
                panning = true
                setModalFocus(null)
                return true
            }
            if (button == 0) {
                val sc = spellcasting
                if (sc != null) {
                    val access = sc.mielib()
                    if (!access.isStrokeActive && access.patterns.isNotEmpty()) {
                        access.clearPatterns()
                    }
                    mouseHeld = true
                    sc.mouseClicked(mouseX, mouseY, button)
                    syncButtonStates()
                }
                setModalFocus(null)
                return true
            }
        }
        setModalFocus(null)
        return true
    }

    override fun mouseMoved(mouseX: Double, mouseY: Double) {
        val sc = spellcasting ?: return
        if (mouseHeld || sc.mielib().isStrokeActive || isInsidePad(mouseX, mouseY)) {
            sc.mouseMoved(mouseX, mouseY)
        }
    }

    override fun mouseDragged(mouseX: Double, mouseY: Double, button: Int, dragX: Double, dragY: Double): Boolean {
        if (panning && (button == 1 || button == 2)) {
            panX += dragX.toFloat()
            panY += dragY.toFloat()
            updateViewport()
            return true
        }
        if (super.mouseDragged(mouseX, mouseY, button, dragX, dragY)) return true
        if (button == 0 && mouseHeld) {
            spellcasting?.mouseDragged(mouseX, mouseY, button, dragX, dragY)
            return true
        }
        return false
    }

    override fun mouseReleased(mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (button == 1 || button == 2) {
            val was = panning
            panning = false
            return was
        }
        val handledWidget = super.mouseReleased(mouseX, mouseY, button)
        if (button == 0 && mouseHeld) {
            mouseHeld = false
            spellcasting?.mouseReleased(mouseX, mouseY, button)
            syncButtonStates()
            return true
        }
        return handledWidget
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, delta: Double): Boolean {
        if (mouseX >= winX && mouseX < winX + winW && mouseY >= winY && mouseY < winY + winH && delta != 0.0) {
            adjustZoom(sign(delta).toFloat() * 2f)
            return true
        }
        return true
    }

    override fun keyPressed(keyCode: Int, scanCode: Int, modifiers: Int): Boolean {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            val sc = spellcasting
            if (sc != null && sc.mielib().isStrokeActive) {
                sc.mielib().cancelStroke()
                mouseHeld = false
                syncButtonStates()
                return true
            }
            dismiss()
            return true
        }
        if ((keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) && capturedPattern != null) {
            val res = capturedPattern!!
            dismiss()
            onConfirm(res)
            return true
        }
        return super.keyPressed(keyCode, scanCode, modifiers)
    }

    override fun onClose() {
        mouseHeld = false
        panning = false
        stopSound()
        spellcasting = null
    }

    private fun stopSound() {
        runCatching {
            Minecraft.getInstance().soundManager.stop(HexSounds.CASTING_AMBIANCE.location, null)
        }
    }

    companion object {
        private const val MIN_HEX_SIZE = 10f
        private const val MAX_HEX_SIZE = 40f
    }
}
