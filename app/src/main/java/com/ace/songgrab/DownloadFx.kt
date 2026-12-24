package com.ace.songgrab

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * 2.7 in-app download indicator: a floating animated ring that shows how far the
 * current download / batch is, pulses while it runs, and opens the download
 * overlay when tapped. Visible on every tab while anything is downloading.
 */
@Composable
fun DownloadPulseFab(
    active: Boolean,
    progress: Float?,
    paused: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = MaterialTheme.colorScheme.primary
    AnimatedVisibility(
        visible = active,
        enter = scaleIn(
            spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow)
        ) + fadeIn(tween(180)),
        exit = scaleOut(tween(160)) + fadeOut(tween(140)),
        modifier = modifier
    ) {
        val transition = rememberInfiniteTransition(label = "dlFab")
        val pulse by transition.animateFloat(
            initialValue = 0.92f,
            targetValue = 1.06f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 800, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "dlFabPulse"
        )
        val spin by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "dlFabSpin"
        )
        val shownProgress by animateFloatAsState(
            targetValue = (progress ?: 0f).coerceIn(0f, 1f),
            animationSpec = tween(durationMillis = 400, easing = FastOutSlowInEasing),
            label = "dlFabProgress"
        )
        Box(
            modifier = Modifier
                .size(64.dp)
                .graphicsLayer {
                    val s = if (paused) 1f else pulse
                    scaleX = s
                    scaleY = s
                }
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface)
                .clickable { onClick() },
            contentAlignment = Alignment.Center
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp)
            ) {
                val stroke = 4.dp.toPx()
                val radius = size.minDimension / 2f - stroke
                val center = Offset(size.width / 2f, size.height / 2f)
                drawCircle(
                    color = accent.copy(alpha = 0.2f),
                    radius = radius,
                    center = center,
                    style = Stroke(stroke)
                )
                if (progress != null && !paused) {
                    drawArc(
                        color = accent,
                        startAngle = -90f,
                        sweepAngle = 360f * shownProgress,
                        useCenter = false,
                        topLeft = Offset(center.x - radius, center.y - radius),
                        size = Size(radius * 2f, radius * 2f),
                        style = Stroke(width = stroke, cap = StrokeCap.Round)
                    )
                } else if (!paused) {
                    drawArc(
                        color = accent,
                        startAngle = spin,
                        sweepAngle = 110f,
                        useCenter = false,
                        topLeft = Offset(center.x - radius, center.y - radius),
                        size = Size(radius * 2f, radius * 2f),
                        style = Stroke(width = stroke, cap = StrokeCap.Round)
                    )
                }
            }
            Text(
                text = when {
                    paused -> "II"
                    progress != null -> "${(shownProgress * 100).toInt()}%"
                    else -> "…"
                },
                style = MaterialTheme.typography.labelSmall,
                color = accent
            )
        }
    }
}

/** 2.7: confetti burst played over the whole screen when a batch / queue finishes. */
@Composable
fun BatchConfetti(trigger: Int, modifier: Modifier = Modifier) {
    val anim = remember { Animatable(1f) }
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(trigger) {
        if (trigger > 0) {
            show = true
            anim.snapTo(0f)
            anim.animateTo(1f, tween(durationMillis = 2400, easing = LinearEasing))
            show = false
        }
    }
    if (!show) return
    Canvas(modifier = modifier.fillMaxSize()) {
        val p = anim.value
        if (p <= 0f || p >= 1f) return@Canvas
        val palette = listOf(
            Color(0xFFFFD54F),
            Color(0xFF4ADE80),
            Color(0xFF60A5FA),
            Color(0xFFF472B6),
            Color(0xFFF97316),
            Color(0xFFA78BFA)
        )
        val rnd = java.util.Random(20261224L)
        val t = p * 2.1f
        val fade = (1f - (p - 0.72f) / 0.28f).coerceIn(0f, 1f)
        repeat(96) { i ->
            val startX = rnd.nextFloat() * size.width
            val startY = -40f - rnd.nextFloat() * size.height * 0.25f
            val vx = (rnd.nextFloat() - 0.5f) * 460f
            val vy = 260f + rnd.nextFloat() * 520f
            val rot = rnd.nextFloat() * 360f + p * 720f
            val side = 9f + rnd.nextFloat() * 11f
            val x = startX + vx * t
            val y = startY + vy * t + 520f * t * t
            if (y > size.height + 40f) return@repeat
            rotate(degrees = rot, pivot = Offset(x, y)) {
                drawRect(
                    color = palette[i % palette.size].copy(alpha = fade),
                    topLeft = Offset(x, y),
                    size = Size(side, side * 0.55f)
                )
            }
        }
    }
}

/** 2.7: little animated status mark at the start of a queue row (tick pops, failed shakes). */
@Composable
fun StatusTick(status: QueueStatus, modifier: Modifier = Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    val error = MaterialTheme.colorScheme.error
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val bounce by animateFloatAsState(
        targetValue = when (status) {
            QueueStatus.DONE -> 1f
            QueueStatus.FAILED -> 0.92f
            QueueStatus.DOWNLOADING -> 1f
            else -> 0.86f
        },
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "statusTickScale"
    )
    val spin by rememberInfiniteTransition(label = "statusTickSpin").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "statusTickAngle"
    )
    Canvas(
        modifier = modifier
            .size(18.dp)
            .graphicsLayer {
                scaleX = bounce
                scaleY = bounce
            }
    ) {
        val color = when (status) {
            QueueStatus.DONE -> accent
            QueueStatus.FAILED -> error
            QueueStatus.DOWNLOADING -> accent
            else -> muted
        }
        val c = size.minDimension / 2f
        drawCircle(
            color = color.copy(alpha = if (status == QueueStatus.DONE) 0.24f else 0.14f),
            radius = c
        )
        when (status) {
            QueueStatus.DONE -> {
                val w = 2.2.dp.toPx()
                drawLine(
                    color = color,
                    start = Offset(size.width * 0.26f, size.height * 0.53f),
                    end = Offset(size.width * 0.44f, size.height * 0.71f),
                    strokeWidth = w,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = color,
                    start = Offset(size.width * 0.44f, size.height * 0.71f),
                    end = Offset(size.width * 0.76f, size.height * 0.31f),
                    strokeWidth = w,
                    cap = StrokeCap.Round
                )
            }
            QueueStatus.FAILED -> {
                val w = 2.2.dp.toPx()
                drawLine(
                    color = color,
                    start = Offset(size.width * 0.30f, size.height * 0.30f),
                    end = Offset(size.width * 0.70f, size.height * 0.70f),
                    strokeWidth = w,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = color,
                    start = Offset(size.width * 0.70f, size.height * 0.30f),
                    end = Offset(size.width * 0.30f, size.height * 0.70f),
                    strokeWidth = w,
                    cap = StrokeCap.Round
                )
            }
            QueueStatus.DOWNLOADING -> {
                drawArc(
                    color = color,
                    startAngle = spin,
                    sweepAngle = 240f,
                    useCenter = false,
                    topLeft = Offset(size.width * 0.24f, size.height * 0.24f),
                    size = Size(size.width * 0.52f, size.height * 0.52f),
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                )
            }
            else -> drawCircle(color = color, radius = c * 0.32f)
        }
    }
}
