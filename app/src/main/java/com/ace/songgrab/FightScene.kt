package com.ace.songgrab

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.cos
import kotlin.math.sin

internal fun DrawScope.scDrawWhips(
    t: Float,
    w: Float,
    h: Float,
    refs: SceneRefs,
    sx: Float,
    sy: Float,
    sr: Float,
    age: Float
) {
    val headX = w * 0.5f
    val headY = h * 0.31f + minOf(w * 0.21f, h * 0.11f) * 0.46f

    for (i in 0 until 3) {
        val st = 0.15f + i * 0.10f
        val p = (age - st) / 0.42f
        if (p > 0f && p < 1f) {
            val ext = scEaseOut(scClamp(p))
            val tx = headX + (i - 1) * w * 0.09f
            val ty = headY + (i - 1) * h * 0.015f
            val ex = scMix(sx, tx, ext)
            val ey = scMix(sy, ty, ext)
            val ctrlX = scMix(sx, ex, 0.5f) + (i - 1) * w * 0.06f + sin(t * 18f + i) * w * 0.006f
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
    val imp = scPulse(age, 0.43f, 0.32f)
    if (imp > 0f) {
        drawCircle(color = SC_WHITE, radius = w * 0.15f * (0.4f + imp * 0.8f), center = Offset(headX, headY), alpha = 0.5f * imp)
        scBurstK((age - 0.43f) / 0.55f, headX, headY, w, h, 14, SC_FIRE_CORE, 0.55f, 0.06f, w * 0.007f)
        scBurstK((age - 0.43f) / 0.60f, headX, headY, w, h, 10, SC_TEAL_HI, 0.45f, 0.08f, w * 0.006f)
        scBurstK((age - 0.43f) / 0.70f, headX, headY, w, h, 8, SC_STONE_HI, 0.35f, 0.22f, w * 0.010f)
    }
}

internal fun DrawScope.scDrawDragon(
    t: Float,
    w: Float,
    h: Float,
    refs: SceneRefs,
    crackP: Float,
    eyeP: Float,
    turnP: Float,
    wingP: Float,
    buildP: Float
) {
    val cx = w * 0.5f
    val cy = h * 0.31f
    val mr = minOf(w * 0.21f, h * 0.11f)
    val hs = mr * 0.42f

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

internal fun DrawScope.scDrawFireBreath(
    t: Float,
    w: Float,
    h: Float,
    refs: SceneRefs,
    intensity: Float,
    txF: Float,
    tyF: Float
) {
    val k = intensity.coerceIn(0f, 1f)
    if (k <= 0.01f) return
    val mr = minOf(w * 0.21f, h * 0.11f)
    val x0 = w * 0.5f
    val y0 = h * 0.31f + mr * 0.46f
    val tx = txF * w
    val ty = tyF * h
    val flick = 0.8f + 0.2f * sin(t * 33f)
    scCone(refs, x0, y0, tx, ty, w * 0.17f * flick * k, SC_EMBER, 0.55f * k)
    scCone(refs, x0, y0, tx, ty, w * 0.11f * flick * k, SC_FLAME, 0.80f * k)
    scCone(refs, x0, y0, tx, ty, w * 0.05f * flick * k, SC_FIRE_CORE, 0.95f * k)
    drawCircle(color = SC_FLAME, radius = w * 0.16f * k * flick, center = Offset(tx, ty), alpha = 0.35f * k)
    drawCircle(color = SC_FIRE_CORE, radius = w * 0.07f * k, center = Offset(tx, ty), alpha = 0.55f * k)
    val cycle = (t % 0.7f) / 0.7f
    scBurstK(cycle, tx, ty, w, h, 14, SC_FLAME, 0.50f * k, -0.10f, w * 0.008f)
    scBurstK(cycle, tx, ty, w, h, 9, SC_FIRE_CORE, 0.32f * k, -0.16f, w * 0.006f)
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

internal fun DrawScope.scDrawSlashFx(w: Float, h: Float, refs: SceneRefs, age: Float) {
    if (age < 0f || age > 1.2f) return
    val cx = w * 0.5f
    val cy = h * 0.585f
    val arcP = scSeg(age, 0.05f, 0.42f)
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
    val sp = scSeg(age, 0.25f, 0.90f)
    if (sp > 0f && sp < 1f) {
        val r = w * (0.08f + 0.80f * scEaseOut(sp))
        drawCircle(color = SC_CYAN, radius = r, center = Offset(cx, cy), style = refs.thick, alpha = (1f - sp) * 0.75f)
        drawCircle(color = SC_WHITE, radius = r * 0.86f, center = Offset(cx, cy), style = refs.thin, alpha = (1f - sp) * 0.60f)
        val bk = (age - 0.25f) / 0.70f
        scBurstK(bk, cx, cy, w, h, 14, SC_CYAN, 0.65f, 0.05f, w * 0.007f)
        scBurstK(bk, cx, cy, w, h, 12, SC_STONE_HI, 0.45f, 0.30f, w * 0.011f)
    }
    val impP = scPulse(age, 0.22f, 0.35f)
    if (impP > 0f) {
        drawCircle(color = SC_WHITE, radius = w * 0.20f * impP, center = Offset(cx, h * 0.36f), alpha = 0.45f * impP)
        val bk = (age - 0.22f) / 0.85f
        scBurstK(bk, cx, h * 0.36f, w, h, 16, SC_STONE_HI, 0.55f, 0.35f, w * 0.012f)
        scBurstK(bk, cx, h * 0.36f, w, h, 10, SC_CYAN, 0.50f, 0.10f, w * 0.006f)
    }
}

internal fun DrawScope.scDrawRushFx(t: Float, w: Float, h: Float, rpIn: Float) {
    val rp = scClamp(rpIn)
    if (rp <= 0f) return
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
    if (rp > 0.6f) {
        val cg = scSeg(rp, 0.6f, 1f)
        val cx = w * 0.46f
        val cy = h * 0.56f
        drawCircle(color = SC_CYAN, radius = w * 0.26f * cg, center = Offset(cx, cy), alpha = 0.12f * cg)
        drawCircle(color = SC_TEAL_HI, radius = w * 0.18f * cg, center = Offset(cx - w * 0.06f, cy + h * 0.03f), alpha = 0.14f * cg)
        drawCircle(color = SC_FLAME, radius = w * 0.20f * cg, center = Offset(cx, cy - h * 0.05f), alpha = 0.14f * cg)
        drawCircle(color = SC_WHITE, radius = w * 0.07f * cg, center = Offset(cx, cy), alpha = 0.35f * cg)
    }
}

internal fun DrawScope.scDrawBigHitFx(w: Float, h: Float, refs: SceneRefs, ageIn: Float) {
    if (ageIn < 0f) return
    val age = ageIn * 0.55f
    val cx = w * 0.47f
    val cy = h * 0.56f
    val rayP = scEaseOut(scSeg(age, 0f, 0.50f))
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
        val rp = scSeg(age, k * 0.07f, 0.60f + k * 0.14f)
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
    scBurstK(age / 1.10f, cx, cy, w, h, 30, SC_WHITE, 1.00f, 0.03f, w * 0.010f)
    scBurstK(age / 0.95f, cx, cy, w, h, 22, SC_FLAME, 0.78f, 0.09f, w * 0.012f)
    scBurstK(age / 0.90f, cx, cy, w, h, 18, SC_TEAL_HI, 0.68f, 0.07f, w * 0.009f)
    scBurstK(age / 1.20f, cx, cy, w, h, 14, SC_CYAN, 0.55f, 0.05f, w * 0.007f)
    val sl = scPulse(age, 0.04f, 0.42f)
    if (sl > 0f) {
        drawLine(color = SC_CYAN, start = Offset(w * 0.04f, h * 0.86f), end = Offset(w * 0.96f, h * 0.24f), strokeWidth = w * 0.050f * sl, alpha = 0.30f * sl)
        drawLine(color = SC_WHITE, start = Offset(w * 0.04f, h * 0.86f), end = Offset(w * 0.96f, h * 0.24f), strokeWidth = w * 0.022f * sl, alpha = 0.85f * sl)
    }
}

internal fun DrawScope.scBurstK(
    k: Float,
    ox: Float,
    oy: Float,
    w: Float,
    h: Float,
    count: Int,
    color: Color,
    speed: Float,
    gravity: Float,
    sizeBase: Float
) {
    if (k < 0f || k > 1f) return
    for (i in 0 until count) {
        val ang = i * 2.39996f + (i % 3) * 0.65f
        val sp = speed * (0.40f + ((i * 37) % 10) * 0.075f)
        val dist = sp * k * w * 0.85f
        val px = ox + cos(ang) * dist
        val py = oy + sin(ang) * dist * (h / w) * 0.55f + gravity * k * k * h
        val a = (1f - k) * (1f - k)
        val r = sizeBase * (0.5f + ((i * 17) % 7) * 0.0715f) * (0.7f + k * 0.5f)
        drawCircle(color = color, radius = r, center = Offset(px, py), alpha = a)
    }
}

internal fun DrawScope.scDrawStoneCrush(
    w: Float,
    h: Float,
    refs: SceneRefs,
    age: Float,
    tx: Float,
    ty: Float
) {
    if (age < 0f) return
    val fall = scEaseIn(scSeg(age, 0.15f, 0.50f))
    val slabW = w * 0.40f
    val slabH = h * 0.34f
    val startY = -slabH - h * 0.02f
    val landY = ty - slabH * 0.72f
    val y = scMix(startY, landY, fall)
    val x = tx - slabW * 0.5f

    drawOval(
        color = Color.Black,
        topLeft = Offset(tx - slabW * 0.45f, ty - h * 0.015f),
        size = Size(slabW * 0.9f, h * 0.05f),
        alpha = 0.30f + 0.35f * fall
    )
    if (age < 0.62f) {
        val warn = 1f - scSeg(age, 0.35f, 0.62f)
        drawCircle(color = SC_CYAN_DIM, radius = w * 0.10f * (0.5f + warn * 0.5f), center = Offset(tx, ty - h * 0.24f), alpha = 0.14f * warn)
        drawCircle(color = SC_CYAN, radius = w * 0.04f, center = Offset(tx, ty - h * 0.24f), alpha = 0.25f * warn)
    }

    drawRect(color = SC_STONE_MID, topLeft = Offset(x, y), size = Size(slabW, slabH))
    drawRect(color = SC_STONE_HI, topLeft = Offset(x, y), size = Size(slabW * 0.08f, slabH), alpha = 0.8f)
    drawRect(color = SC_STONE_DARK, topLeft = Offset(x + slabW * 0.92f, y), size = Size(slabW * 0.08f, slabH))
    drawRect(color = SC_STONE_EDGE, topLeft = Offset(x, y), size = Size(slabW, h * 0.014f), alpha = 0.5f)
    drawLine(color = SC_STONE_DARK, start = Offset(x + slabW * 0.20f, y + slabH * 0.20f), end = Offset(x + slabW * 0.30f, y + slabH * 0.60f), strokeWidth = refs.thin.width * 2f, alpha = 0.7f)
    drawLine(color = SC_CYAN_DIM, start = Offset(tx - slabW * 0.28f, y + slabH * 0.30f), end = Offset(tx + slabW * 0.28f, y + slabH * 0.30f), strokeWidth = 3f, alpha = 0.55f)
    drawLine(color = SC_CYAN_DIM, start = Offset(tx - slabW * 0.20f, y + slabH * 0.42f), end = Offset(tx + slabW * 0.20f, y + slabH * 0.42f), strokeWidth = 3f, alpha = 0.45f)

    if (age >= 0.50f) {
        val k = (age - 0.50f) / 0.60f
        scBurstK(k, tx, ty, w, h, 16, SC_STONE_HI, 0.40f, 0.20f, w * 0.010f)
        scBurstK(k, tx, ty, w, h, 12, SC_DUST, 0.32f, 0.28f, w * 0.008f)
        val dust = 1f - scSeg(age, 0.50f, 1.10f)
        if (dust > 0f) {
            drawOval(color = SC_DUST, topLeft = Offset(tx - slabW * 0.55f, ty - h * 0.02f), size = Size(slabW * 1.1f, h * 0.06f), alpha = 0.25f * dust)
        }
    }
}
