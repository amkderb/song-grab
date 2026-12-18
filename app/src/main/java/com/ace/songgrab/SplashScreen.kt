package com.ace.songgrab

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * Animated sonar pulse splash: three rings that grow and fade out from the
 * centre like a sonar ping. Shown for a moment while the app starts.
 */
@Composable
fun SplashScreen() {
    val accent = MaterialTheme.colorScheme.primary
    val transition = rememberInfiniteTransition(label = "sonar")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(220.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxR = size.minDimension / 2f
            drawCircle(
                color = accent.copy(alpha = 0.9f),
                radius = maxR * 0.16f,
                center = center
            )
            for (i in 0..2) {
                val t = ((phase + i / 3f) % 1f)
                val r = maxR * (0.16f + 0.84f * t)
                val alpha = (1f - t) * 0.75f
                drawCircle(
                    color = accent.copy(alpha = alpha),
                    radius = r,
                    center = center,
                    style = Stroke(width = 4.dp.toPx() * (1f - t * 0.5f))
                )
            }
        }
        Text(
            "Sonar",
            style = MaterialTheme.typography.headlineMedium,
            color = accent,
            modifier = Modifier.padding(top = 260.dp)
        )
    }
}
