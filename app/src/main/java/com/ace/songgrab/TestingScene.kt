package com.ace.songgrab

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.graphics.graphicsLayer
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

private const val PH_INTRO = 0
private const val PH_CHOICE = 1
private const val PH_SAFE = 2
private const val PH_DEATH = 3
private const val PH_DEAD = 4
private const val PH_CLEAR_ANIM = 5
private const val PH_CLEAR = 6

private const val DEATH_SWORD = 0
private const val DEATH_FIRE = 1
private const val DEATH_STONE = 2

private const val RULE_ONE = 0
private const val RULE_TWO = 1
private const val RULE_THREE = 2

private const val INTRO_DUR = 13.9f
private const val CLEAR_DUR = 4.8f

private val SAFE_DUR = floatArrayOf(1.5f, 1.3f, 1.7f, 2.0f)
private val DEATH_DUR = floatArrayOf(1.6f, 1.7f, 1.5f)

private val RULE_BROKEN = listOf("rule I broken", "rule II broken", "rule III broken")

private class TrialOption(
    val label: String,
    val correct: Boolean,
    val deathKind: Int,
    val ruleBroken: Int
)

private class TrialChoice(
    val prompt: String,
    val options: List<TrialOption>
)

private val TRIAL_CHOICES = listOf(
    TrialChoice(
        prompt = "The door grinds open behind you. A voice from the light says: \"Turn around and leave.\"",
        options = listOf(
            TrialOption("Turn around", false, DEATH_SWORD, RULE_TWO),
            TrialOption("Keep facing the statue", true, DEATH_SWORD, RULE_TWO)
        )
    ),
    TrialChoice(
        prompt = "The statue's eyes flare. Its voice fills the hall: \"Who dares enter my hall? Speak your name.\"",
        options = listOf(
            TrialOption("Answer aloud", false, DEATH_STONE, RULE_THREE),
            TrialOption("Stay silent", true, DEATH_STONE, RULE_THREE)
        )
    ),
    TrialChoice(
        prompt = "The dragon relief cracks. A stone tablet rises: \"Two paths, one law. Which path obeys the rules?\"",
        options = listOf(
            TrialOption("Walk behind the statue", false, DEATH_SWORD, RULE_TWO),
            TrialOption("Walk before its eyes", true, DEATH_SWORD, RULE_TWO),
            TrialOption("Call out for help", false, DEATH_FIRE, RULE_THREE)
        )
    ),
    TrialChoice(
        prompt = "The dragon wakes, wings spreading, fire building in its throat. The tablet glows: \"What do you do?\"",
        options = listOf(
            TrialOption("Turn and run", false, DEATH_FIRE, RULE_TWO),
            TrialOption("Face the dragon", true, DEATH_FIRE, RULE_TWO),
            TrialOption("Shout for help", false, DEATH_STONE, RULE_THREE)
        )
    ),
    TrialChoice(
        prompt = "The dragon breathes fire and the statue raises its sword. What do you do?",
        options = listOf(
            TrialOption("Dodge with the tentacle shield", false, DEATH_FIRE, RULE_TWO),
            TrialOption("Charge the statue", true, DEATH_FIRE, RULE_TWO),
            TrialOption("Beg for mercy", false, DEATH_SWORD, RULE_THREE)
        )
    )
)

internal class SceneTexts(
    val rules: List<TextLayoutResult>,
    val clear: TextLayoutResult,
    val died: TextLayoutResult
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
    var phase by remember { mutableStateOf(PH_INTRO) }
    var phaseAt by remember { mutableStateOf(0f) }
    var choiceIdx by remember { mutableStateOf(0) }
    var kept by remember { mutableStateOf(0) }
    var deadKind by remember { mutableStateOf(DEATH_SWORD) }
    var deadRule by remember { mutableStateOf(RULE_TWO) }
    var failedChoice by remember { mutableStateOf(-1) }
    var clock by remember { mutableStateOf(0f) }
    var phaseT by remember { mutableStateOf(0f) }
    val refs = rememberSceneRefs()
    BackHandler { onBack() }

    LaunchedEffect(runId) {
        phase = PH_INTRO
        phaseAt = 0f
        choiceIdx = 0
        kept = 0
        deadKind = DEATH_SWORD
        deadRule = RULE_TWO
        failedChoice = -1
        clock = 0f
        phaseT = 0f
        val start = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val sec = (now - start) / 1_000_000_000f
            clock = sec
            val pt = sec - phaseAt
            phaseT = pt
            when (phase) {
                PH_INTRO -> if (pt >= INTRO_DUR) {
                    phase = PH_CHOICE
                    phaseAt = sec
                    choiceIdx = 0
                }
                PH_SAFE -> {
                    if (pt >= SAFE_DUR[choiceIdx.coerceIn(0, 3)]) {
                        choiceIdx = choiceIdx + 1
                        phase = PH_CHOICE
                        phaseAt = sec
                    }
                }
                PH_DEATH -> if (pt >= DEATH_DUR[deadKind.coerceIn(0, 2)]) {
                    phase = PH_DEAD
                    phaseAt = sec
                }
                PH_CLEAR_ANIM -> if (pt >= CLEAR_DUR) {
                    phase = PH_CLEAR
                    phaseAt = sec
                }
            }
        }
    }

    val pick: (Int) -> Unit = { idx ->
        if (phase == PH_CHOICE) {
            val c = TRIAL_CHOICES[choiceIdx.coerceIn(0, 4)]
            val o = c.options[idx.coerceIn(0, c.options.size - 1)]
            if (o.correct) {
                if (failedChoice != choiceIdx) kept = kept + 1
                if (choiceIdx >= 4) {
                    phase = PH_CLEAR_ANIM
                } else {
                    phase = PH_SAFE
                }
                phaseAt = clock
            } else {
                deadKind = o.deathKind
                deadRule = o.ruleBroken
                failedChoice = choiceIdx
                phase = PH_DEATH
                phaseAt = clock
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            scDrawTrial(phase, choiceIdx, phaseT, clock, deadKind, size.width, size.height, refs)
        }
        TextButton(
            onClick = onBack,
            modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(4.dp)
        ) {
            Text("Back", color = Color.White.copy(alpha = 0.75f))
        }
        if (phase != PH_INTRO) {
            RulesHud(
                kept = kept,
                modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 12.dp, end = 14.dp)
            )
        }
        AnimatedVisibility(
            visible = phase == PH_CHOICE,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            enter = fadeIn(tween(220)) + slideInVertically(tween(280)) { it / 3 },
            exit = fadeOut(tween(150)) + slideOutVertically(tween(190)) { it / 3 }
        ) {
            val c = TRIAL_CHOICES[choiceIdx.coerceIn(0, 4)]
            Column(
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 16.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xE60A1018))
                    .border(1.dp, SC_CYAN_DIM.copy(alpha = 0.75f), RoundedCornerShape(18.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = c.prompt,
                    color = Color(0xFFEAF6FF),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 21.sp
                )
                for (i in c.options.indices) {
                    TrialChoiceButton(text = c.options[i].label, onClick = { pick(i) })
                }
            }
        }
        AnimatedVisibility(
            visible = phase == PH_DEAD,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            enter = fadeIn(tween(300)),
            exit = fadeOut(tween(150))
        ) {
            Column(
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 16.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xE60D0B10))
                    .border(1.dp, Color(0xFF7A1F1F), RoundedCornerShape(18.dp))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "YOU DIED · ${RULE_BROKEN[deadRule.coerceIn(0, 2)]}",
                    color = Color(0xFFFF6B6B),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.2.sp
                )
                Text(
                    text = "The rules were simple",
                    color = Color(0xFFE8EEF5),
                    fontSize = 15.sp
                )
                Spacer(Modifier.height(4.dp))
                TrialActionButton(label = "Try again") {
                    phase = PH_CHOICE
                    phaseAt = clock
                }
                TextButton(onClick = { runId = runId + 1 }) {
                    Text("Restart trial", color = Color(0xFF9FB3C8))
                }
            }
        }
        AnimatedVisibility(
            visible = phase == PH_CLEAR,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            enter = fadeIn(tween(300)),
            exit = fadeOut(tween(150))
        ) {
            Column(
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 16.dp)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "TRIAL COMPLETE · $kept/5 rules kept",
                    color = SC_CYAN,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp
                )
                TrialActionButton(label = "Replay") { runId = runId + 1 }
            }
        }
    }
}

@Composable
private fun RulesHud(kept: Int, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.End) {
        Text(
            text = "RULES KEPT $kept/5",
            color = SC_CYAN.copy(alpha = 0.92f),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.6.sp
        )
        Spacer(Modifier.height(5.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            for (i in 0 until 5) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(if (i < kept) SC_CYAN else Color(0xFF1C2836))
                        .border(1.dp, SC_CYAN_DIM.copy(alpha = if (i < kept) 0.9f else 0.45f), CircleShape)
                )
            }
        }
    }
}

@Composable
private fun TrialChoiceButton(text: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "choiceScale"
    )
    val bg by animateColorAsState(
        targetValue = if (pressed) Color(0xFF16394C) else Color(0xFF101B26),
        animationSpec = tween(120),
        label = "choiceBg"
    )
    val edge by animateColorAsState(
        targetValue = if (pressed) SC_CYAN else SC_CYAN_DIM.copy(alpha = 0.85f),
        animationSpec = tween(120),
        label = "choiceEdge"
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.5.dp, edge, RoundedCornerShape(12.dp))
            .clickable(interaction, null) { onClick() }
            .padding(horizontal = 14.dp, vertical = 15.dp)
    ) {
        Text(
            text = text,
            color = Color(0xFFF6FCFF),
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 22.sp
        )
    }
}

@Composable
private fun TrialActionButton(label: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "actionScale"
    )
    val bg by animateColorAsState(
        targetValue = if (pressed) SC_TEAL_HI else SC_CYAN,
        animationSpec = tween(120),
        label = "actionBg"
    )
    Box(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .clickable(interaction, null) { onClick() }
            .padding(horizontal = 28.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = Color(0xFF04121A),
            fontSize = 17.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.6.sp
        )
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
        val diedStyle = TextStyle(
            color = SC_WHITE,
            fontSize = 46.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 4.sp
        )
        val died = measurer.measure(AnnotatedString("YOU DIED"), diedStyle)
        SceneTexts(rules = rules, clear = clear, died = died)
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

internal fun DrawScope.scDrawTrial(
    phase: Int,
    choice: Int,
    pt: Float,
    clock: Float,
    deadKind: Int,
    w: Float,
    h: Float,
    refs: SceneRefs
) {
    if (phase == PH_INTRO && pt < 9.5f) {
        val shake = 0.004f * scDecay(pt, 5.6f, 0.9f)
        val shx = sin(pt * 63f) * shake * w
        val shy = cos(pt * 49f) * shake * h
        scCorridorScene(pt, w, h, refs, shx, shy)
    } else {
        scDrawHall(phase, choice, pt, clock, deadKind, w, h, refs)
    }
    if (phase == PH_INTRO && pt >= 9.4f && pt <= 10.2f) {
        val a = if (pt < 9.8f) scSeg(pt, 9.4f, 9.8f) else 1f - scSeg(pt, 9.8f, 10.2f)
        drawRect(color = SC_FIRE_CORE, topLeft = Offset(0f, 0f), size = size, alpha = a * 0.95f)
    }
}

private fun DrawScope.scDrawHall(
    phase: Int,
    choiceIn: Int,
    pt: Float,
    clock: Float,
    deadKind: Int,
    w: Float,
    h: Float,
    refs: SceneRefs
) {
    val choice = choiceIn.coerceIn(0, 4)
    val t = clock

    var rulesT = 100f
    var doorGlow = 0f
    var slimeX = 0.24f
    var slimeY = 0.76f
    var slimeAlpha = 1f
    var slimeSquash = 1f
    var slimeBob = true
    var statueAwake = 0f
    var eyeFlash = 0f
    var swordRaise = 0f
    var swordSlash = 0f
    var swordFinal = 0f
    var slashAge = -1f
    var dragonCrack = 0f
    var dragonEye = 0f
    var dragonTurn = 0f
    var dragonWings = 0f
    var dragonBuild = 0f
    var fireBreath = 0f
    var whipAge = -1f
    var rushP = 0f
    var hitAge = -1f
    var clearP = 0f
    var ringAge = -1f
    var ringStrength = 0f
    var stoneAge = -1f
    var showStone = false
    var showDiedText = false
    var diedReveal = 0f
    var shake = 0f
    var redFlash = 0f
    var whiteFlash = 0f
    var dim = 0f
    var zoom = 1f

    if (phase != PH_INTRO) {
        when (choice) {
            0 -> {
                statueAwake = 0f
            }
            1 -> {
                statueAwake = 1f
            }
            2 -> {
                statueAwake = 1f
                dragonCrack = 1f
                dragonEye = 1f
            }
            3 -> {
                statueAwake = 1f
                dragonCrack = 1f
                dragonEye = 1f
                dragonTurn = 1f
                dragonWings = 1f
                dragonBuild = 0.55f
                slimeX = 0.30f
                slimeY = 0.72f
            }
            else -> {
                statueAwake = 1f
                dragonCrack = 1f
                dragonEye = 1f
                dragonTurn = 1f
                dragonWings = 1f
                dragonBuild = 1f
                slimeX = 0.28f
                slimeY = 0.66f
            }
        }
    }

    when (phase) {
        PH_INTRO -> {
            rulesT = pt
            val p = scEaseOut(scSeg(pt, 9.6f, 10.6f))
            slimeX = scMix(-0.14f, 0.24f, p)
            slimeY = 0.76f
            slimeAlpha = scSeg(pt, 9.6f, 10.1f)
        }
        PH_CHOICE -> {
            if (choice == 0) doorGlow = 0.55f + 0.35f * sin(t * 2.2f)
            if (choice >= 4) fireBreath = 0.55f + 0.30f * sin(t * 7f)
        }
        PH_SAFE -> {
            when (choice) {
                0 -> {
                    val k = scEaseOut(scSeg(pt, 0f, 0.65f))
                    statueAwake = k
                    eyeFlash = scPulse(pt, 0.05f, 0.75f)
                    doorGlow = (1f - scSeg(pt, 0f, 1.0f)) * 0.7f
                    ringAge = pt
                    ringStrength = 1f
                    whiteFlash = scPulse(pt, 0f, 0.40f) * 0.22f
                }
                1 -> {
                    statueAwake = 1f
                    ringAge = pt
                    ringStrength = 0.8f
                }
                2 -> {
                    statueAwake = 1f
                    dragonCrack = 1f
                    dragonEye = 1f
                    val k = scEaseInOut(scSeg(pt, 0.10f, 1.35f))
                    dragonTurn = k
                    dragonWings = k
                    dragonBuild = 0.55f * k
                    slimeX = scMix(0.24f, 0.30f, k)
                    slimeY = scMix(0.76f, 0.72f, k)
                }
                else -> {
                    statueAwake = 1f
                    dragonCrack = 1f
                    dragonEye = 1f
                    dragonTurn = 1f
                    dragonWings = 1f
                    dragonBuild = 1f
                    whipAge = pt
                    slimeBob = false
                    when {
                        pt < 0.45f -> {
                            val p = scEaseIn(scSeg(pt, 0f, 0.45f))
                            slimeX = scMix(0.30f, 0.34f, p)
                            slimeY = scMix(0.72f, 0.52f, p) - 0.04f * sin(p * SCPI)
                            slimeSquash = 1f - 0.18f * p
                        }
                        pt < 1.15f -> {
                            val p = scEaseOut(scSeg(pt, 0.45f, 1.15f))
                            slimeX = scMix(0.34f, 0.28f, p)
                            slimeY = scMix(0.52f, 0.66f, p)
                        }
                        else -> {
                            slimeX = 0.28f
                            slimeY = 0.66f
                        }
                    }
                    shake += 0.012f * scDecay(pt, 0.43f, 0.30f)
                    whiteFlash = scPulse(pt, 0.43f, 0.22f) * 0.18f
                }
            }
        }
        PH_DEATH, PH_DEAD -> {
            val dpt = if (phase == PH_DEAD) DEATH_DUR[deadKind.coerceIn(0, 2)] else pt
            shake += 0.010f * scDecay(dpt, 0f, 0.25f)
            when (deadKind) {
                DEATH_SWORD -> {
                    statueAwake = 1f
                    swordRaise = scEaseInOut(scSeg(dpt, 0f, 0.50f))
                    swordSlash = scEaseOut(scSeg(dpt, 0.50f, 0.80f))
                    slashAge = dpt - 0.50f
                    slimeAlpha = 1f - scSeg(dpt, 0.72f, 1.05f)
                    slimeSquash = 1f - 0.30f * scSeg(dpt, 0.10f, 0.75f)
                    shake += 0.030f * scDecay(dpt, 0.72f, 0.50f)
                    redFlash = scPulse(dpt, 0.60f, 0.60f) * 0.85f
                    dim = scSeg(dpt, 1.05f, 1.50f) * 0.48f
                }
                DEATH_FIRE -> {
                    dragonCrack = 1f
                    dragonEye = 1f
                    dragonTurn = 1f
                    dragonWings = 1f
                    dragonBuild = 1f
                    statueAwake = 1f
                    fireBreath = scEaseOut(scSeg(dpt, 0.10f, 0.45f))
                    slimeAlpha = 1f - 0.9f * scSeg(dpt, 0.70f, 1.25f)
                    slimeSquash = 1f - 0.25f * scSeg(dpt, 0.20f, 0.80f)
                    shake += 0.022f * scDecay(dpt, 0.35f, 0.70f)
                    redFlash = scPulse(dpt, 0.35f, 0.85f) * 0.80f
                    dim = scSeg(dpt, 1.20f, 1.70f) * 0.48f
                }
                else -> {
                    statueAwake = 1f
                    showStone = true
                    stoneAge = dpt
                    slimeAlpha = 1f - scSeg(dpt, 0.46f, 0.56f)
                    slimeSquash = 1f - 0.45f * scSeg(dpt, 0.30f, 0.52f)
                    shake += 0.036f * scDecay(dpt, 0.50f, 0.55f)
                    redFlash = scPulse(dpt, 0.45f, 0.65f) * 0.85f
                    dim = scSeg(dpt, 0.95f, 1.45f) * 0.48f
                }
            }
            if (phase == PH_DEAD) {
                showDiedText = true
                diedReveal = scSeg(pt, 0f, 0.40f)
            }
        }
        PH_CLEAR_ANIM, PH_CLEAR -> {
            val cpt = if (phase == PH_CLEAR) CLEAR_DUR else pt
            statueAwake = 1f
            dragonCrack = 1f
            dragonEye = 1f
            dragonTurn = 1f
            dragonWings = 1f
            dragonBuild = 1f
            fireBreath = (1f - scSeg(cpt, 0f, 0.30f)) * 0.8f
            slimeBob = false
            val rp = scSeg(cpt, 0f, 0.85f)
            rushP = rp
            val cp = scEaseIn(rp)
            slimeX = scMix(0.28f, 0.44f, cp)
            slimeY = scMix(0.66f, 0.57f, cp)
            slimeSquash = 1f - 0.20f * cp
            swordRaise = scEaseInOut(scSeg(cpt, 0f, 0.55f))
            swordFinal = scEaseIn(scSeg(cpt, 0.55f, 0.85f))
            if (cpt >= 0.85f) {
                hitAge = cpt - 0.85f
                whiteFlash = (1f - scSeg(cpt, 0.85f, 1.35f)) * 0.80f
                shake += 0.032f * scDecay(cpt, 0.85f, 0.55f)
            }
            zoom = 1f + 0.06f * scEaseInOut(scSeg(cpt, 0.80f, 1.30f))
            dim = scSeg(cpt, 1.45f, 2.15f) * 0.42f
            clearP = scEaseOut(scSeg(cpt, 2.00f, 2.60f))
        }
    }

    val lift = when (phase) {
        PH_CHOICE -> scEaseOut(scSeg(pt, 0f, 0.35f))
        PH_SAFE, PH_DEATH -> 1f - scEaseOut(scSeg(pt, 0f, 0.30f))
        else -> 0f
    }
    val heat = when {
        fireBreath > 0.05f -> 1f
        dragonBuild > 0.05f -> minOf(1f, dragonBuild + 0.25f)
        else -> 0f
    }
    val shx = sin(t * 63f) * shake * w
    val shy = cos(t * 49f) * shake * h

    scale(zoom, zoom, pivot = Offset(w * 0.5f, h * 0.56f)) {
        translate(left = shx, top = shy - h * 0.075f * lift) {
            scHallBackdrop(t, w, h, refs, heat)
            if (doorGlow > 0f) scDrawDoorGlow(w, h, doorGlow, t)
            scDrawDragon(t, w, h, refs, dragonCrack, dragonEye, dragonTurn, dragonWings, dragonBuild)
            scDrawStatue(t, w, h, refs, heat, statueAwake, eyeFlash, swordRaise, swordSlash, swordFinal)
            val sx = slimeX * w
            val sy = slimeY * h
            val sr = w * 0.11f
            var bob = 0f
            var squash = slimeSquash
            if (slimeBob) {
                bob = sin(t * 3.2f) * h * 0.010f
                squash *= 1f - 0.05f * abs(sin(t * 3.2f))
            }
            if (slimeAlpha > 0f) {
                scDrawSlime(sx, sy + bob, sr, sr * 0.80f, squash, slimeAlpha, t, 1f)
            }
            if (whipAge >= 0f) scDrawWhips(t, w, h, refs, sx, sy, sr, whipAge)
            if (fireBreath > 0.01f) scDrawFireBreath(t, w, h, refs, fireBreath, slimeX, slimeY)
            if (slashAge >= 0f) scDrawSlashFx(w, h, refs, slashAge)
            if (rushP > 0f && hitAge < 0f) scDrawRushFx(t, w, h, rushP)
            if (hitAge >= 0f) scDrawBigHitFx(w, h, refs, hitAge)
            if (showStone) scDrawStoneCrush(w, h, refs, stoneAge, sx, sy)
            if (ringAge >= 0f) scDrawRingFx(w, h, refs, ringAge, ringStrength)
        }
        translate(left = shx, top = shy) {
            scDrawRules(rulesT, t, w, h, refs)
        }
    }
    if (whiteFlash > 0f) {
        drawRect(color = SC_WHITE, topLeft = Offset(0f, 0f), size = size, alpha = whiteFlash.coerceIn(0f, 1f))
    }
    if (redFlash > 0f) {
        drawRect(color = Color(0xFFB3000F), topLeft = Offset(0f, 0f), size = size, alpha = redFlash.coerceIn(0f, 1f))
    }
    if (dim > 0f) {
        drawRect(color = Color.Black, topLeft = Offset(0f, 0f), size = size, alpha = dim.coerceIn(0f, 1f))
    }
    if (clearP > 0f) {
        scDrawClearFx(w, h, refs, clearP)
    }
    if (showDiedText) {
        scDrawDiedFx(w, h, refs, diedReveal)
    }
}

private fun DrawScope.scHallBackdrop(t: Float, w: Float, h: Float, refs: SceneRefs, heat: Float) {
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
}

private fun DrawScope.scDrawDoorGlow(w: Float, h: Float, a: Float, t: Float) {
    if (a <= 0f) return
    val cx = w * 0.075f
    val top = h * 0.24f
    val bottom = h * 0.80f
    val hw = w * 0.055f
    drawRect(color = SC_FLAME, topLeft = Offset(cx - hw * 1.6f, top - h * 0.04f), size = Size(hw * 3.2f, bottom - top + h * 0.08f), alpha = 0.08f * a)
    drawRect(color = Color(0xFFFFD37A), topLeft = Offset(cx - hw, top), size = Size(hw * 2f, bottom - top), alpha = 0.50f * a)
    drawRect(color = SC_FIRE_CORE, topLeft = Offset(cx - hw * 0.55f, top + h * 0.02f), size = Size(hw * 1.1f, bottom - top - h * 0.04f), alpha = 0.85f * a)
    for (i in 0..2) {
        val wob = 0.5f + 0.5f * sin(t * 2.6f + i * 1.3f)
        drawRect(
            color = SC_FIRE_CORE,
            topLeft = Offset(cx + hw, h * (0.40f + i * 0.12f)),
            size = Size(w * 0.10f * a * wob, h * 0.012f),
            alpha = 0.18f * a
        )
    }
}

private fun DrawScope.scDrawRules(rulesT: Float, t: Float, w: Float, h: Float, refs: SceneRefs) {
    for (i in 0 until 3) {
        val layout = refs.texts.rules[i]
        val startAt = 10.9f + i * 0.9f
        val appear = scSeg(rulesT, startAt, startAt + 0.25f)
        if (appear <= 0f) continue
        val lit = scEaseOut(scSeg(rulesT, startAt + 0.45f, startAt + 1.0f))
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

private fun DrawScope.scDrawRingFx(w: Float, h: Float, refs: SceneRefs, age: Float, strength: Float) {
    val p = scSeg(age, 0.05f, 1.15f)
    if (p <= 0f || p >= 1f) return
    val cx = w * 0.5f
    val cy = h * 0.52f
    val r = w * (0.12f + 0.62f * scEaseOut(p))
    drawCircle(color = SC_CYAN, radius = r, center = Offset(cx, cy), style = refs.med, alpha = (1f - p) * 0.55f * strength)
    drawCircle(color = SC_WHITE, radius = r * 0.86f, center = Offset(cx, cy), style = refs.thin, alpha = (1f - p) * 0.45f * strength)
}

private fun DrawScope.scDrawClearFx(w: Float, h: Float, refs: SceneRefs, p: Float) {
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
}

private fun DrawScope.scDrawDiedFx(w: Float, h: Float, refs: SceneRefs, p: Float) {
    if (p <= 0f) return
    val layout = refs.texts.died
    val tw = layout.size.width.toFloat()
    val x = (w - tw) * 0.5f
    val y = h * 0.34f
    val red = Color(0xFFFF3B3B)
    drawText(layout, color = red, topLeft = Offset(x - 4f, y), alpha = 0.35f * p)
    drawText(layout, color = red, topLeft = Offset(x + 4f, y), alpha = 0.35f * p)
    drawText(layout, color = red, topLeft = Offset(x, y - 4f), alpha = 0.35f * p)
    drawText(layout, color = red, topLeft = Offset(x, y + 4f), alpha = 0.35f * p)
    drawText(layout, color = Color(0xFFFFEAEA), topLeft = Offset(x, y), alpha = p)
}

private fun DrawScope.scDrawStatue(
    t: Float,
    w: Float,
    h: Float,
    refs: SceneRefs,
    heat: Float,
    awake: Float,
    eyeFlash: Float,
    raise: Float,
    slash: Float,
    finalSwing: Float
) {
    val cx = w * 0.5f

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
        val fl = eyeFlash
        drawCircle(color = SC_CYAN, radius = w * (0.05f + 0.10f * fl), center = Offset(cx, h * 0.48f), alpha = 0.16f * awake)
        drawCircle(color = SC_WHITE, radius = w * 0.075f * fl, center = Offset(cx, h * 0.48f), alpha = 0.55f * fl)
    }

    val swordAngle = 180f * raise + 130f * slash + 115f * finalSwing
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
