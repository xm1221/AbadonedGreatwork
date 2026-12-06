package cn.xm1221.abadoned_greatwork.client.ponder.stage

import cn.xm1221.abadoned_greatwork.client.ponder.PonderGuiDraw
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.math.Axis
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.resources.DefaultPlayerSkin
import net.minecraft.client.resources.language.I18n
import net.minecraft.util.Mth
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 「问天」2D 侧视图 Q 版实体小纸人渲染器。
 *
 * 严格遵循 Minecraft 原生像素网格与 1px `#08060D` 描边语法：
 * - `player`：实时读取当前玩家皮肤头像（回退默认皮肤）+ Q 版像素躯干/四肢 + 可旋转挥杖手臂与手持原版物品；
 * - 内置实体纸片：`allay`、`arrow`、`villager`、`zombie`、`skeleton`、`slime`、`item`、`sentinel`、`wisp`、`tnt`。
 */
object PaperDollRenderer {

    data class EntityEntry(
        val id: String,
        val kind: String,
        val x: Float,
        val y: Float,
        val fromX: Float? = null,
        val fromY: Float? = null,
        val facingRight: Boolean = true,
        val aimX: Float? = null,
        val aimY: Float? = null,
        val handItem: String = "",
        val itemId: String = "",
        val pose: String = "idle",
        val label: String = "",
        val highlightColor: Int = 0,
        val stepIndex: Int = 0,
    )

    data class HitBox(
        val entity: EntityEntry,
        val minX: Int,
        val minY: Int,
        val maxX: Int,
        val maxY: Int,
        val centerX: Float,
        val headY: Float,
    ) {
        fun contains(mx: Int, my: Int): Boolean =
            mx in minX..maxX && my in minY..maxY
    }

    fun interpolatePos(entity: EntityEntry, strokeProg: Float): Pair<Float, Float> {
        val fx = entity.fromX ?: return entity.x to entity.y
        val fy = entity.fromY ?: return entity.x to entity.y
        val t = easeOutCubic(strokeProg.coerceIn(0f, 1f))
        return Mth.lerp(t, fx, entity.x) to Mth.lerp(t, fy, entity.y)
    }

    fun renderEntity(
        mc: Minecraft,
        font: Font,
        g: GuiGraphics,
        entity: EntityEntry,
        screenFootX: Float,
        screenFootY: Float,
        tilePx: Float,
        strokeProg: Float,
        timeSec: Float,
    ): HitBox {
        val sx = screenFootX.roundToInt()
        val sy = screenFootY.roundToInt()
        val u = (tilePx / 24f).coerceIn(0.6f, 2.2f)
        val hurtFlash = entity.pose == "hurt" && (sin(timeSec * 24f) > 0f)

        val (boxW, boxH) = when (entity.kind.lowercase()) {
            "arrow" -> (18f * u).roundToInt() to (12f * u).roundToInt()
            "item" -> (16f * u).roundToInt() to (18f * u).roundToInt()
            "slime" -> (18f * u).roundToInt() to (16f * u).roundToInt()
            "allay", "wisp", "sentinel" -> (18f * u).roundToInt() to (22f * u).roundToInt()
            "tnt" -> (18f * u).roundToInt() to (18f * u).roundToInt()
            else -> (20f * u).roundToInt() to (36f * u).roundToInt()
        }

        val minX = sx - boxW / 2
        val maxX = sx + boxW / 2
        val minY = sy - boxH
        val maxY = sy

        // 地面投影胶囊（飞行类仅在靠近地面时显示轻微阴影）
        if (entity.kind.lowercase() !in setOf("arrow", "wisp", "sentinel")) {
            val shadowW = (boxW * 0.55f).roundToInt().coerceAtLeast(6)
            g.fill(sx - shadowW, sy - 1, sx + shadowW, sy + 2, 0x66000000)
        }

        // 高亮框
        if (entity.highlightColor != 0) {
            val col = (0xEE shl 24) or (entity.highlightColor and 0xFFFFFF)
            drawOutlineRect(g, minX - 2, minY - 2, boxW + 4, boxH + 4, col)
        }

        val bob = when (entity.pose) {
            "walk" -> sin(timeSec * 12f) * 1.6f * u
            "cast" -> sin(timeSec * 5f) * 0.8f * u
            else -> sin(timeSec * 3f) * 0.7f * u
        }

        when (entity.kind.lowercase()) {
            "player" -> drawPlayerDoll(mc, g, entity, sx, sy, u, bob, timeSec, hurtFlash)
            "allay" -> drawAllayDoll(g, entity, sx, sy, u, timeSec)
            "arrow" -> drawArrowDoll(g, entity, sx, sy - (6f * u).roundToInt(), u)
            "villager" -> drawVillagerDoll(g, entity, sx, sy, u, bob, hurtFlash)
            "zombie" -> drawZombieDoll(g, entity, sx, sy, u, bob, hurtFlash)
            "skeleton" -> drawSkeletonDoll(g, entity, sx, sy, u, bob, hurtFlash)
            "slime" -> drawSlimeDoll(g, sx, sy, u, bob)
            "item" -> drawItemEntity(g, entity, sx, sy, u, timeSec)
            "sentinel" -> drawSentinelDoll(g, sx, sy - (12f * u).roundToInt(), u, timeSec)
            "wisp" -> drawWispDoll(g, sx, sy - (12f * u).roundToInt(), u, timeSec)
            "tnt" -> drawTntDoll(g, sx, sy, u, timeSec)
            else -> drawPlayerDoll(mc, g, entity, sx, sy, u, bob, timeSec, hurtFlash)
        }

        // 头顶小标签
        if (entity.label.isNotEmpty()) {
            val txt = if (I18n.exists(entity.label)) I18n.get(entity.label) else entity.label
            val tw = font.width(txt)
            val lx = sx - tw / 2
            val ly = minY - font.lineHeight - 4
            PonderGuiDraw.drawRecessedBox(g, lx - 3, ly - 1, tw + 6, font.lineHeight + 2, 0xCC120E1D.toInt())
            g.drawString(font, txt, lx, ly, PonderGuiDraw.TEXT_MAIN, true)
        }

        return HitBox(
            entity = entity,
            minX = minX,
            minY = minY,
            maxX = maxX,
            maxY = maxY,
            centerX = sx.toFloat(),
            headY = (minY + boxH * 0.28f),
        )
    }

    private fun drawPlayerDoll(
        mc: Minecraft,
        g: GuiGraphics,
        entity: EntityEntry,
        sx: Int,
        sy: Int,
        u: Float,
        bob: Float,
        timeSec: Float,
        hurtFlash: Boolean,
    ) {
        val by = (sy + bob).roundToInt()
        val dir = if (entity.facingRight) 1 else -1

        val legH = (11f * u).roundToInt().coerceAtLeast(6)
        val torsoH = (12f * u).roundToInt().coerceAtLeast(7)
        val headSize = (13f * u).roundToInt().coerceAtLeast(9)
        val legW = (5f * u).roundToInt().coerceAtLeast(3)
        val torsoW = (10f * u).roundToInt().coerceAtLeast(6)

        val walkSwing = if (entity.pose == "walk") (sin(timeSec * 12f) * 2.5f * u).roundToInt() else 0

        // 后腿 & 前腿
        drawPixelRect(g, sx - legW / 2 - dir - walkSwing / 2, by - legH, legW, legH, if (hurtFlash) 0xFFCC4444.toInt() else 0xFF2B2D52.toInt())
        drawPixelRect(g, sx - legW / 2 + dir + walkSwing / 2, by - legH, legW, legH, if (hurtFlash) 0xFFFF6666.toInt() else 0xFF3E437A.toInt())

        // 躯干（深紫咒法袍 + 紫晶腰带）
        val torsoY = by - legH - torsoH + 1
        val tunicCol = if (hurtFlash) 0xFFE05252.toInt() else 0xFF5C3D99.toInt()
        drawPixelRect(g, sx - torsoW / 2, torsoY, torsoW, torsoH, tunicCol)
        g.fill(sx - torsoW / 2 + 1, torsoY + torsoH - 4, sx + torsoW / 2 - 1, torsoY + torsoH - 2, PonderGuiDraw.AMETHYST_BRIGHT)

        // Q 版皮肤头（64x64 皮肤贴图 UV: 正面 8,8 -> 8x8；帽子层 40,8 -> 8x8）
        val headX = sx - headSize / 2
        val headY = torsoY - headSize + 1
        g.fill(headX - 1, headY - 1, headX + headSize + 1, headY + headSize + 1, PonderGuiDraw.OUTLINE)
        val skinLoc = mc.player?.skinTextureLocation ?: DefaultPlayerSkin.getDefaultSkin()
        if (hurtFlash) {
            RenderSystem.setShaderColor(1f, 0.45f, 0.45f, 1f)
        }
        try {
            val uOff = if (entity.facingRight) 8f else 16f
            val uW = if (entity.facingRight) 8 else -8
            val hatOff = if (entity.facingRight) 40f else 48f
            g.blit(skinLoc, headX, headY, headSize, headSize, uOff, 8f, uW, 8, 64, 64)
            RenderSystem.enableBlend()
            g.blit(skinLoc, headX, headY, headSize, headSize, hatOff, 8f, uW, 8, 64, 64)
        } finally {
            if (hurtFlash) {
                RenderSystem.setShaderColor(1f, 1f, 1f, 1f)
            }
        }

        // 手臂与手持物品（根据 aim 或 pose 旋转）
        val shoulderX = sx + dir * (torsoW / 4)
        val shoulderY = torsoY + (3f * u).roundToInt()
        val aimAngleDeg = computeAimAngleDeg(entity, timeSec)
        val armLen = (10f * u).roundToInt().coerceAtLeast(6)
        val armThick = (4f * u).roundToInt().coerceAtLeast(3)

        val pose = g.pose()
        pose.pushPose()
        pose.translate(shoulderX.toFloat(), shoulderY.toFloat(), 5f)
        pose.mulPose(Axis.ZP.rotationDegrees(aimAngleDeg))
        drawPixelRect(g, 0, -armThick / 2, armLen, armThick, if (hurtFlash) 0xFFFF6666.toInt() else 0xFF7D56C2.toInt())

        if (entity.handItem.isNotEmpty() && !entity.handItem.equals("none", ignoreCase = true)) {
            val stack = PonderGuiDraw.resolveItemStack(entity.handItem)
            if (!stack.isEmpty) {
                val itemScale = (0.72f * u).coerceIn(0.45f, 1.25f)
                pose.pushPose()
                pose.translate((armLen + 2).toFloat(), 0f, 2f)
                if (!entity.facingRight) {
                    // 朝左时旋转修正，使法杖尖朝向前方
                    pose.mulPose(Axis.ZP.rotationDegrees(45f))
                } else {
                    pose.mulPose(Axis.ZP.rotationDegrees(-15f))
                }
                pose.scale(itemScale, itemScale, 1f)
                g.renderItem(stack, -8, -8)
                pose.popPose()
            }
        }
        pose.popPose()
    }

    private fun computeAimAngleDeg(entity: EntityEntry, timeSec: Float): Float {
        if (entity.aimX != null && entity.aimY != null && (entity.aimX != 0f || entity.aimY != 0f)) {
            // 屏幕坐标系 Y 向下，世界 aimY 向上，故取 -aimY
            return Math.toDegrees(atan2(-entity.aimY.toDouble(), entity.aimX.toDouble())).toFloat()
        }
        val base = when (entity.pose) {
            "cast" -> -28f + sin(timeSec * 6f) * 5f
            "walk" -> 35f + sin(timeSec * 12f) * 20f
            else -> 24f
        }
        return if (entity.facingRight) base else 180f - base
    }

    private fun drawAllayDoll(g: GuiGraphics, entity: EntityEntry, sx: Int, sy: Int, u: Float, timeSec: Float) {
        val fy = (sy - 10f * u + sin(timeSec * 4.5f) * 3f * u).roundToInt()
        val dir = if (entity.facingRight) 1 else -1
        val flap = (sin(timeSec * 16f) * 3f * u).roundToInt()
        // 翅膀
        g.fill(sx - dir * (8f * u).roundToInt(), fy - 2 + flap, sx, fy + 3 + flap, 0xAA8AE6FF.toInt())
        // 身体与头
        val hw = (9f * u).roundToInt().coerceAtLeast(6)
        drawPixelRect(g, sx - hw / 2, fy - hw, hw, hw, 0xFF48C9FF.toInt())
        drawPixelRect(g, sx - hw / 2 + 1, fy, hw - 2, (6f * u).roundToInt().coerceAtLeast(4), 0xFF2E9ED6.toInt())
        val eyeX = if (entity.facingRight) sx + 1 else sx - 3
        g.fill(eyeX, fy - hw + 3, eyeX + 2, fy - hw + 6, 0xFFFFFFFF.toInt())
        if (entity.handItem.isNotEmpty()) {
            val stack = PonderGuiDraw.resolveItemStack(entity.handItem)
            if (!stack.isEmpty) {
                val pose = g.pose()
                pose.pushPose()
                pose.translate((sx + dir * 6f * u), (fy + 2f * u), 4f)
                pose.scale(0.6f * u, 0.6f * u, 1f)
                g.renderItem(stack, -8, -8)
                pose.popPose()
            }
        }
    }

    private fun drawArrowDoll(g: GuiGraphics, entity: EntityEntry, cx: Int, cy: Int, u: Float) {
        val vx = entity.aimX ?: (if (entity.fromX != null) entity.x - entity.fromX else if (entity.facingRight) 1f else -1f)
        val vy = entity.aimY ?: (if (entity.fromY != null) entity.y - entity.fromY else 0f)
        val angle = if (vx != 0f || vy != 0f) Math.toDegrees(atan2(-vy.toDouble(), vx.toDouble())).toFloat() else 0f
        val len = (14f * u).roundToInt().coerceAtLeast(10)

        val pose = g.pose()
        pose.pushPose()
        pose.translate(cx.toFloat(), cy.toFloat(), 4f)
        pose.mulPose(Axis.ZP.rotationDegrees(angle))
        // 羽尾 + 箭杆 + 箭镞
        g.fill(-len / 2 - 2, -3, -len / 2 + 3, 4, 0xFFEAEAEA.toInt())
        g.fill(-len / 2, -1, len / 2, 2, 0xFF8C6239.toInt())
        g.fill(len / 2 - 3, -3, len / 2 + 2, 4, 0xFFAAB4C4.toInt())
        g.fill(len / 2 + 1, -1, len / 2 + 4, 2, 0xFFD9E2EC.toInt())
        pose.popPose()
    }

    private fun drawVillagerDoll(
        g: GuiGraphics,
        entity: EntityEntry,
        sx: Int,
        sy: Int,
        u: Float,
        bob: Float,
        hurtFlash: Boolean,
    ) {
        val by = (sy + bob).roundToInt()
        val dir = if (entity.facingRight) 1 else -1
        val bodyH = (18f * u).roundToInt().coerceAtLeast(11)
        val bodyW = (11f * u).roundToInt().coerceAtLeast(7)
        val headW = (11f * u).roundToInt().coerceAtLeast(8)
        val headH = (13f * u).roundToInt().coerceAtLeast(9)
        // 长袍身体
        drawPixelRect(g, sx - bodyW / 2, by - bodyH, bodyW, bodyH, if (hurtFlash) 0xFFE05252.toInt() else 0xFF6B4834.toInt())
        // 头部 + 大鼻子
        val headY = by - bodyH - headH + 1
        drawPixelRect(g, sx - headW / 2, headY, headW, headH, if (hurtFlash) 0xFFFF7A7A.toInt() else 0xFFB88664.toInt())
        g.fill(sx - headW / 2 + 1, headY + 4, sx + headW / 2 - 1, headY + 6, 0xFF4A2F20.toInt()) // 粗眉
        val noseX = if (dir > 0) sx + headW / 2 - 1 else sx - headW / 2 - 2
        drawPixelRect(g, noseX, headY + 6, 4, 5, 0xFFA4704F.toInt())
    }

    private fun drawZombieDoll(
        g: GuiGraphics,
        entity: EntityEntry,
        sx: Int,
        sy: Int,
        u: Float,
        bob: Float,
        hurtFlash: Boolean,
    ) {
        val by = (sy + bob).roundToInt()
        val dir = if (entity.facingRight) 1 else -1
        val legH = (11f * u).roundToInt().coerceAtLeast(6)
        val torsoH = (12f * u).roundToInt().coerceAtLeast(7)
        val headSize = (12f * u).roundToInt().coerceAtLeast(8)
        drawPixelRect(g, sx - 3, by - legH, 6, legH, if (hurtFlash) 0xFFE05252.toInt() else 0xFF3A3070.toInt())
        drawPixelRect(g, sx - 5, by - legH - torsoH + 1, 10, torsoH, if (hurtFlash) 0xFFE05252.toInt() else 0xFF287D7B.toInt())
        val headY = by - legH - torsoH - headSize + 2
        drawPixelRect(g, sx - headSize / 2, headY, headSize, headSize, if (hurtFlash) 0xFFFF7A7A.toInt() else 0xFF568D47.toInt())
        val eyeX = if (dir > 0) sx + 1 else sx - 4
        g.fill(eyeX, headY + 5, eyeX + 3, headY + 7, 0xFF1A2916.toInt())
        // 前伸双臂
        val armX = if (dir > 0) sx + 2 else sx - 10
        drawPixelRect(g, armX, by - legH - torsoH + 2, 9, 4, if (hurtFlash) 0xFFFF7A7A.toInt() else 0xFF568D47.toInt())
    }

    private fun drawSkeletonDoll(
        g: GuiGraphics,
        entity: EntityEntry,
        sx: Int,
        sy: Int,
        u: Float,
        bob: Float,
        hurtFlash: Boolean,
    ) {
        val by = (sy + bob).roundToInt()
        val dir = if (entity.facingRight) 1 else -1
        val bone = if (hurtFlash) 0xFFFF8888.toInt() else 0xFFD9D9D9.toInt()
        val legH = (11f * u).roundToInt().coerceAtLeast(6)
        val torsoH = (12f * u).roundToInt().coerceAtLeast(7)
        val headSize = (12f * u).roundToInt().coerceAtLeast(8)
        drawPixelRect(g, sx - 2, by - legH, 4, legH, bone)
        drawPixelRect(g, sx - 4, by - legH - torsoH + 1, 8, torsoH, 0xFF6A6A6A.toInt())
        g.fill(sx - 3, by - legH - torsoH + 3, sx + 3, by - legH - 2, bone)
        val headY = by - legH - torsoH - headSize + 2
        drawPixelRect(g, sx - headSize / 2, headY, headSize, headSize, bone)
        val eyeX = if (dir > 0) sx + 1 else sx - 4
        g.fill(eyeX, headY + 4, eyeX + 3, headY + 7, 0xFF222222.toInt())
    }

    private fun drawSlimeDoll(g: GuiGraphics, sx: Int, sy: Int, u: Float, bob: Float) {
        val sz = (16f * u).roundToInt().coerceAtLeast(10)
        val by = (sy - sz + bob * 1.5f).roundToInt()
        drawPixelRect(g, sx - sz / 2, by, sz, sz, 0xCC6CD95F.toInt())
        g.fill(sx - sz / 4, by + sz / 4, sx + sz / 4, by + sz * 3 / 4, 0xFF42A838.toInt())
        g.fill(sx + 1, by + 4, sx + 3, by + 6, 0xFF142A12.toInt())
    }

    private fun drawItemEntity(g: GuiGraphics, entity: EntityEntry, sx: Int, sy: Int, u: Float, timeSec: Float) {
        val stack = PonderGuiDraw.resolveItemStack(entity.itemId.ifBlank { entity.handItem })
        if (stack.isEmpty) return
        val fy = sy - (10f * u).roundToInt() + (sin(timeSec * 4f) * 2.5f * u).roundToInt()
        val pose = g.pose()
        pose.pushPose()
        pose.translate(sx.toFloat(), fy.toFloat(), 4f)
        val s = (0.85f * u).coerceIn(0.6f, 1.35f)
        pose.scale(s, s, 1f)
        g.renderItem(stack, -8, -8)
        pose.popPose()
    }

    private fun drawSentinelDoll(g: GuiGraphics, cx: Int, cy: Int, u: Float, timeSec: Float) {
        val r = (7f * u).roundToInt().coerceAtLeast(5)
        drawOutlineRect(g, cx - r, cy - r, r * 2, r * 2, PonderGuiDraw.AMETHYST_BRIGHT)
        val pulse = (sin(timeSec * 5f) * 1.5f).roundToInt()
        g.fill(cx - 3 - pulse, cy - 3 - pulse, cx + 3 + pulse, cy + 3 + pulse, 0xFFE9C9FF.toInt())
    }

    private fun drawWispDoll(g: GuiGraphics, cx: Int, cy: Int, u: Float, timeSec: Float) {
        val fy = cy + (sin(timeSec * 4.5f) * 2.5f * u).roundToInt()
        val r = (6f * u).roundToInt().coerceAtLeast(4)
        g.fill(cx - r, fy - r, cx + r, fy + r, 0x6664C8FF)
        g.fill(cx - r / 2, fy - r / 2, cx + r / 2, fy + r / 2, 0xFFB886FF.toInt())
        g.fill(cx - 2, fy - 2, cx + 2, fy + 2, 0xFFFFFFFF.toInt())
    }

    private fun drawTntDoll(g: GuiGraphics, sx: Int, sy: Int, u: Float, timeSec: Float) {
        val sz = (16f * u).roundToInt().coerceAtLeast(11)
        val by = sy - sz
        val blink = sin(timeSec * 14f) > 0.35f
        drawPixelRect(g, sx - sz / 2, by, sz, sz, if (blink) 0xFFFFFFFF.toInt() else 0xFFD93838.toInt())
        if (!blink) {
            g.fill(sx - sz / 2 + 1, by + sz / 3, sx + sz / 2 - 1, by + sz * 2 / 3, 0xFFEDEDED.toInt())
        }
    }

    private fun drawPixelRect(g: GuiGraphics, x: Int, y: Int, w: Int, h: Int, fillCol: Int) {
        if (w < 2 || h < 2) return
        g.fill(x, y, x + w, y + h, PonderGuiDraw.OUTLINE)
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, fillCol)
    }

    private fun drawOutlineRect(g: GuiGraphics, x: Int, y: Int, w: Int, h: Int, col: Int) {
        g.fill(x, y, x + w, y + 1, col)
        g.fill(x, y + h - 1, x + w, y + h, col)
        g.fill(x, y, x + 1, y + h, col)
        g.fill(x + w - 1, y, x + w, y + h, col)
    }

    private fun easeOutCubic(t: Float): Float {
        val inv = 1f - t
        return 1f - inv * inv * inv
    }
}
