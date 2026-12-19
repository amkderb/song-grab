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
import androidx.compose.foundation.background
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Full-screen animated download view over DownloadHub state.
 * Purely a view: closing it (the X or back) never touches the queue.
 */
@Composable
fun DownloadOverlay(origin: Offset?, onClose: () -> Unit) {
    BackHandler { onClose() }
    val accent = MaterialTheme.colorScheme.primary
    val queue = DownloadHub.queue
    val active = queue.filter { it.status == QueueStatus.DOWNLOADING || it.status == QueueStatus.QUEUED }
    val current = queue.firstOrNull { it.status == QueueStatus.DOWNLOADING } ?: active.firstOrNull()
    val total = active.size
    val position = if (current != null) active.indexOf(current) + 1 else 0
    val done = active.isEmpty()
    val doneAny = queue.any { it.status == QueueStatus.DONE }
    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        enter.animateTo(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow)
        )
    }
    LaunchedEffect(done) {
        if (done) {
            delay(if (doneAny) 1300L else 350L)
            onClose()
        }
    }
    val ox = if (origin != null && rootSize.width > 0) (origin.x / rootSize.width).coerceIn(0f, 1f) else 0.5f
    val oy = if (origin != null && rootSize.height > 0) (origin.y / rootSize.height).coerceIn(0f, 1f) else 0.9f
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { rootSize = it }
            .graphicsLayer {
                val e = enter.value
                scaleX = 0.16f + 0.84f * e
                scaleY = 0.16f + 0.84f * e
                alpha = (e * 1.8f).coerceIn(0f, 1f)
                transformOrigin = TransformOrigin(ox, oy)
            }
            .background(MaterialTheme.colorScheme.background)
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(10.dp)
                .size(46.dp)
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "✕",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
            )
        }
        if (done) {
            DoneState(accent = accent, saved = doneAny)
        } else {
            RunningState(
                accent = accent,
                current = current,
                total = total,
                position = position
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
private fun BoxScope.RunningState(accent: Color, current: QueueEntry?, total: Int, position: Int) {
    val transition = rememberInfiniteTransition(label = "overlaySonar")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1700, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "overlayPulse"
    )
    val target = (current?.progress ?: 0f).coerceIn(0f, 1f)
    val smooth by animateFloatAsState(
        targetValue = target,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "overlayProgress"
    )
    val percent = (smooth * 100f).toInt().coerceIn(0, 100)
    val title = current?.customName?.takeIf { it.isNotBlank() }
        ?: current?.song?.title?.takeIf { it.isNotBlank() }
        ?: "Downloading"
    val subtitle = buildString {
        if (total > 1) append("$position of $total · ")
        append(if (current?.status == QueueStatus.QUEUED) "Queued" else "Downloading")
    }
    Column(
        modifier = Modifier
            .align(Alignment.Center)
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(modifier = Modifier.size(240.dp), contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val maxR = size.minDimension / 2f
                for (i in 0..2) {
                    val t = ((pulse + i / 3f) % 1f)
                    val r = maxR * (0.16f + 0.62f * t)
                    drawCircle(
                        color = accent.copy(alpha = (1f - t) * 0.5f),
                        radius = r,
                        center = center,
                        style = Stroke(width = 3.dp.toPx() * (1f - t * 0.45f))
                    )
                }
                drawCircle(
                    color = accent.copy(alpha = 0.9f),
                    radius = maxR * 0.10f,
                    center = center
                )
                val ringR = maxR * 0.88f
                drawCircle(
                    color = accent.copy(alpha = 0.15f),
                    radius = ringR,
                    center = center,
                    style = Stroke(width = 7.dp.toPx())
                )
                drawArc(
                    color = accent,
                    startAngle = -90f,
                    sweepAngle = 360f * smooth,
                    useCenter = false,
                    topLeft = Offset(center.x - ringR, center.y - ringR),
                    size = Size(ringR * 2f, ringR * 2f),
                    style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }
        Text(
            "$percent%",
            style = MaterialTheme.typography.headlineMedium,
            color = accent
        )
        Spacer(Modifier.height(10.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(4.dp))
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
