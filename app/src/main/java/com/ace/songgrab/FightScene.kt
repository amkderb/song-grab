package com.ace.songgrab

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.drawText
import kotlin.math.cos
import kotlin.math.sin

internal fun DrawScope.scDrawFight(
    t: Float,
    w: Float,
    h: Float,
    refs: SceneRefs,
    sx: Float,
    sy: Float,
    sr: Float
) {
    val headX = w * 0.5f
    val headY = h * 0.31f + minOf(w * 0.21f, h * 0.11f) * 0.46f

    for (i in 0 until 3) {
        val st = 17.15f + i * 0.10f
        val p = (t - st) / 0.42f
        if (p > 0f && p < 1f) {
            val ext = scEaseOut(scClamp(p))
            val tx = headX + (i - 1) * w * 0.09f
            val ty = headY + (i - 1) * h * 0.015f
            val ex = scMix(sx, tx, ext)
            val ey = scMix(sy, ty, ext)
            val ctrlX = scMix(sx, ex, 0.5f) + (i - 1) * w * 0.06f
            val ctrlY = scMix(sy, ey, 0.5f) - h * 0.11f
            refs.whip.reset()
            refs.whip.moveTo(sx, sy)
            refs.whip.quadraticBezierTo(ctrlX, ctrlY, ex, ey)
            val a = (1f - p) * 0.95f
            drawPath(refs.whip, color = SC_TEAL, style = refs.thick, alpha = a)
            drawPath(refs.whip, color = SC_TEAL_HI, style = refs.thin, alpha = a)
            drawCircle(color = SC_WHITE, radius = sr * 0.16f, center = Offset(ex, ey), alpha = a)
        }
    }
    val imp = scPulse(t, 17.43f, 0.32f)
    if (imp > 0f) {
        drawCircle(color = SC_WHITE, radius = w * 0.15f * (0.4f + imp * 0.8f), center = Offset(headX, headY), alpha = 0.5f * imp)
        scBurst(t, 17.43f, headX, headY, w, h, 14, SC_FIRE_CORE, 0.55f, 0.06f, 0.55f, w * 0.007f)
        scBurst(t, 17.43f, headX, headY, w, h, 10, SC_TEAL_HI, 0.45f, 0.08f, 0.60f, w * 0.006f)
        scBurst(t, 17.43f, headX, headY, w, h, 8, SC_STONE_HI, 0.35f, 0.22f, 0.70f, w * 0.010f)
    }

    scFireBreath(t, w, h, refs)
    scSlash(t, w, h, refs)
    scRush(t, w, h)
    scBigHit(t, w, h, refs)
}

internal fun DrawScope.scDrawDragon(t: Float, w: Float, h: Float, refs: SceneRefs) {
    val cx = w * 0.5f
    val cy = h * 0.31f
    val mr = minOf(w * 0.21f, h * 0.11f)
    val hs = mr * 0.42f
    val crackP = scEaseOut(scSeg(t, 14.0f, 15.0f))
    val eyeP = scSeg(t, 14.6f, 15.2f)
    val turnP = scEaseInOut(scSeg(t, 14.8f, 15.8f))
    val wingP = scEaseInOut(scSeg(t, 15.2f, 16.4f))
    val buildP = scSeg(t, 15.8f, 17.0f)

    drawCircle(color = Color(0xFF101923), radius = mr, center = Offset(cx, cy))
    drawCircle(color = Color(0xFF2C3E52), radius = mr * 0.97f, center = Offset(cx, cy), style = refs.thick, alpha = 0.65f)
    drawCircle(color = Color(0xFF17222F), radius = mr * 0.84f, center = Offset(cx, cy))

    if (crackP > 0f) {
        for (i in 0 until 6) {
            val ang = i * 1.047f + 0.3f
            val len = mr * (0.45f + 0.50f * ((i * 29) % 5) / 5f) * crackP
            val x0 = cx + cos(ang) * mr * 0.22f
            val y0 = cy + sin(ang) * mr * 0.22f
            val x1 = cx + cos(ang + 0.28f) * len
            val y1 = cy + sin(ang + 0.28f) * len
            drawLine(color = Color(0xFF04070A), start = Offset(x0, y0), end = Offset(x1, y1), strokeWidth = refs.thick.width * 0.5f, alpha = 0.9f)
            drawLine(color = SC_EMBER, start = Offset(x0, y0), end = Offset(x1, y1), strokeWidth = refs.thin.width * 0.8f, alpha = 0.55f * eyeP * (0.6f + 0.4f * sin(t * 9f + i)))
        }
    }

    val wingSpan = mr * (0.16f + 0.90f * wingP)
    val wy = cy + mr * 0.02f
    val lx = cx - mr * 0.08f
    refs.wingL.reset()
    refs.wingL.moveTo(lx, wy)
    refs.wingL.quadraticBezierTo(lx - wingSpan * 0.55f, wy - wingSpan * 0.75f, lx - wingSpan, wy - wingSpan * 0.35f)
    refs.wingL.lineTo(lx - wingSpan * 0.72f, wy - wingSpan * 0.05f)
    refs.wingL.lineTo(lx - wingSpan * 0.86f, wy + wingSpan * 0.18f)
    refs.wingL.lineTo(lx - wingSpan * 0.46f, wy + wingSpan * 0.15f)
    refs.wingL.close()
    drawPath(refs.wingL, color = Color(0xFF243244))
    drawPath(refs.wingL, color = Color(0xFF3E5268), style = refs.thin, alpha = 0.8f)
    if (eyeP > 0f) drawPath(refs.wingL, color = SC_EMBER, style = refs.thin, alpha = 0.22f * eyeP)

    val rx = cx + mr * 0.08f
    refs.wingR.reset()
    refs.wingR.moveTo(rx, wy)
    refs.wingR.quadraticBezierTo(rx + wingSpan * 0.55f, wy - wingSpan * 0.75f, rx + wingSpan, wy - wingSpan * 0.35f)
    refs.wingR.lineTo(rx + wingSpan * 0.72f, wy - wingSpan * 0.05f)
    refs.wingR.lineTo(rx + wingSpan * 0.86f, wy + wingSpan * 0.18f)
    refs.wingR.lineTo(rx + wingSpan * 0.46f, wy + wingSpan * 0.15f)
    refs.wingR.close()
    drawPath(refs.wingR, color = Color(0xFF243244))
    drawPath(refs.wingR, color = Color(0xFF3E5268), style = refs.thin, alpha = 0.8f)
    if (eyeP > 0f) drawPath(refs.wingR, color = SC_EMBER, style = refs.thin, alpha = 0.22f * eyeP)

    drawCircle(color = Color(0xFF2A3A4D), radius = mr * 0.30f, center = Offset(cx, cy + mr * 0.20f))
    drawCircle(color = Color(0xFF1B2735), radius = mr * 0.18f, center = Offset(cx, cy + mr * 0.24f))

    rotate(degrees = -14f * turnP + sin(t * 2.2f) * 2f * eyeP, pivot = Offset(cx, cy + mr * 0.06f)) {
        val hx = cx
        val hy = cy + mr * (0.02f + 0.09f * turnP)
        refs.poly.reset()
        refs.poly.moveTo(hx - hs * 0.30f, hy - hs * 0.12f)
        refs.poly.lineTo(hx - hs * 0.58f, hy - hs * 0.62f)
        refs.poly.lineTo(hx - hs * 0.16f, hy - hs * 0.36f)
        refs.poly.close()
        drawPath(refs.poly, color = Color(0xFF33455A))
        refs.poly.reset()
        refs.poly.moveTo(hx + hs * 0.30f, hy - hs * 0.12f)
        refs.poly.lineTo(hx + hs * 0.58f, hy - hs * 0.62f)
        refs.poly.lineTo(hx + hs * 0.16f, hy - hs * 0.36f)
        refs.poly.close()
        drawPath(refs.poly, color = Color(0xFF33455A))
        refs.head.reset()
        refs.head.moveTo(hx, hy - hs * 0.45f)
        refs.head.lineTo(hx + hs * 0.55f, hy - hs * 0.20f)
        refs.head.lineTo(hx + hs * 0.42f, hy + hs * 0.30f)
        refs.head.lineTo(hx + hs * 0.16f, hy + hs * 0.80f)
        refs.head.lineTo(hx - hs * 0.16f, hy + hs * 0.80f)
        refs.head.lineTo(hx - hs * 0.42f, hy + hs * 0.30f)
        refs.head.lineTo(hx - hs * 0.55f, hy - hs * 0.20f)
        refs.head.close()
        drawPath(refs.head, color = Color(0xFF2E3F52))
        drawPath(refs.head, color = Color(0xFF51677F), style = refs.thin, alpha = 0.85f)
        drawLine(color = Color(0xFF1A2534), start = Offset(hx - hs * 0.46f, hy - hs * 0.16f), end = Offset(hx - hs * 0.12f, hy + hs * 0.02f), strokeWidth = refs.thin.width * 1.5f)
        drawLine(color = Color(0xFF1A2534), start = Offset(hx + hs * 0.46f, hy - hs * 0.16f), end = Offset(hx + hs * 0.12f, hy + hs * 0.02f), strokeWidth = refs.thin.width * 1.5f)
        drawLine(color = Color(0xFF101822), start = Offset(hx - hs * 0.15f, hy + hs * 0.54f), end = Offset(hx + hs * 0.15f, hy + hs * 0.54f), strokeWidth = refs.thin.width, alpha = 0.9f)
        val ey = hy - hs * 0.03f
        val ex = hs * 0.27f
        if (eyeP > 0f) {
            val er = hs * (0.15f + 0.05f * sin(t * 8f))
            drawCircle(color = SC_EMBER, radius = er, center = Offset(hx - ex, ey), alpha = 0.32f * eyeP)
            drawCircle(color = SC_EMBER, radius = er, center = Offset(hx + ex, ey), alpha = 0.32f * eyeP)
        }
        val eyeCol = if (eyeP > 0.05f) SC_FLAME else Color(0xFF0C1219)
        val eyeA = if (eyeP > 0.05f) 0.35f + 0.65f * eyeP else 1f
        drawOval(color = eyeCol, topLeft = Offset(hx - ex - hs * 0.11f, ey - hs * 0.055f), size = Size(hs * 0.22f, hs * 0.11f), alpha = eyeA)
        drawOval(color = eyeCol, topLeft = Offset(hx + ex - hs * 0.11f, ey - hs * 0.055f), size = Size(hs * 0.22f, hs * 0.11f), alpha = eyeA)
        if (eyeP > 0f) {
            drawCircle(color = SC_FIRE_CORE, radius = hs * 0.032f, center = Offset(hx - ex, ey), alpha = eyeP)
            drawCircle(color = SC_FIRE_CORE, radius = hs * 0.032f, center = Offset(hx + ex, ey), alpha = eyeP)
        }
        if (buildP > 0f) {
            val cr = hs * (0.08f + 0.26f * buildP) * (0.85f + 0.15f * sin(t * 26f))
            val mx = hx
            val my = hy + hs * 0.74f
            drawCircle(color = SC_EMBER, radius = cr * 1.6f, center = Offset(mx, my), alpha = 0.28f * buildP)
            drawCircle(color = SC_FLAME, radius = cr, center = Offset(mx, my), alpha = 0.85f * buildP)
            drawCircle(color = SC_FIRE_CORE, radius = cr * 0.5f, center = Offset(mx, my), alpha = 0.95f * buildP)
        }
    }
}

private fun DrawScope.scFireBreath(t: Float, w: Float, h: Float, refs: SceneRefs) {
    if (t < 18.05f || t > 19.05f) return
    val inP = scSeg(t, 18.08f, 18.22f)
    val outP = 1f - scSeg(t, 18.85f, 19.0f)
    val intensity = minOf(inP, outP)
    if (intensity <= 0f) return
    val mr = minOf(w * 0.21f, h * 0.11f)
    val x0 = w * 0.5f
    val y0 = h * 0.31f + mr * 0.46f
    val tx = w * 0.17f
    val ty = h * 0.71f
    val flick = 0.8f + 0.2f * sin(t * 33f)
    scCone(refs, x0, y0, tx, ty, w * 0.17f * flick * intensity, SC_EMBER, 0.55f * intensity)
    scCone(refs, x0, y0, tx, ty, w * 0.11f * flick * intensity, SC_FLAME, 0.80f * intensity)
    scCone(refs, x0, y0, tx, ty, w * 0.05f * flick * intensity, SC_FIRE_CORE, 0.95f * intensity)
    drawCircle(color = SC_FLAME, radius = w * 0.16f * intensity * flick, center = Offset(tx, ty), alpha = 0.35f * intensity)
    drawCircle(color = SC_FIRE_CORE, radius = w * 0.07f * intensity, center = Offset(tx, ty), alpha = 0.55f * intensity)
    scBurst(t, 18.45f, tx, ty, w, h, 16, SC_FLAME, 0.55f, -0.10f, 0.70f, w * 0.008f)
    scBurst(t, 18.45f, tx, ty, w, h, 10, SC_FIRE_CORE, 0.35f, -0.16f, 0.80f, w * 0.006f)
}

private fun DrawScope.scCone(
    refs: SceneRefs,
    x0: Float,
    y0: Float,
    x1: Float,
    y1: Float,
    halfW: Float,
    color: Color,
    alpha: Float
) {
    val dx = x1 - x0
    val dy = y1 - y0
    val len = kotlin.math.sqrt(dx * dx + dy * dy)
    val px = if (len > 0.001f) -dy / len * halfW else halfW
    val py = if (len > 0.001f) dx / len * halfW else 0f
    refs.flame.reset()
    refs.flame.moveTo(x0, y0)
    refs.flame.lineTo(x1 + px, y1 + py)
    refs.flame.lineTo(x1 - px, y1 - py)
    refs.flame.close()
    drawPath(refs.flame, color = color, alpha = alpha)
}

private fun DrawScope.scSlash(t: Float, w: Float, h: Float, refs: SceneRefs) {
    if (t < 19.0f || t > 20.0f) return
    val cx = w * 0.5f
    val cy = h * 0.585f
    val arcP = scSeg(t, 19.05f, 19.42f)
    if (arcP > 0f && arcP < 1f) {
        val radius = w * 0.42f
        val sweep = 250f * scEaseOut(arcP)
        val startAngle = -140f
        drawArc(
            color = SC_CYAN,
            startAngle = startAngle,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = Offset(cx - radius, cy - radius),
            size = Size(radius * 2f, radius * 2f),
            style = refs.thick,
            alpha = (1f - arcP) * 0.85f
        )
        drawArc(
            color = SC_WHITE,
            startAngle = startAngle,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = Offset(cx - radius, cy - radius),
            size = Size(radius * 2f, radius * 2f),
            style = refs.med,
            alpha = (1f - arcP) * 0.80f
        )
    }
    val sp = scSeg(t, 19.25f, 19.9f)
    if (sp > 0f && sp < 1f) {
        val r = w * (0.08f + 0.80f * scEaseOut(sp))
        drawCircle(color = SC_CYAN, radius = r, center = Offset(cx, cy), style = refs.thick, alpha = (1f - sp) * 0.75f)
        drawCircle(color = SC_WHITE, radius = r * 0.86f, center = Offset(cx, cy), style = refs.thin, alpha = (1f - sp) * 0.60f)
        scBurst(t, 19.25f, cx, cy, w, h, 14, SC_CYAN, 0.65f, 0.05f, 0.70f, w * 0.007f)
        scBurst(t, 19.25f, cx, cy, w, h, 12, SC_STONE_HI, 0.45f, 0.30f, 0.80f, w * 0.011f)
    }
    val impP = scPulse(t, 19.22f, 0.35f)
    if (impP > 0f) {
        drawCircle(color = SC_WHITE, radius = w * 0.20f * impP, center = Offset(cx, h * 0.36f), alpha = 0.45f * impP)
        scBurst(t, 19.22f, cx, h * 0.36f, w, h, 16, SC_STONE_HI, 0.55f, 0.35f, 0.85f, w * 0.012f)
        scBurst(t, 19.22f, cx, h * 0.36f, w, h, 10, SC_CYAN, 0.50f, 0.10f, 0.60f, w * 0.006f)
    }
}

private fun DrawScope.scRush(t: Float, w: Float, h: Float) {
    if (t < 19.7f || t > 20.6f) return
    val rp = scSeg(t, 19.7f, STORY_HIT)
    for (i in 0 until 12) {
        val off = (t * 4.5f + i * 0.31f) % 1f
        val y = h * (0.16f + i * 0.06f)
        val len = w * 0.26f * (0.4f + 0.6f * rp)
        if (i % 2 == 0) {
            val x = w * (0.9f - off * 0.75f)
            drawLine(color = SC_CYAN, start = Offset(x, y), end = Offset(x + len, y), strokeWidth = 3f, alpha = 0.20f * rp)
        } else {
            val x = w * (0.05f + off * 0.75f)
            drawLine(color = SC_FLAME, start = Offset(x, y), end = Offset(x - len, y), strokeWidth = 3f, alpha = 0.20f * rp)
        }
    }
    if (t > 20.2f) {
        val cg = scSeg(t, 20.2f, STORY_HIT)
        val cx = w * 0.46f
        val cy = h * 0.56f
        drawCircle(color = SC_CYAN, radius = w * 0.26f * cg, center = Offset(cx, cy), alpha = 0.12f * cg)
        drawCircle(color = SC_TEAL_HI, radius = w * 0.18f * cg, center = Offset(cx - w * 0.06f, cy + h * 0.03f), alpha = 0.14f * cg)
        drawCircle(color = SC_FLAME, radius = w * 0.20f * cg, center = Offset(cx, cy - h * 0.05f), alpha = 0.14f * cg)
        drawCircle(color = SC_WHITE, radius = w * 0.07f * cg, center = Offset(cx, cy), alpha = 0.35f * cg)
    }
}

private fun DrawScope.scBigHit(t: Float, w: Float, h: Float, refs: SceneRefs) {
    if (t < STORY_HIT) return
    val cx = w * 0.47f
    val cy = h * 0.56f
    val rayP = scEaseOut(scSeg(t, STORY_HIT, STORY_HIT + 0.5f))
    if (rayP < 1f) {
        for (i in 0 until 18) {
            val ang = i * 0.3491f + 0.12f
            val k = 0.65f + (i % 3) * 0.18f
            val inner = w * (0.04f + 0.85f * rayP) * k
            val outer = inner + w * 0.34f * (1f - rayP * 0.55f)
            drawLine(
                color = if (i % 2 == 0) SC_WHITE else SC_CYAN,
                start = Offset(cx + cos(ang) * inner, cy + sin(ang) * inner),
                end = Offset(cx + cos(ang) * outer, cy + sin(ang) * outer),
                strokeWidth = w * 0.012f * (1f - rayP * 0.6f),
                alpha = (1f - rayP) * 0.9f
            )
        }
    }
    for (k in 0..2) {
        val rp = scSeg(t, STORY_HIT + k * 0.07f, STORY_HIT + 0.6f + k * 0.14f)
        if (rp > 0f && rp < 1f) {
            val r = w * (0.10f + 0.95f * scEaseOut(rp)) * (1f + k * 0.16f)
            drawCircle(
                color = if (k == 0) SC_WHITE else if (k == 1) SC_CYAN else SC_EMBER,
                radius = r,
                center = Offset(cx, cy),
                style = refs.thick,
                alpha = (1f - rp) * 0.70f
            )
        }
    }
    scBurst(t, STORY_HIT, cx, cy, w, h, 30, SC_WHITE, 1.00f, 0.03f, 1.10f, w * 0.010f)
    scBurst(t, STORY_HIT, cx, cy, w, h, 22, SC_FLAME, 0.78f, 0.09f, 0.95f, w * 0.012f)
    scBurst(t, STORY_HIT, cx, cy, w, h, 18, SC_TEAL_HI, 0.68f, 0.07f, 0.90f, w * 0.009f)
    scBurst(t, STORY_HIT, cx, cy, w, h, 14, SC_CYAN, 0.55f, 0.05f, 1.20f, w * 0.007f)
    val sl = scPulse(t, STORY_HIT + 0.04f, 0.42f)
    if (sl > 0f) {
        drawLine(color = SC_CYAN, start = Offset(w * 0.04f, h * 0.86f), end = Offset(w * 0.96f, h * 0.24f), strokeWidth = w * 0.050f * sl, alpha = 0.30f * sl)
        drawLine(color = SC_WHITE, start = Offset(w * 0.04f, h * 0.86f), end = Offset(w * 0.96f, h * 0.24f), strokeWidth = w * 0.022f * sl, alpha = 0.85f * sl)
    }
}

private fun DrawScope.scBurst(
    t: Float,
    spawn: Float,
    ox: Float,
    oy: Float,
    w: Float,
    h: Float,
    count: Int,
    color: Color,
    speed: Float,
    gravity: Float,
    life: Float,
    sizeBase: Float
) {
    val age = (t - spawn) / life
    if (age < 0f || age > 1f) return
    for (i in 0 until count) {
        val ang = i * 2.39996f + (i % 3) * 0.65f
        val sp = speed * (0.40f + ((i * 37) % 10) * 0.075f)
        val dist = sp * age * w * 0.85f
        val px = ox + cos(ang) * dist
        val py = oy + sin(ang) * dist * (h / w) * 0.55f + gravity * age * age * h
        val a = (1f - age) * (1f - age)
        val r = sizeBase * (0.5f + ((i * 17) % 7) * 0.0715f) * (0.7f + age * 0.5f)
        drawCircle(color = color, radius = r, center = Offset(px, py), alpha = a)
    }
}

internal fun DrawScope.scDrawClearText(t: Float, w: Float, h: Float, refs: SceneRefs) {
    val p = scEaseOut(scSeg(t, 21.3f, 21.85f))
    if (p <= 0f) return
    val layout = refs.texts.clear
    val tw = layout.size.width.toFloat()
    val th = layout.size.height.toFloat()
    val x = (w - tw) * 0.5f
    val y = h * 0.40f
    drawText(layout, color = SC_CYAN, topLeft = Offset(x - 4f, y), alpha = 0.35f * p)
    drawText(layout, color = SC_CYAN, topLeft = Offset(x + 4f, y), alpha = 0.35f * p)
    drawText(layout, color = SC_CYAN, topLeft = Offset(x, y - 4f), alpha = 0.35f * p)
    drawText(layout, color = SC_CYAN, topLeft = Offset(x, y + 4f), alpha = 0.35f * p)
    drawText(layout, color = SC_WHITE, topLeft = Offset(x, y), alpha = p)
    val lineLen = w * 0.34f * p
    val ly = y + th + 12f
    drawLine(color = SC_CYAN, start = Offset(w * 0.5f - lineLen, ly), end = Offset(w * 0.5f - 14f, ly), strokeWidth = refs.thin.width, alpha = 0.8f * p)
    drawLine(color = SC_CYAN, start = Offset(w * 0.5f + 14f, ly), end = Offset(w * 0.5f + lineLen, ly), strokeWidth = refs.thin.width, alpha = 0.8f * p)
    val sp = scSeg(t, 21.9f, 22.3f)
    if (sp > 0f) {
        val sub = refs.texts.trial
        drawText(sub, color = SC_CYAN, topLeft = Offset((w - sub.size.width) * 0.5f, ly + 16f), alpha = 0.8f * sp)
    }
}
