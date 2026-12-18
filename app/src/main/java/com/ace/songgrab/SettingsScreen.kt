package com.ace.songgrab

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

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
    onFolderUriChange: (String?) -> Unit
) {
    val context = LocalContext.current
    val folderLabel = folderLabelFor(context, folderUri)
    val prefs = remember { context.getSharedPreferences("songgrab", Context.MODE_PRIVATE) }
    var showAddOns by remember { mutableStateOf(false) }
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
            onBack = { showAddOns = false }
        )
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
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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
                Text("Wi-Fi only", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Only download when connected to Wi-Fi",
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
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ChoiceButton(label: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) {
        Button(
            onClick = onClick,
            contentPadding = PaddingValues(horizontal = 14.dp)
        ) {
            Text(label)
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            contentPadding = PaddingValues(horizontal = 14.dp)
        ) {
            Text(label)
        }
    }
}
