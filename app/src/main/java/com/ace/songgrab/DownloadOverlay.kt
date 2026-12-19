package com.ace.songgrab

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.math.PI
import kotlin.math.cos

/**
 * Full-screen animated download view over DownloadHub state.
 * Purely a view: closing it (the X or back) never touches the queue.
 *
 * Opening timeline: an exact replica of the tapped Download button (same pill,
 * same rect, same label) sits on the button and swells out to fill the screen
 * (Expand), the green dims down to black (ToBlack), the Sonar logo fades in
 * (Logo), then the pulsing progress bar runs (Running).
 */
private enum class OverlayStage { Expand, ToBlack, Logo, Running }

@Composable
fun DownloadOverlay(origin: Rect?, onClose: () -> Unit) {
    BackHandler { onClose() }
    val accent = MaterialTheme.colorScheme.primary
    val onAccent = MaterialTheme.colorScheme.onPrimary
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelLarge.copy(color = onAccent)
    val labelLayout = remember(textMeasurer, labelStyle) {
        textMeasurer.measure("Download", labelStyle)
    }
    val density = LocalDensity.current
    val queue = DownloadHub.queue
    val active = queue.filter { it.status == QueueStatus.DOWNLOADING || it.status == QueueStatus.QUEUED }
    val current = queue.firstOrNull { it.status == QueueStatus.DOWNLOADING } ?: active.firstOrNull()
    val total = active.size
    val position = if (current != null) active.indexOf(current) + 1 else 0
    val done = active.isEmpty()
    val doneAny = queue.any { it.status == QueueStatus.DONE }

    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    var boxInRoot by remember { mutableStateOf(Offset.Zero) }
    var stage by remember { mutableStateOf(OverlayStage.Expand) }
    val expand = remember { Animatable(0f) }
    val dim = remember { Animatable(0f) }
    val logoIn = remember { Animatable(0f) }
    val doneNow by rememberUpdatedState(done)

    LaunchedEffect(Unit) {
        expand.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 500, easing = FastOutSlowInEasing)
        )
        stage = OverlayStage.ToBlack
        if (doneNow) {
            dim.snapTo(1f)
            logoIn.snapTo(1f)
            stage = OverlayStage.Running
            return@LaunchedEffect
        }
        dim.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 340, easing = FastOutSlowInEasing)
        )
        stage = OverlayStage.Logo
        if (doneNow) {
            logoIn.snapTo(1f)
            stage = OverlayStage.Running
            return@LaunchedEffect
        }
        logoIn.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 380, easing = FastOutSlowInEasing)
        )
        stage = OverlayStage.Running
    }
    LaunchedEffect(done) {
        if (done) {
            snapshotFlow { stage }.first { it == OverlayStage.Running }
            delay(if (doneAny) 1300L else 350L)
            onClose()
        }
    }

    val w = rootSize.width.toFloat()
    val h = rootSize.height.toFloat()
    val fallbackW = with(density) { 90.dp.toPx() }
    val fallbackH = with(density) { 36.dp.toPx() }
    val startRect = if (origin != null && w > 0f && h > 0f) {
        Rect(
            left = origin.left - boxInRoot.x,
            top = origin.top - boxInRoot.y,
            right = origin.right - boxInRoot.x,
            bottom = origin.bottom - boxInRoot.y
        )
    } else {
        val cx = w * 0.5f
        val cy = h * 0.88f
        Rect(
            left = cx - fallbackW / 2f,
            top = cy - fallbackH / 2f,
            right = cx + fallbackW / 2f,
            bottom = cy + fallbackH / 2f
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { rootSize = it }
            .onGloballyPositioned { boxInRoot = it.positionInRoot() }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cw = size.width
            val ch = size.height
            if (cw <= 0f || ch <= 0f) return@Canvas
            val e = expand.value.coerceIn(0f, 1f)
            val fill = lerp(accent, Color.Black, dim.value.coerceIn(0f, 1f))
            if (e >= 1f) {
                drawRect(color = fill)
            } else {
                // dim the screen (and the original button) under the swelling replica
                if (e > 0f) drawRect(color = Color.Black.copy(alpha = 0.55f * e))
                val l = mix(startRect.left, 0f, e)
                val t = mix(startRect.top, 0f, e)
                val r = mix(startRect.right, cw, e)
                val b = mix(startRect.bottom, ch, e)
                val startCorner = minOf(startRect.width, startRect.height) / 2f
                val corner = mix(startCorner, 0f, e)
                // the real button's pill and its rect, swelling out to fill the screen
                drawRoundRect(
                    color = fill,
                    topLeft = Offset(l, t),
                    size = Size(r - l, b - t),
                    cornerRadius = CornerRadius(corner, corner)
                )
                val labelAlpha = (1f - ((e - 0.62f) / 0.38f)).coerceIn(0f, 1f)
                if (labelAlpha > 0f) {
                    val cx = (l + r) / 2f
                    val cy = (t + b) / 2f
                    val ratio = if (startRect.height > 0f) (b - t) / startRect.height else 1f
                    val labelScale = ratio.coerceAtLeast(1f).coerceAtMost(18f)
                    scale(scaleX = labelScale, scaleY = labelScale, pivot = Offset(cx, cy)) {
                        drawText(
                            textLayoutResult = labelLayout,
                            topLeft = Offset(
                                cx - labelLayout.size.width / 2f,
                                cy - labelLayout.size.height / 2f
                            ),
                            alpha = labelAlpha
                        )
                    }
                }
            }
        }

        if (done) {
            if (stage == OverlayStage.Running) {
                DoneState(accent = accent, saved = doneAny)
            }
        } else {
            val transition = rememberInfiniteTransition(label = "overlaySonar")
            val pulse = transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Restart
                ),
                label = "overlayPulse"
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val p = logoIn.value.coerceIn(0f, 1f)
                        alpha = p
                        val sc = 0.92f + 0.08f * p
                        scaleX = sc
                        scaleY = sc
                    }
            ) {
                RunningState(
                    accent = accent,
                    current = current,
                    total = total,
                    position = position,
                    pulse = pulse
                )
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(10.dp)
                .size(46.dp)
                .graphicsLayer { alpha = ((expand.value - 0.65f) / 0.35f).coerceIn(0f, 1f) }
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "✕",
                style = MaterialTheme.typography.titleLarge,
                color = Color.White.copy(alpha = 0.62f)
            )
        }
    }
}

@Composable
private fun BoxScope.DoneState(accent: Color, saved: Boolean) {
    val check = remember { Animatable(0.2f) }
    LaunchedEffect(Unit) {
        check.animateTo(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium)
        )
    }
    Column(
        modifier = Modifier.align(Alignment.Center),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Canvas(
            modifier = Modifier
                .size(150.dp)
                .graphicsLayer {
                    scaleX = check.value
                    scaleY = check.value
                    alpha = check.value.coerceIn(0f, 1f)
                }
        ) {
            val w = size.width
            val h = size.height
            drawCircle(
                color = accent.copy(alpha = 0.16f),
                radius = w * 0.46f,
                center = Offset(w / 2f, h / 2f)
            )
            drawCircle(
                color = accent,
                radius = w * 0.46f,
                center = Offset(w / 2f, h / 2f),
                style = Stroke(width = 3.dp.toPx())
            )
            val path = Path().apply {
                moveTo(w * 0.30f, h * 0.52f)
                lineTo(w * 0.44f, h * 0.66f)
                lineTo(w * 0.72f, h * 0.36f)
            }
            drawPath(
                path = path,
                color = accent,
                style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round)
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            if (saved) "Saved" else "Done",
            style = MaterialTheme.typography.headlineSmall,
            color = accent
        )
    }
}

@Composable
private fun BoxScope.RunningState(
    accent: Color,
    current: QueueEntry?,
    total: Int,
    position: Int,
    pulse: State<Float>
) {
    val target = (current?.progress ?: 0f).coerceIn(0f, 1f)
    val smooth = animateFloatAsState(
        targetValue = target,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "overlayProgress"
    )
    val title = current?.customName?.takeIf { it.isNotBlank() }
        ?: current?.song?.title?.takeIf { it.isNotBlank() }
        ?: "Downloading"
    Column(
        modifier = Modifier
            .align(Alignment.Center)
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SonarLogo(accent = accent, pulse = pulse)
        Spacer(Modifier.height(26.dp))
        PulsingBar(
            accent = accent,
            progress = smooth,
            pulse = pulse,
            modifier = Modifier
                .width(230.dp)
                .height(10.dp)
        )
        Spacer(Modifier.height(16.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(4.dp))
        ProgressCaption(
            status = current?.status,
            total = total,
            position = position,
            progress = smooth
        )
    }
}

@Composable
private fun SonarLogo(accent: Color, pulse: State<Float>) {
    Box(modifier = Modifier.size(196.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxR = size.minDimension / 2f
            val phase = pulse.value
            drawCircle(
                color = accent.copy(alpha = 0.12f),
                radius = maxR * 0.96f,
                center = center
            )
            for (i in 0..2) {
                val t = ((phase + i / 3f) % 1f)
                val r = maxR * (0.20f + 0.78f * t)
                drawCircle(
                    color = accent.copy(alpha = (1f - t) * 0.55f),
                    radius = r,
                    center = center,
                    style = Stroke(width = 3.dp.toPx() * (1f - t * 0.5f))
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "Sonar",
                style = MaterialTheme.typography.headlineMedium,
                color = accent
            )
            Text(
                "grab any audio",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.62f)
            )
        }
    }
}

@Composable
private fun PulsingBar(
    accent: Color,
    progress: State<Float>,
    pulse: State<Float>,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier.graphicsLayer {
            val phase = pulse.value
            val breathe = 0.5f - 0.5f * cos(phase * 2f * PI.toFloat())
            scaleY = 1f + 0.18f * breathe
        }
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val r = h / 2f
        val p = progress.value.coerceIn(0f, 1f)
        val phase = pulse.value
        val breathe = 0.5f - 0.5f * cos(phase * 2f * PI.toFloat())
        drawRoundRect(
            color = accent.copy(alpha = 0.16f + 0.07f * breathe),
            topLeft = Offset(0f, 0f),
            size = Size(w, h),
            cornerRadius = CornerRadius(r, r)
        )
        val fw = w * p
        if (fw > 0f) {
            val glow = 2.5.dp.toPx()
            drawRoundRect(
                color = accent.copy(alpha = 0.10f + 0.26f * breathe),
                topLeft = Offset(-glow, -glow),
                size = Size(fw + glow * 2f, h + glow * 2f),
                cornerRadius = CornerRadius(r + glow, r + glow)
            )
            drawRoundRect(
                color = accent,
                topLeft = Offset(0f, 0f),
                size = Size(fw, h),
                cornerRadius = CornerRadius(r, r)
            )
            clipRect(right = fw) {
                val bandW = h * 1.8f
                val x = -bandW + (fw + bandW) * phase
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.26f),
                    topLeft = Offset(x, 0f),
                    size = Size(bandW, h),
                    cornerRadius = CornerRadius(r, r)
                )
            }
        }
    }
}

@Composable
private fun ProgressCaption(
    status: QueueStatus?,
    total: Int,
    position: Int,
    progress: State<Float>
) {
    val percent = (progress.value.coerceIn(0f, 1f) * 100f).toInt()
    val state = if (status == QueueStatus.QUEUED) "Queued" else "Downloading · $percent%"
    val line = if (total > 1) "$position of $total · $state" else state
    Text(
        line,
        style = MaterialTheme.typography.bodySmall,
        color = Color.White.copy(alpha = 0.7f)
    )
}

private fun mix(from: Float, to: Float, t: Float): Float = from + (to - from) * t
