package com.ace.songgrab

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/**
 * Animated sonar pulse splash: rings pulse outward behind the Sonar logo,
 * the logo springs in, and the whole screen fades out into the main UI.
 */
@Composable
fun SplashScreen() {
    val accent = MaterialTheme.colorScheme.primary
    val transition = rememberInfiniteTransition(label = "sonar")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )
    val logo = remember { Animatable(0.55f) }
    val glow = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        logo.animateTo(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessLow)
        )
    }
    LaunchedEffect(Unit) {
        glow.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing)
        )
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .size(260.dp)
                .graphicsLayer {
                    val s = 0.88f + 0.12f * logo.value
                    scaleX = s
                    scaleY = s
                }
        ) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxR = size.minDimension / 2f
            drawCircle(
                color = accent.copy(alpha = 0.14f),
                radius = maxR * 0.98f,
                center = center
            )
            for (i in 0..3) {
                val t = ((phase + i / 4f) % 1f)
                val r = maxR * (0.18f + 0.82f * t)
                val alpha = (1f - t) * 0.7f
                drawCircle(
                    color = accent.copy(alpha = alpha),
                    radius = r,
                    center = center,
                    style = Stroke(width = 4.dp.toPx() * (1f - t * 0.5f))
                )
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.graphicsLayer {
                alpha = glow.value
                scaleX = logo.value
                scaleY = logo.value
            }
        ) {
            Text(
                "Sonar",
                style = MaterialTheme.typography.headlineMedium,
                color = accent
            )
            Text(
                "grab any audio",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
