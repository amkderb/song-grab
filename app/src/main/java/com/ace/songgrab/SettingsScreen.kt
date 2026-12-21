package com.ace.songgrab

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.atan2
import kotlin.math.hypot

private val ACCENT_COLORS = listOf(
    0xFF4ADE80L,
    0xFF60A5FAL,
    0xFFC084FCL,
    0xFFFBBF24L,
    0xFFFB7185L
)

@Composable
fun SettingsScreen(
    settings: AppSettings,
    onSettingsChange: (AppSettings) -> Unit,
    onBack: () -> Unit,
    folderUri: String?,
    onFolderUriChange: (String?) -> Unit,
    onOpenPlayer: () -> Unit = {}
) {
    val context = LocalContext.current
    val folderLabel = folderLabelFor(context, folderUri)
    val prefs = remember { context.getSharedPreferences("songgrab", Context.MODE_PRIVATE) }
    var showAddOns by remember { mutableStateOf(false) }
    var showDebug by remember { mutableStateOf(false) }
    var showStats by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var showWheel by remember { mutableStateOf(false) }
    var showTesting by remember { mutableStateOf(false) }
    var sources by remember { mutableStateOf(loadEnabledSources(prefs)) }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
            onFolderUriChange(uri.toString())
        }
    }

    if (showAddOns) {
        BackHandler { showAddOns = false }
        AddOnsScreen(
            sources = sources,
            onSourcesChange = { updated ->
                sources = updated
                saveEnabledSources(prefs, updated)
            },
            peertubeServer = settings.peertubeServer,
            onPeertubeServerChange = { onSettingsChange(settings.copy(peertubeServer = it)) },
            jamendoClientId = settings.jamendoClientId,
            onJamendoChange = { onSettingsChange(settings.copy(jamendoClientId = it)) },
            onBack = { showAddOns = false }
        )
        return
    }
    if (showDebug) {
        BackHandler { showDebug = false }
        DebugScreen(onBack = { showDebug = false }, onOpenPlayer = onOpenPlayer)
        return
    }
    if (showStats) {
        BackHandler { showStats = false }
        StatsScreen(onBack = { showStats = false })
        return
    }
    if (showAbout) {
        BackHandler { showAbout = false }
        AboutScreen(onBack = { showAbout = false })
        return
    }
    if (showTesting) {
        TestingScene(onBack = { showTesting = false })
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) {
                Text("Back")
            }
            Spacer(Modifier.width(8.dp))
            Text("Settings", style = MaterialTheme.typography.headlineSmall)
        }
        Spacer(Modifier.height(12.dp))

        Text("Theme", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChoiceButton("Dark", settings.theme == "dark") {
                onSettingsChange(settings.copy(theme = "dark"))
            }
            ChoiceButton("Light", settings.theme == "light") {
                onSettingsChange(settings.copy(theme = "light"))
            }
            ChoiceButton("Follow phone", settings.theme == "system") {
                onSettingsChange(settings.copy(theme = "system"))
            }
        }

        Spacer(Modifier.height(16.dp))
        Text("Accent colour", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            for (color in ACCENT_COLORS) {
                val selected = settings.accent == color
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color(color))
                        .border(
                            width = if (selected) 3.dp else 1.dp,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onBackground
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            shape = CircleShape
                        )
                        .clickable { onSettingsChange(settings.copy(accent = color)) }
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = { showWheel = !showWheel },
            contentPadding = PaddingValues(horizontal = 14.dp)
        ) {
            Text(if (showWheel) "Hide colour wheel" else "Custom colour")
        }
        if (showWheel) {
            Spacer(Modifier.height(8.dp))
            ColorWheel(
                current = settings.accent,
                onPick = { picked -> onSettingsChange(settings.copy(accent = picked)) }
            )
            Text(
                "Tap the wheel to pick any accent colour",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(Modifier.height(16.dp))
        Text("Font", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChoiceButton("Serif", settings.font == "serif") {
                onSettingsChange(settings.copy(font = "serif"))
            }
            ChoiceButton("Sans", settings.font == "sans") {
                onSettingsChange(settings.copy(font = "sans"))
            }
        }

        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Bold text", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Use bold weights everywhere",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = settings.bold,
                onCheckedChange = { onSettingsChange(settings.copy(bold = it)) }
            )
        }

        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("High contrast", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Stronger black and white backgrounds",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = settings.highContrast,
                onCheckedChange = { onSettingsChange(settings.copy(highContrast = it)) }
            )
        }

        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Compact list", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Smaller rows for small screens",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = settings.compactList,
                onCheckedChange = { onSettingsChange(settings.copy(compactList = it)) }
            )
        }

        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Auto play next preview", style = MaterialTheme.typography.titleMedium)
                Text(
                    "When a preview ends, play the next result",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = settings.autoPlayNext,
                onCheckedChange = { onSettingsChange(settings.copy(autoPlayNext = it)) }
            )
        }

        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Wi-Fi only queue", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Queue waits for Wi-Fi and pauses when you drop to mobile data",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = settings.wifiOnly,
                onCheckedChange = { onSettingsChange(settings.copy(wifiOnly = it)) }
            )
        }

        Spacer(Modifier.height(16.dp))
        Text("Subfolders", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            "Put saved files in a folder inside your save folder",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChoiceButton("Off", settings.subfolderMode == "off") {
                onSettingsChange(settings.copy(subfolderMode = "off"))
            }
            ChoiceButton("By source", settings.subfolderMode == "source") {
                onSettingsChange(settings.copy(subfolderMode = "source"))
            }
            ChoiceButton("By artist", settings.subfolderMode == "artist") {
                onSettingsChange(settings.copy(subfolderMode = "artist"))
            }
        }

        Spacer(Modifier.height(16.dp))
        Text("File names", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            "How saved files are named. Tokens: {title}, {artist}, {source}, {duration}, {date}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = settings.filenameTemplate,
            onValueChange = { onSettingsChange(settings.copy(filenameTemplate = it)) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("File name template") },
            singleLine = true
        )
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for ((label, tpl) in listOf(
                "Title - Artist" to "{title} - {artist}",
                "Artist - Title" to "{artist} - {title}",
                "Title" to "{title}",
                "Title [Source]" to "{title} [{source}]",
                "Title (date)" to "{title} ({date})"
            )) {
                ChoiceButton(label, settings.filenameTemplate == tpl) {
                    onSettingsChange(settings.copy(filenameTemplate = tpl))
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "Example: " + applyFilenameTemplate(
                settings.filenameTemplate,
                "Surah Al-Fatiha",
                "Mishary Rashid",
                "YouTube",
                222L,
                1734739200000L
            ) + ".mp3",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(Modifier.height(16.dp))
        Text("Add-ons", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            "Search sources: ${sourceSummary(sources)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { showAddOns = true },
            contentPadding = PaddingValues(horizontal = 14.dp)
        ) {
            Text("Manage sources")
        }

        Spacer(Modifier.height(16.dp))
        Text("Save folder", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            "Save to: $folderLabel",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = { picker.launch(null) },
                contentPadding = PaddingValues(horizontal = 14.dp)
            ) {
                Text("Change folder")
            }
            if (!folderUri.isNullOrBlank()) {
                Spacer(Modifier.width(8.dp))
                TextButton(
                    onClick = { onFolderUriChange(null) }
                ) {
                    Text("Reset to default")
                }
            }
        }

        Spacer(Modifier.height(20.dp))
        Text("App", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { showStats = true },
                contentPadding = PaddingValues(horizontal = 12.dp)
            ) {
                Text("Stats")
            }
            OutlinedButton(
                onClick = { showDebug = true },
                contentPadding = PaddingValues(horizontal = 12.dp)
            ) {
                Text("Debug")
            }
            OutlinedButton(
                onClick = { showAbout = true },
                contentPadding = PaddingValues(horizontal = 12.dp)
            ) {
                Text("About")
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = { showTesting = true },
            contentPadding = PaddingValues(horizontal = 12.dp)
        ) {
            Text("Testing")
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ChoiceButton(label: String, selected: Boolean, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val onAccent = MaterialTheme.colorScheme.onPrimary
    val bg by animateColorAsState(
        targetValue = if (selected) accent else Color.Transparent,
        animationSpec = tween(durationMillis = 200),
        label = "choiceBg"
    )
    val fg by animateColorAsState(
        targetValue = if (selected) onAccent else MaterialTheme.colorScheme.onSurface,
        animationSpec = tween(durationMillis = 200),
        label = "choiceFg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) accent else accent.copy(alpha = 0.45f),
        animationSpec = tween(durationMillis = 200),
        label = "choiceBorder"
    )
    val scale by animateFloatAsState(
        targetValue = if (selected) 1.05f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "choiceScale"
    )
    PressScale {
        Box(
            modifier = Modifier
                .padding(horizontal = 3.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(RoundedCornerShape(50))
                .background(bg)
                .border(1.dp, borderColor, RoundedCornerShape(50))
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(label, color = fg)
        }
    }
}

@Composable
private fun ColorWheel(current: Long, onPick: (Long) -> Unit) {
    val colors = listOf(
        Color(0xFFFF0000),
        Color(0xFFFFFF00),
        Color(0xFF00FF00),
        Color(0xFF00FFFF),
        Color(0xFF0000FF),
        Color(0xFFFF00FF),
        Color(0xFFFF0000)
    )
    Box(
        modifier = Modifier
            .size(200.dp)
            .clip(CircleShape)
            .border(2.dp, Color(current), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .size(196.dp)
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val dx = offset.x - cx
                        val dy = offset.y - cy
                        val radius = size.width / 2f
                        val dist = hypot(dx, dy)
                        val sat = (dist / radius).coerceIn(0f, 1f)
                        var deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
                        if (deg < 0f) deg += 360f
                        val rgb = android.graphics.Color.HSVToColor(floatArrayOf(deg, sat, 1f))
                        val picked = 0xFF000000L or (rgb.toLong() and 0xFFFFFFL)
                        onPick(picked)
                    }
                }
        ) {
            drawCircle(brush = Brush.sweepGradient(colors))
        }
    }
}
