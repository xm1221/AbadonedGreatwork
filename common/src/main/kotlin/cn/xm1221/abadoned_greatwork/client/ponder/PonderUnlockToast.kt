package cn.xm1221.abadoned_greatwork.client.ponder

import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.components.toasts.Toast
import net.minecraft.client.gui.components.toasts.ToastComponent
import net.minecraft.network.chat.Component
import net.minecraft.util.Mth
import net.minecraft.world.item.ItemStack

/**
 * 类似原版进度（AdvancementToast）的「问天」章节解锁右上角弹出提示。
 *
 * 复用原版 `Toast.TEXTURE`（160×32）与原版 `AdvancementToast` 的两段式长标题淡入排版：
 * - 单行描述：顶部显示紫色标题（问天新章解锁），下方显示白色章节名或批量计数；
 * - 多行描述：前 1.5 秒显示标题，随后平滑淡入完整折行文本；
 * - 左侧 `(8, 8)` 渲染章节物品图标，并由 `ToastComponent` 自动播放原版弹出/收起音效。
 */
class PonderUnlockToast(
    private val header: Component,
    private val body: Component,
    private val icon: ItemStack,
) : Toast {

    companion object {
        private const val DISPLAY_TIME_MS = 5000.0
        private const val HEADER_COLOR_RGB = 0xFF88FF // 与原版挑战进度相同的紫晶高亮色
    }

    override fun render(
        guiGraphics: GuiGraphics,
        toastComponent: ToastComponent,
        timeSinceLastVisible: Long,
    ): Toast.Visibility {
        guiGraphics.blit(Toast.TEXTURE, 0, 0, 0, 0, width(), height())

        val font = toastComponent.minecraft.font
        val lines = font.split(body, 125)
        if (lines.size <= 1) {
            guiGraphics.drawString(font, header, 30, 7, HEADER_COLOR_RGB or 0xFF000000.toInt(), false)
            if (lines.isNotEmpty()) {
                guiGraphics.drawString(font, lines[0], 30, 18, 0xFFFFFFFF.toInt(), false)
            }
        } else {
            val phaseMs = 1500L
            val fadeMs = 300.0f
            if (timeSinceLastVisible < phaseMs) {
                val alpha = Mth.floor(
                    Mth.clamp((phaseMs - timeSinceLastVisible).toFloat() / fadeMs, 0.0f, 1.0f) * 255.0f
                ) shl 24 or 0x04000000
                guiGraphics.drawString(font, header, 30, 12, HEADER_COLOR_RGB or alpha, false)
            } else {
                val alpha = Mth.floor(
                    Mth.clamp((timeSinceLastVisible - phaseMs).toFloat() / fadeMs, 0.0f, 1.0f) * 252.0f
                ) shl 24 or 0x04000000
                var y = height() / 2 - lines.size * font.lineHeight / 2
                for (line in lines) {
                    guiGraphics.drawString(font, line, 30, y, 0x00FFFFFF or alpha, false)
                    y += font.lineHeight
                }
            }
        }

        if (!icon.isEmpty) {
            guiGraphics.renderFakeItem(icon, 8, 8)
        }

        return if (timeSinceLastVisible.toDouble() >= DISPLAY_TIME_MS * toastComponent.notificationDisplayTimeMultiplier) {
            Toast.Visibility.HIDE
        } else {
            Toast.Visibility.SHOW
        }
    }
}
