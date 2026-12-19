package com.ace.songgrab

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal const val SCPI = 3.1415927f
internal const val STORY_HIT = 20.55f
private const val STORY_END = 24.0f
private const val RAW_TOTAL = 26.05f

internal val SC_BG = Color(0xFF05070B)
internal val SC_WALL = Color(0xFF0A1017)
internal val SC_WALL_LINE = Color(0xFF17222E)
internal val SC_FLOOR = Color(0xFF0C1219)
internal val SC_STONE_DARK = Color(0xFF0B1118)
internal val SC_STONE = Color(0xFF1A2430)
internal val SC_STONE_MID = Color(0xFF26333F)
internal val SC_STONE_HI = Color(0xFF3A4C60)
internal val SC_STONE_EDGE = Color(0xFF56708A)
internal val SC_ENGRAVE = Color(0xFF3C4C5F)
internal val SC_CYAN = Color(0xFF8CF5FF)
internal val SC_CYAN_DIM = Color(0xFF3E8E9E)
internal val SC_TEAL_DEEP = Color(0xFF0B564C)
internal val SC_TEAL = Color(0xFF1CB89C)
internal val SC_TEAL_HI = Color(0xFF8BFFE0)
internal val SC_EMBER = Color(0xFFFF7416)
internal val SC_FLAME = Color(0xFFFFB23E)
internal val SC_FIRE_CORE = Color(0xFFFFF0BE)
internal val SC_WHITE = Color(0xFFFFFFFF)
internal val SC_DUST = Color(0xFFC9B68E)

internal fun scClamp(v: Float): Float = if (v < 0f) 0f else if (v > 1f) 1f else v

internal fun scSeg(t: Float, a: Float, b: Float): Float = scClamp((t - a) / (b - a))

internal fun scEaseOut(x: Float): Float {
    val i = 1f - x
    return 1f - i * i
}

internal fun scEaseIn(x: Float): Float = x * x

internal fun scEaseInOut(x: Float): Float = x * x * (3f - 2f * x)

internal fun scMix(a: Float, b: Float, f: Float): Float = a + (b - a) * f

internal fun scPulse(t: Float, start: Float, len: Float): Float {
    val p = (t - start) / len
    if (p < 0f || p > 1f) return 0f
    val s = sin(p * SCPI)
    return if (s < 0f) 0f else s
}

internal fun scDecay(t: Float, start: Float, len: Float): Float {
    val p = (t - start) / len
    if (p < 0f || p > 1f) return 0f
    return 1f - p
}

internal class SceneTexts(
    val rules: List<TextLayoutResult>,
    val clear: TextLayoutResult,
    val trial: TextLayoutResult
)

internal class SceneRefs(
    val texts: SceneTexts,
    val tentacle: Path,
    val whip: Path,
    val wingL: Path,
    val wingR: Path,
    val head: Path,
    val flame: Path,
    val poly: Path,
    val thin: Stroke,
    val med: Stroke,
    val thick: Stroke
)

private val SC_RULES = listOf(
    "I. OBEY THE RULES",
    "II. NEVER TURN YOUR BACK ON THE STATUE",
    "III. SPEAK NO WORD UNTIL THE TRIAL ENDS"
)

@Composable
fun TestingScene(onBack: () -> Unit) {
    var runId by remember { mutableStateOf(0) }
    var time by remember { mutableStateOf(0f) }
    var showReplay by remember { mutableStateOf(false) }
    val refs = rememberSceneRefs()
    BackHandler { onBack() }

    LaunchedEffect(runId) {
        showReplay = false
        time = 0f
        val start = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val raw = (now - start) / 1_000_000_000f
            if (raw >= RAW_TOTAL) {
                time = RAW_TOTAL
                showReplay = true
                break
            }
            time = raw
            if (raw >= RAW_TOTAL - 1.2f) showReplay = true
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            scDrawScene(scStoryFromRaw(time), size.width, size.height, refs)
        }
        TextButton(
            onClick = onBack,
            modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(4.dp)
        ) {
            Text("Back", color = Color.White.copy(alpha = 0.75f))
        }
        if (showReplay) {
            Column(
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 34.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Button(onClick = { runId = runId + 1 }) {
                    Text("Replay")
                }
            }
        }
    }
}

@Composable
private fun rememberSceneTexts(): SceneTexts {
    val measurer = rememberTextMeasurer()
    return remember(measurer) {
        val ruleStyle = TextStyle(
            color = SC_ENGRAVE,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.4.sp
        )
        val rules = SC_RULES.map { measurer.measure(AnnotatedString(it), ruleStyle) }
        val clearStyle = TextStyle(
            color = SC_WHITE,
            fontSize = 54.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 5.sp
        )
        val clear = measurer.measure(AnnotatedString("CLEAR"), clearStyle)
        val trialStyle = TextStyle(
            color = SC_CYAN,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 3.sp
        )
        val trial = measurer.measure(AnnotatedString("TRIAL COMPLETE"), trialStyle)
        SceneTexts(rules = rules, clear = clear, trial = trial)
    }
}

@Composable
private fun rememberSceneRefs(): SceneRefs {
    val density = LocalDensity.current
    val texts = rememberSceneTexts()
    return remember(density, texts) {
        SceneRefs(
            texts = texts,
            tentacle = Path(),
            whip = Path(),
            wingL = Path(),
            wingR = Path(),
            head = Path(),
            flame = Path(),
            poly = Path(),
            thin = Stroke(
                width = with(density) { 2.dp.toPx() },
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            ),
            med = Stroke(
                width = with(density) { 5.dp.toPx() },
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            ),
            thick = Stroke(
                width = with(density) { 11.dp.toPx() },
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )
    }
}

private fun scStoryFromRaw(r: Float): Float {
    return when {
        r <= 20f -> r
        r <= 22.2f -> 20f + (r - 20f) * 0.25f
        r <= 22.6f -> STORY_HIT
        r <= RAW_TOTAL -> STORY_HIT + (r - 22.6f)
        else -> STORY_END
    }
}

internal fun DrawScope.scDrawScene(t: Float, w: Float, h: Float, refs: SceneRefs) {
    var shake = 0f
    shake += 0.004f * scDecay(t, 5.6f, 0.9f)
    shake += 0.012f * scDecay(t, 17.43f, 0.30f)
    shake += 0.016f * scDecay(t, 18.45f, 0.45f)
    shake += 0.015f * scDecay(t, 19.25f, 0.35f)
    if (t in 19.7f..STORY_HIT) shake += 0.005f + 0.003f * sin(t * 40f)
    shake += 0.032f * scDecay(t, STORY_HIT, 0.55f)
    val shx = sin(t * 63f) * shake * w
    val shy = cos(t * 49f) * shake * h

    if (t < 9.5f) {
        scCorridorScene(t, w, h, refs, shx, shy)
    } else {
        scHallScene(t, w, h, refs, shx, shy)
    }
    if (t in 9.4f..10.2f) {
        val a = if (t < 9.8f) scSeg(t, 9.4f, 9.8f) else 1f - scSeg(t, 9.8f, 10.2f)
        drawRect(color = SC_FIRE_CORE, topLeft = Offset(0f, 0f), size = size, alpha = a * 0.95f)
    }
}

private fun DrawScope.scCorridorScene(
    t: Float,
    w: Float,
    h: Float,
    refs: SceneRefs,
    shx: Float,
    shy: Float
) {
    drawRect(color = SC_BG, topLeft = Offset(0f, 0f), size = size)
    val walk = scSeg(t, 0f, 3.6f)
    val slimeWorld = scMix(0.18f, 0.86f, walk)
    val openP = scEaseInOut(scSeg(t, 5.7f, 8.1f))
    var camX = (slimeWorld - 0.28f).coerceAtLeast(0f)
    camX += 0.05f * openP
    val zoom = 1f + 0.12f * scEaseInOut(scSeg(t, 5.4f, 8.4f))
    val doorWorldX = 1.30f
    val doorScreenX = ((doorWorldX - camX) * w).coerceIn(w * 0.2f, w * 0.85f)
    scale(zoom, zoom, pivot = Offset(doorScreenX, h * 0.52f)) {
        translate(left = -camX * w + shx, top = shy) {
            scCorridorWorld(t, w, h, refs, slimeWorld, openP, doorWorldX)
        }
    }
}

private fun DrawScope.scCorridorWorld(
    t: Float,
    w: Float,
    h: Float,
    refs: SceneRefs,
    slimeWorld: Float,
    openP: Float,
    doorWorldX: Float
) {
    val wallTop = h * 0.15f
    val floorY = h * 0.74f
    val worldW = 2.8f * w

    drawRect(color = Color(0xFF05080D), topLeft = Offset(0f, 0f), size = Size(worldW, wallTop))
    var rib = 0f
    while (rib < worldW) {
        drawRect(color = Color(0xFF0B1219), topLeft = Offset(rib, h * 0.035f), size = Size(w * 0.05f, wallTop - h * 0.035f))
        rib += w * 0.36f
    }
    drawRect(color = SC_WALL, topLeft = Offset(0f, wallTop), size = Size(worldW, floorY - wallTop))
    for (row in 1..7) {
        val y = wallTop + (floorY - wallTop) * row / 8f
        drawLine(color = SC_WALL_LINE, start = Offset(0f, y), end = Offset(worldW, y), strokeWidth = 2f, alpha = 0.55f)
    }
    drawRect(color = SC_FLOOR, topLeft = Offset(0f, floorY), size = Size(worldW, h - floorY + 2f))
    val vpX = doorWorldX * w
    var fx = -w * 0.4f
    while (fx < worldW) {
        drawLine(color = SC_WALL_LINE, start = Offset(fx, h + 2f), end = Offset(vpX, floorY), strokeWidth = 2f, alpha = 0.40f)
        fx += w * 0.26f
    }
    for (i in 1..4) {
        val f = i / 4f
        val fy = floorY + (h - floorY) * (f * f)
        drawLine(color = SC_WALL_LINE, start = Offset(0f, fy), end = Offset(worldW, fy), strokeWidth = 2f, alpha = 0.35f)
    }

    for (p in 0..6) {
        val px = (0.08f + p * 0.40f) * w
        val pw = w * 0.085f
        drawRect(color = Color(0xFF0F1721), topLeft = Offset(px, h * 0.12f), size = Size(pw, floorY - h * 0.12f))
        drawRect(color = Color(0xFF1A2634), topLeft = Offset(px, h * 0.12f), size = Size(pw * 0.22f, floorY - h * 0.12f))
        drawRect(color = Color(0xFF16202C), topLeft = Offset(px - w * 0.010f, h * 0.112f), size = Size(pw + w * 0.02f, h * 0.020f))
        val flick = 0.72f + 0.28f * sin(t * 9f + p * 1.7f)
        val tx = px + pw * 0.5f
        val ty = h * 0.42f
        drawCircle(color = SC_EMBER, radius = w * 0.10f * flick, center = Offset(tx, ty), alpha = 0.06f)
        drawCircle(color = SC_EMBER, radius = w * 0.045f * flick, center = Offset(tx, ty), alpha = 0.14f)
        drawOval(color = SC_FLAME, topLeft = Offset(tx - w * 0.011f, ty - h * 0.015f * flick), size = Size(w * 0.022f, h * 0.030f * flick), alpha = 0.85f)
        drawOval(color = SC_FIRE_CORE, topLeft = Offset(tx - w * 0.005f, ty - h * 0.007f * flick), size = Size(w * 0.010f, h * 0.015f * flick), alpha = 0.9f)
    }

    scDoor(t, w, h, refs, doorWorldX * w, floorY, openP)

    if (t < 9.6f) {
        val enterP = scEaseInOut(scSeg(t, 7.9f, 9.4f))
        val sxw = if (t < 7.9f) slimeWorld else scMix(slimeWorld, doorWorldX, enterP)
        val b = if (t < 3.6f) abs(sin(t * 4.6f)) else 0f
        val settle = scPulse(t, 3.6f, 0.35f)
        val bob = -h * 0.028f * b
        val squash = 1f - 0.14f * b - 0.10f * settle
        val alpha = 1f - scSeg(t, 8.5f, 9.3f)
        val sc = 1f - 0.4f * enterP
        if (alpha > 0f) {
            scDrawSlime(
                cx = sxw * w,
                cy = floorY + h * 0.004f + bob,
                rx = w * 0.115f * sc,
                ry = h * 0.082f * sc,
                squash = squash,
                alpha = alpha,
                t = t,
                eyeGlow = scSeg(t, 4.3f, 5.0f)
            )
        }
        val tentP = scSeg(t, 4.4f, 5.4f)
        if (t >= 4.4f && t < 8.4f) {
            val ext = scEaseOut(tentP)
            val retract = scSeg(t, 7.9f, 8.4f)
            val reach = ext * (1f - retract)
            val startX = sxw * w + w * 0.075f
            val startY = floorY - h * 0.035f
            val targetX = (doorWorldX - 0.20f) * w
            val targetY = h * 0.49f
            val endX = scMix(startX, targetX, reach)
            val endY = scMix(startY, targetY, reach)
            val ctrlX = scMix(startX, endX, 0.5f)
            val ctrlY = scMix(startY, endY, 0.5f) - h * 0.15f * reach + sin(t * 12f) * h * 0.010f * reach
            refs.tentacle.reset()
            refs.tentacle.moveTo(startX, startY)
            refs.tentacle.quadraticBezierTo(ctrlX, ctrlY, endX, endY)
            drawPath(refs.tentacle, color = SC_TEAL_DEEP, style = refs.thick)
            drawPath(refs.tentacle, color = SC_TEAL, style = refs.med)
            drawCircle(color = SC_TEAL_HI, radius = w * 0.016f, center = Offset(endX, endY), alpha = 0.9f)
            if (t >= 5.35f && t < 6.2f) {
                val fl = scSeg(t, 5.35f, 6.2f)
                drawCircle(color = SC_CYAN, radius = w * 0.03f + w * 0.24f * fl, center = Offset(targetX, targetY), style = refs.thin, alpha = (1f - fl) * 0.8f)
                drawCircle(color = SC_WHITE, radius = w * 0.05f * (1f - fl), center = Offset(targetX, targetY), alpha = 0.7f * (1f - fl))
            }
        }
    }
}

internal fun DrawScope.scDrawSlime(
    cx: Float,
    cy: Float,
    rx: Float,
    ry: Float,
    squash: Float,
    alpha: Float,
    t: Float,
    eyeGlow: Float
) {
    val rx2 = rx * (1f + (1f - squash) * 0.6f)
    val ry2 = ry * squash
    drawOval(color = Color.Black, topLeft = Offset(cx - rx2 * 1.15f, cy + ry2 * 0.72f), size = Size(rx2 * 2.3f, ry2 * 0.36f), alpha = 0.42f * alpha)
    drawOval(color = SC_TEAL_DEEP, topLeft = Offset(cx - rx2, cy - ry2 + ry * 0.14f), size = Size(rx2 * 2f, ry2 * 2f), alpha = alpha)
    drawOval(color = SC_TEAL, topLeft = Offset(cx - rx2 * 0.94f, cy - ry2 * 0.96f), size = Size(rx2 * 1.88f, ry2 * 1.88f), alpha = alpha)
    drawOval(color = SC_TEAL_HI, topLeft = Offset(cx - rx2 * 0.58f, cy - ry2 * 0.70f), size = Size(rx2 * 1.16f, ry2 * 1.06f), alpha = 0.22f * alpha)
    drawOval(color = SC_WHITE, topLeft = Offset(cx - rx2 * 0.55f, cy - ry2 * 0.70f), size = Size(rx2 * 0.44f, ry2 * 0.32f), alpha = 0.55f * alpha)
    drawCircle(color = SC_WHITE, radius = rx2 * 0.07f, center = Offset(cx - rx2 * 0.10f, cy - ry2 * 0.46f), alpha = 0.6f * alpha)
    val eyeY = cy - ry2 * 0.08f
    val e1x = cx + rx2 * 0.34f
    val e2x = cx + rx2 * 0.66f
    drawOval(color = Color(0xFF06332C), topLeft = Offset(e1x - rx2 * 0.075f, eyeY - ry2 * 0.16f), size = Size(rx2 * 0.15f, ry2 * 0.32f), alpha = alpha)
    drawOval(color = Color(0xFF06332C), topLeft = Offset(e2x - rx2 * 0.075f, eyeY - ry2 * 0.16f), size = Size(rx2 * 0.15f, ry2 * 0.32f), alpha = alpha)
    if (eyeGlow > 0f) {
        drawCircle(color = SC_CYAN, radius = rx2 * 0.045f, center = Offset(e1x, eyeY), alpha = alpha * eyeGlow)
        drawCircle(color = SC_CYAN, radius = rx2 * 0.045f, center = Offset(e2x, eyeY), alpha = alpha * eyeGlow)
    }
    if (t < 3.6f) {
        drawCircle(color = SC_TEAL_HI, radius = rx2 * 0.05f, center = Offset(cx - rx2 * 0.25f, cy + ry2 * 0.30f), alpha = 0.35f * alpha)
    }
}

private fun DrawScope.scDoor(
    t: Float,
    w: Float,
    h: Float,
    refs: SceneRefs,
    cx: Float,
    floorY: Float,
    openP: Float
) {
    val frameW = w * 0.48f
    val archR = frameW * 0.5f
    val doorTop = h * 0.14f
    val doorBottom = floorY + h * 0.02f
    val archCy = doorTop + archR * 0.62f

    drawRect(color = SC_STONE_MID, topLeft = Offset(cx - archR, archCy), size = Size(frameW, doorBottom - archCy))
    drawCircle(color = SC_STONE_MID, radius = archR, center = Offset(cx, archCy))
    drawRect(color = SC_STONE_HI, topLeft = Offset(cx - archR, archCy), size = Size(w * 0.018f, doorBottom - archCy), alpha = 0.7f)
    drawRect(color = SC_STONE_HI, topLeft = Offset(cx + archR - w * 0.018f, archCy), size = Size(w * 0.018f, doorBottom - archCy), alpha = 0.45f)

    val innerW = frameW - w * 0.105f
    val innerR = innerW * 0.5f
    val innerCy = archCy + h * 0.012f
    drawRect(color = SC_STONE, topLeft = Offset(cx - innerR, innerCy), size = Size(innerW, doorBottom - h * 0.02f - innerCy))
    drawCircle(color = SC_STONE, radius = innerR, center = Offset(cx, innerCy))
    val portalW = innerR * 1.74f
    drawRect(color = Color(0xFF070B10), topLeft = Offset(cx - portalW * 0.5f, innerCy), size = Size(portalW, doorBottom - h * 0.035f - innerCy))
    drawCircle(color = Color(0xFF070B10), radius = innerR * 0.87f, center = Offset(cx, innerCy))

    if (openP > 0.01f) {
        val gapW = portalW * openP * 0.92f
        drawCircle(color = SC_FLAME, radius = w * 0.62f * openP, center = Offset(cx, (doorTop + doorBottom) * 0.5f), alpha = 0.065f * openP)
        val lightTop = innerCy - innerR * 0.86f
        val lightH = doorBottom - h * 0.035f - lightTop
        drawRect(color = Color(0xFFFFD37A), topLeft = Offset(cx - gapW * 0.5f, lightTop), size = Size(gapW, lightH), alpha = 0.62f)
        drawRect(color = SC_FIRE_CORE, topLeft = Offset(cx - gapW * 0.28f, lightTop + lightH * 0.03f), size = Size(gapW * 0.56f, lightH * 0.94f), alpha = 0.88f)
        drawRect(color = SC_WHITE, topLeft = Offset(cx - gapW * 0.12f, lightTop + lightH * 0.08f), size = Size(gapW * 0.24f, lightH * 0.84f), alpha = 0.92f)
        drawOval(color = SC_FLAME, topLeft = Offset(cx - w * 0.42f * openP, floorY - h * 0.004f), size = Size(w * 0.84f * openP, h * 0.055f), alpha = 0.20f * openP)
        val midY = (lightTop + doorBottom) * 0.5f
        for (i in 0..4) {
            val spread = (i - 2) * w * 0.17f * openP
            drawLine(color = SC_FIRE_CORE, start = Offset(cx, midY), end = Offset(cx + spread, h * 0.86f), strokeWidth = w * 0.018f, alpha = 0.10f * openP)
        }
    }

    val leafW = innerR * 0.87f
    val leafTop = innerCy - innerR * 0.86f + h * 0.012f
    val leafH = doorBottom - h * 0.040f - leafTop
    val slide = openP * leafW * 0.55f
    val shrink = 1f - openP * 0.45f
    val runeA = (0.30f + 0.18f * sin(t * 2.2f) + scPulse(t, 5.35f, 0.9f) * 1.2f + 0.4f * openP).coerceIn(0f, 1f)

    val lx = cx - leafW - slide
    val lw = leafW * shrink
    drawRect(color = SC_STONE_MID, topLeft = Offset(lx, leafTop), size = Size(lw, leafH))
    drawRect(color = SC_STONE_HI, topLeft = Offset(lx, leafTop), size = Size(lw * 0.16f, leafH), alpha = 0.8f)
    drawRect(color = SC_STONE_DARK, topLeft = Offset(lx + lw - w * 0.008f, leafTop), size = Size(w * 0.008f, leafH), alpha = 0.9f)
    val rx = cx + slide
    val rw2 = leafW * shrink
    drawRect(color = SC_STONE_MID, topLeft = Offset(rx, leafTop), size = Size(rw2, leafH))
    drawRect(color = SC_STONE_HI, topLeft = Offset(rx + rw2 - w * 0.018f, leafTop), size = Size(w * 0.018f, leafH), alpha = 0.6f)
    drawRect(color = SC_STONE_DARK, topLeft = Offset(rx, leafTop), size = Size(w * 0.008f, leafH), alpha = 0.9f)

    for (leaf in 0..1) {
        val bx = if (leaf == 0) lx else rx
        val bw = if (leaf == 0) lw else rw2
        if (bw < w * 0.04f) continue
        for (gy in 0 until 4) {
            val gyPos = leafTop + leafH * (0.14f + gy * 0.22f)
            for (gx in 0 until 2) {
                scGlyph(bx + bw * (0.36f + gx * 0.30f), gyPos, w * 0.013f, leaf * 8 + gy * 2 + gx, runeA)
            }
        }
    }
    for (a in 0..6) {
        val ang = (-150f + a * 20f) * SCPI / 180f
        scGlyph(cx + cos(ang) * archR * 0.92f, archCy + sin(ang) * archR * 0.92f, w * 0.010f, 20 + a, runeA * 0.85f)
    }

    for (i in 0 until 12) {
        val dp = scSeg(t, 5.7f + i * 0.11f, 8.4f + i * 0.11f)
        if (dp > 0f && dp < 1f) {
            val dx = cx + (((i * 53) % 21) - 10) * w * 0.019f
            val dy = doorTop + h * 0.03f + dp * dp * h * 0.42f
            val r = w * 0.005f * (0.7f + (i % 3) * 0.4f)
            drawCircle(color = SC_DUST, radius = r, center = Offset(dx, dy), alpha = (1f - dp) * 0.8f)
        }
    }
}

private fun DrawScope.scGlyph(x: Float, y: Float, s: Float, idx: Int, alpha: Float) {
    val col = SC_CYAN
    val sw = s * 0.30f
    val glow = alpha * 0.30f
    when (idx % 4) {
        0 -> {
            drawLine(col, Offset(x - s, y - s), Offset(x + s, y - s), sw * 2.2f, alpha = glow)
            drawLine(col, Offset(x, y - s), Offset(x, y + s), sw * 2.2f, alpha = glow)
            drawLine(col, Offset(x - s, y - s), Offset(x + s, y - s), sw, alpha = alpha)
            drawLine(col, Offset(x, y - s), Offset(x, y + s), sw, alpha = alpha)
        }
        1 -> {
            drawLine(col, Offset(x - s, y), Offset(x + s, y), sw * 2.2f, alpha = glow)
            drawLine(col, Offset(x - s, y + s), Offset(x + s, y + s), sw * 2.2f, alpha = glow)
            drawLine(col, Offset(x - s, y), Offset(x + s, y), sw, alpha = alpha)
            drawLine(col, Offset(x - s, y + s), Offset(x + s, y + s), sw, alpha = alpha)
        }
        2 -> {
            drawLine(col, Offset(x - s, y - s), Offset(x + s, y + s), sw * 2.2f, alpha = glow)
            drawLine(col, Offset(x + s, y - s), Offset(x - s, y + s), sw * 2.2f, alpha = glow)
            drawLine(col, Offset(x - s, y - s), Offset(x + s, y + s), sw, alpha = alpha)
            drawLine(col, Offset(x + s, y - s), Offset(x - s, y + s), sw, alpha = alpha)
        }
        else -> {
            drawLine(col, Offset(x, y - s), Offset(x + s, y), sw * 2.2f, alpha = glow)
            drawLine(col, Offset(x + s, y), Offset(x - s, y + s), sw * 2.2f, alpha = glow)
            drawLine(col, Offset(x, y - s), Offset(x + s, y), sw, alpha = alpha)
            drawLine(col, Offset(x + s, y), Offset(x - s, y + s), sw, alpha = alpha)
        }
    }
}

private fun DrawScope.scHallScene(
    t: Float,
    w: Float,
    h: Float,
    refs: SceneRefs,
    shx: Float,
    shy: Float
) {
    drawRect(color = SC_BG, topLeft = Offset(0f, 0f), size = size)
    val heat = scSeg(t, 14.4f, 19.2f)
    val zoom = 1f + 0.045f * scEaseInOut(scSeg(t, 16.8f, 20.0f)) + 0.07f * scEaseOut(scSeg(t, STORY_HIT, 20.95f))
    scale(zoom, zoom, pivot = Offset(w * 0.5f, h * 0.56f)) {
        translate(left = shx, top = shy) {
            scHallWorld(t, w, h, refs, heat)
        }
    }
    if (heat > 0f) {
        drawRect(color = SC_EMBER, topLeft = Offset(0f, 0f), size = size, alpha = 0.09f * heat)
    }
    if (t >= STORY_HIT) {
        val fl = 1f - scSeg(t, STORY_HIT, 21.05f)
        if (fl > 0f) drawRect(color = SC_WHITE, topLeft = Offset(0f, 0f), size = size, alpha = fl * 0.80f)
        val dim = scSeg(t, 21.1f, 21.7f) * 0.42f
        if (dim > 0f) drawRect(color = Color.Black, topLeft = Offset(0f, 0f), size = size, alpha = dim)
    }
    scDrawClearText(t, w, h, refs)
}

private fun DrawScope.scHallWorld(
    t: Float,
    w: Float,
    h: Float,
    refs: SceneRefs,
    heat: Float
) {
    val floorCy = h * 0.89f
    drawOval(color = Color(0xFF0A0F16), topLeft = Offset(-w * 0.42f, floorCy - h * 0.16f), size = Size(w * 1.84f, h * 0.38f))
    for (i in 0..3) {
        val k = 0.92f - i * 0.19f
        val rw = w * 0.60f * k
        val rh = h * 0.10f * k
        drawOval(
            color = if (heat > 0f) Color(0xFF5A2E1A) else Color(0xFF1C2836),
            topLeft = Offset(w * 0.5f - rw, floorCy - rh),
            size = Size(rw * 2f, rh * 2f),
            style = refs.thin,
            alpha = 0.5f
        )
    }

    for (side in 0..1) {
        val px = if (side == 0) w * 0.02f else w * 0.88f
        drawRect(color = Color(0xFF0C131C), topLeft = Offset(px, h * 0.06f), size = Size(w * 0.10f, h * 0.80f))
        drawRect(color = Color(0xFF172230), topLeft = Offset(px + w * 0.014f, h * 0.06f), size = Size(w * 0.018f, h * 0.80f))
        drawRect(color = Color(0xFF131C28), topLeft = Offset(px - w * 0.01f, h * 0.055f), size = Size(w * 0.12f, h * 0.02f))
        val fx = px + w * 0.05f
        val fl = 0.75f + 0.25f * sin(t * 10f + side * 2f)
        drawCircle(color = SC_EMBER, radius = w * 0.075f * fl, center = Offset(fx, h * 0.38f), alpha = 0.10f)
        drawOval(color = SC_FLAME, topLeft = Offset(fx - w * 0.011f, h * 0.365f), size = Size(w * 0.022f, h * 0.028f * fl), alpha = 0.9f)
    }

    scDrawDragon(t, w, h, refs)
    scStatue(t, w, h, refs, heat)

    var sxF = 0.24f
    var syF = 0.76f
    if (t < 10.6f) {
        val p = scEaseOut(scSeg(t, 9.6f, 10.6f))
        sxF = scMix(-0.14f, 0.24f, p)
    } else if (t < 17.0f) {
        sxF = 0.24f
        syF = 0.76f
    } else if (t < 17.45f) {
        val p = scEaseIn(scSeg(t, 17.0f, 17.45f))
        sxF = scMix(0.24f, 0.34f, p)
        syF = scMix(0.76f, 0.52f, p) - 0.04f * sin(p * SCPI)
    } else if (t < 18.15f) {
        val p = scEaseOut(scSeg(t, 17.45f, 18.15f))
        sxF = scMix(0.34f, 0.28f, p)
        syF = scMix(0.52f, 0.66f, p)
    } else if (t < 18.95f) {
        val p = sin(scSeg(t, 18.15f, 18.95f) * SCPI)
        sxF = scMix(0.28f, 0.12f, p)
        syF = scMix(0.66f, 0.70f, p)
    } else if (t < 19.7f) {
        sxF = 0.26f
        syF = 0.67f
    } else if (t < STORY_HIT) {
        val p = scEaseIn(scSeg(t, 19.7f, STORY_HIT))
        sxF = scMix(0.26f, 0.44f, p)
        syF = scMix(0.67f, 0.57f, p)
    } else {
        sxF = 0.44f
        syF = 0.57f
    }
    val sx = sxF * w
    val sy = syF * h
    val sr = w * 0.11f
    var bob = 0f
    var squash = 1f
    if (t > 10.6f && t < 17.0f) {
        bob = sin(t * 3.2f) * h * 0.010f
        squash = 1f - 0.05f * abs(sin(t * 3.2f))
    } else if (t >= 17.0f && t < 17.45f) {
        squash = 1f - 0.18f * scSeg(t, 17.0f, 17.45f)
    } else if (t >= 19.7f) {
        squash = 1f - 0.20f * scSeg(t, 19.7f, STORY_HIT)
    }
    if (t >= 9.6f) {
        scDrawSlime(sx, sy + bob, sr, sr * 0.80f, squash, scSeg(t, 9.6f, 10.1f), t, 1f)
    }

    scDrawFight(t, w, h, refs, sx, sy, sr)

    for (i in 0 until 3) {
        val layout = refs.texts.rules[i]
        val startAt = 10.9f + i * 0.9f
        val appear = scSeg(t, startAt, startAt + 0.25f)
        if (appear > 0f) {
            val lit = scEaseOut(scSeg(t, startAt + 0.45f, startAt + 1.0f))
            val tx = (w - layout.size.width) * 0.5f
            val ty = h * 0.040f + i * h * 0.055f
            drawText(layout, color = SC_ENGRAVE, topLeft = Offset(tx, ty), alpha = 0.8f * appear)
            if (lit > 0f) {
                val pa = (0.72f + 0.28f * sin(t * 3.4f + i * 1.3f)) * lit
                drawText(layout, color = SC_CYAN_DIM, topLeft = Offset(tx - 2f, ty), alpha = 0.45f * pa)
                drawText(layout, color = SC_CYAN_DIM, topLeft = Offset(tx + 2f, ty), alpha = 0.45f * pa)
                drawText(layout, color = SC_CYAN_DIM, topLeft = Offset(tx, ty - 2f), alpha = 0.45f * pa)
                drawText(layout, color = SC_CYAN_DIM, topLeft = Offset(tx, ty + 2f), alpha = 0.45f * pa)
                drawText(layout, color = SC_CYAN, topLeft = Offset(tx, ty), alpha = pa)
                val lw = layout.size.width * lit
                drawLine(color = SC_CYAN, start = Offset(tx, ty + layout.size.height + 3f), end = Offset(tx + lw, ty + layout.size.height + 3f), strokeWidth = 3f, alpha = 0.55f * pa)
            }
        }
    }
}

private fun DrawScope.scStatue(
    t: Float,
    w: Float,
    h: Float,
    refs: SceneRefs,
    heat: Float
) {
    val cx = w * 0.5f
    val awake = scEaseOut(scSeg(t, 17.2f, 17.6f))
    val raise = scEaseInOut(scSeg(t, 17.35f, 18.15f))
    val slash = scEaseOut(scSeg(t, 19.0f, 19.35f))
    val reset = scEaseInOut(scSeg(t, 19.75f, 20.15f))
    val finalSwing = scEaseIn(scSeg(t, 20.30f, STORY_HIT))

    drawRect(color = Color(0xFF141D28), topLeft = Offset(cx - w * 0.24f, h * 0.80f), size = Size(w * 0.48f, h * 0.09f))
    drawRect(color = SC_STONE_MID, topLeft = Offset(cx - w * 0.27f, h * 0.775f), size = Size(w * 0.54f, h * 0.032f))
    drawRect(color = SC_STONE_HI, topLeft = Offset(cx - w * 0.27f, h * 0.775f), size = Size(w * 0.54f, h * 0.009f))
    drawLine(color = SC_CYAN_DIM, start = Offset(cx - w * 0.18f, h * 0.83f), end = Offset(cx + w * 0.18f, h * 0.83f), strokeWidth = 4f, alpha = 0.35f + 0.25f * sin(t * 2.6f))

    refs.poly.reset()
    refs.poly.moveTo(cx - w * 0.16f, h * 0.525f)
    refs.poly.lineTo(cx + w * 0.16f, h * 0.525f)
    refs.poly.lineTo(cx + w * 0.19f, h * 0.78f)
    refs.poly.lineTo(cx - w * 0.19f, h * 0.78f)
    refs.poly.close()
    drawPath(refs.poly, color = Color(0xFF1F2B3A))
    drawLine(color = SC_STONE_HI, start = Offset(cx - w * 0.09f, h * 0.56f), end = Offset(cx - w * 0.12f, h * 0.77f), strokeWidth = 4f, alpha = 0.45f)
    drawLine(color = SC_STONE_MID, start = Offset(cx + w * 0.09f, h * 0.56f), end = Offset(cx + w * 0.12f, h * 0.77f), strokeWidth = 4f, alpha = 0.6f)
    drawRect(color = SC_STONE_MID, topLeft = Offset(cx - w * 0.16f, h * 0.64f), size = Size(w * 0.32f, h * 0.018f))
    if (heat > 0f) {
        drawRect(color = SC_EMBER, topLeft = Offset(cx - w * 0.16f, h * 0.525f), size = Size(w * 0.32f, h * 0.255f), alpha = 0.05f * heat)
    }
    val eng = 0.35f + 0.65f * awake
    val ep = 0.7f + 0.3f * sin(t * 3.0f)
    drawLine(color = SC_CYAN, start = Offset(cx - w * 0.07f, h * 0.57f), end = Offset(cx + w * 0.07f, h * 0.57f), strokeWidth = 4f, alpha = 0.5f * eng * ep)
    drawLine(color = SC_CYAN, start = Offset(cx - w * 0.09f, h * 0.665f), end = Offset(cx + w * 0.09f, h * 0.665f), strokeWidth = 4f, alpha = 0.5f * eng * ep)
    drawLine(color = SC_CYAN, start = Offset(cx, h * 0.67f), end = Offset(cx, h * 0.75f), strokeWidth = 4f, alpha = 0.45f * eng * ep)
    drawCircle(color = SC_STONE_MID, radius = w * 0.075f, center = Offset(cx - w * 0.155f, h * 0.535f))
    drawCircle(color = SC_STONE_MID, radius = w * 0.075f, center = Offset(cx + w * 0.155f, h * 0.535f))
    drawCircle(color = SC_STONE_HI, radius = w * 0.05f, center = Offset(cx - w * 0.155f, h * 0.527f), alpha = 0.5f)
    drawCircle(color = SC_STONE_HI, radius = w * 0.05f, center = Offset(cx + w * 0.155f, h * 0.527f), alpha = 0.35f)

    drawOval(color = SC_STONE, topLeft = Offset(cx - w * 0.075f, h * 0.435f), size = Size(w * 0.15f, h * 0.10f))
    drawOval(color = SC_STONE_MID, topLeft = Offset(cx - w * 0.055f, h * 0.445f), size = Size(w * 0.11f, h * 0.08f))
    drawRect(color = SC_STONE_HI, topLeft = Offset(cx - w * 0.038f, h * 0.462f), size = Size(w * 0.076f, h * 0.05f))
    val eyeCol = if (awake > 0.02f) SC_CYAN else Color(0xFF0D141C)
    val eyeA = if (awake > 0.02f) 0.55f + 0.45f * awake else 1f
    drawOval(color = eyeCol, topLeft = Offset(cx - w * 0.026f, h * 0.476f), size = Size(w * 0.022f, h * 0.008f), alpha = eyeA)
    drawOval(color = eyeCol, topLeft = Offset(cx + w * 0.004f, h * 0.476f), size = Size(w * 0.022f, h * 0.008f), alpha = eyeA)
    drawLine(color = SC_STONE_DARK, start = Offset(cx, h * 0.486f), end = Offset(cx, h * 0.505f), strokeWidth = 3f, alpha = 0.8f)
    if (awake > 0f) {
        val fl = scPulse(t, 17.2f, 0.6f)
        drawCircle(color = SC_CYAN, radius = w * (0.05f + 0.10f * fl), center = Offset(cx, h * 0.48f), alpha = 0.16f * awake)
        drawCircle(color = SC_WHITE, radius = w * 0.075f * fl, center = Offset(cx, h * 0.48f), alpha = 0.55f * fl)
    }

    val swordAngle = 180f * raise + 130f * slash - 130f * reset + 115f * finalSwing
    rotate(degrees = swordAngle, pivot = Offset(cx, h * 0.585f)) {
        val gx = cx
        val gy = h * 0.585f
        drawRect(color = Color(0xFF3E5268), topLeft = Offset(gx - w * 0.022f, gy + h * 0.02f), size = Size(w * 0.044f, h * 0.20f))
        drawRect(color = SC_STONE_EDGE, topLeft = Offset(gx - w * 0.022f, gy + h * 0.02f), size = Size(w * 0.010f, h * 0.20f))
        if (awake > 0f) {
            drawRect(color = SC_CYAN, topLeft = Offset(gx - w * 0.012f, gy + h * 0.02f), size = Size(w * 0.024f, h * 0.20f), alpha = 0.35f * awake)
            drawRect(color = SC_WHITE, topLeft = Offset(gx - w * 0.005f, gy + h * 0.03f), size = Size(w * 0.010f, h * 0.18f), alpha = 0.55f * awake)
        }
        refs.poly.reset()
        refs.poly.moveTo(gx - w * 0.022f, gy + h * 0.22f)
        refs.poly.lineTo(gx + w * 0.022f, gy + h * 0.22f)
        refs.poly.lineTo(gx, gy + h * 0.255f)
        refs.poly.close()
        drawPath(refs.poly, color = Color(0xFF3E5268))
        drawRect(color = SC_STONE_HI, topLeft = Offset(gx - w * 0.075f, gy + h * 0.008f), size = Size(w * 0.15f, h * 0.016f))
        drawRect(color = SC_STONE_MID, topLeft = Offset(gx - w * 0.014f, gy - h * 0.035f), size = Size(w * 0.028f, h * 0.05f))
        drawCircle(color = SC_STONE_HI, radius = w * 0.024f, center = Offset(gx, gy - h * 0.038f))
    }

    drawLine(color = SC_STONE_MID, start = Offset(cx - w * 0.15f, h * 0.56f), end = Offset(cx + w * 0.02f, h * 0.60f), strokeWidth = w * 0.05f, cap = StrokeCap.Round)
    drawLine(color = SC_STONE_HI, start = Offset(cx + w * 0.15f, h * 0.56f), end = Offset(cx - w * 0.02f, h * 0.60f), strokeWidth = w * 0.05f, cap = StrokeCap.Round, alpha = 0.9f)
}
