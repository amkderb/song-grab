package com.ace.songgrab

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

data class PlayerBarState(
    val title: String,
    val subtitle: String,
    val isPreview: Boolean,
    val progress: Float,
    val speed: Float,
    val eqPreset: String,
    val boost: Boolean,
    val mono: Boolean,
    val sleepLeftSec: Int,
    val meterOn: Boolean,
    val level: Float
)

class PlayerBarActions(
    val onExpand: () -> Unit,
    val onStop: () -> Unit,
    val onCycleSpeed: () -> Unit,
    val onPickEq: (String) -> Unit,
    val onToggleBoost: () -> Unit,
    val onToggleMono: () -> Unit,
    val onPickSleep: (Int) -> Unit,
    val onToggleMeter: () -> Unit
)

@Composable
fun LevelBars(level: Float, active: Boolean) {
    val accent = MaterialTheme.colorScheme.primary
    val color = if (active) accent else MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(modifier = Modifier.size(width = 42.dp, height = 16.dp)) {
        val bars = 6
        val gap = 2.dp.toPx()
        val barWidth = (size.width - gap * (bars - 1)) / bars
        val l = level.coerceIn(0f, 1f)
        for (i in 0 until bars) {
            val weight = (i + 1f) / bars
            val h = (0.15f + 0.85f * l * (0.5f + 0.5f * weight)) * size.height
            val left = i * (barWidth + gap)
            drawRect(
                color = color.copy(alpha = if (active) 0.55f + 0.45f * weight else 0.35f),
                topLeft = Offset(left, size.height - h),
                size = Size(barWidth, h)
            )
        }
    }
}

@Composable
fun PlayerBar(state: PlayerBarState, actions: PlayerBarActions) {
    var showSleep by remember { mutableStateOf(false) }
    var showEq by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state.isPreview) {
                    LevelBars(level = state.level, active = state.meterOn)
                    Spacer(Modifier.width(6.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        state.title.ifBlank { "Playing" },
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        buildString {
                            append(state.subtitle)
                            if (state.sleepLeftSec > 0) {
                                append(" · sleep ")
                                append(formatDuration(state.sleepLeftSec.toLong()))
                            }
                            if (state.boost) append(" · boost")
                            if (state.mono) append(" · mono")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(
                    onClick = actions.onExpand,
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) {
                    Text("Open")
                }
                TextButton(
                    onClick = actions.onStop,
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Text("Stop")
                }
            }
            if (state.isPreview) {
                LinearProgressIndicator(
                    progress = { state.progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                )
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SmallChip("${state.speed}x") { actions.onCycleSpeed() }
                SmallChip(if (state.eqPreset == "off") "EQ off" else "EQ ${state.eqPreset}") { showEq = true }
                SmallChip(if (state.boost) "Boost on" else "Boost") { actions.onToggleBoost() }
                SmallChip(if (state.mono) "Mono on" else "Mono") { actions.onToggleMono() }
                SmallChip(if (state.sleepLeftSec > 0) "Sleep ${formatDuration(state.sleepLeftSec.toLong())}" else "Sleep") {
                    showSleep = true
                }
                SmallChip(if (state.meterOn) "Meter on" else "Meter") { actions.onToggleMeter() }
            }
        }
    }
    if (showSleep) {
        AlertDialog(
            onDismissRequest = { showSleep = false },
            title = { Text("Sleep timer") },
            text = { Text("Stop playback after this long. Off stops the timer.", style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                Column {
                    Row {
                        for (m in listOf(0, 5, 10)) {
                            TextButton(onClick = {
                                actions.onPickSleep(m)
                                showSleep = false
                            }) {
                                Text(if (m == 0) "Off" else "${m}m")
                            }
                        }
                    }
                    Row {
                        for (m in listOf(15, 30, 60)) {
                            TextButton(onClick = {
                                actions.onPickSleep(m)
                                showSleep = false
                            }) {
                                Text("${m}m")
                            }
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showSleep = false }) {
                    Text("Close")
                }
            }
        )
    }
    if (showEq) {
        AlertDialog(
            onDismissRequest = { showEq = false },
            title = { Text("Equalizer") },
            text = {
                Column {
                    for (preset in PlayerFx.EQ_PRESETS) {
                        val label = when (preset) {
                            "off" -> "Off"
                            "flat" -> "Flat"
                            "bass" -> "Bass"
                            "vocal" -> "Vocal"
                            "treble" -> "Treble"
                            else -> preset
                        }
                        if (preset == state.eqPreset) {
                            Button(
                                onClick = {
                                    actions.onPickEq(preset)
                                    showEq = false
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(label)
                            }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    actions.onPickEq(preset)
                                    showEq = false
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(label)
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showEq = false }) {
                    Text("Close")
                }
            }
        )
    }
}

@Composable
private fun SmallChip(label: String, onClick: () -> Unit) {
    PressScale {
        OutlinedButton(
            onClick = onClick,
            contentPadding = PaddingValues(horizontal = 8.dp),
            modifier = Modifier.padding(horizontal = 2.dp).height(30.dp)
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall)
        }
    }
}
