package com.ace.songgrab

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun AddOnsScreen(
    sources: Set<String>,
    onSourcesChange: (Set<String>) -> Unit,
    peertubeServer: String,
    onPeertubeServerChange: (String) -> Unit,
    jamendoClientId: String,
    onJamendoChange: (String) -> Unit,
    onBack: () -> Unit
) {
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
            Text("Add-ons", style = MaterialTheme.typography.headlineSmall)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "Pick where Sonar searches. YouTube is built in and always on; the others are extras you can turn on or off",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
        for (option in SourceOption.values()) {
            SourceRow(
                option = option,
                checked = option.builtIn || option.id in sources
            ) { on ->
                if (!option.builtIn) {
                    val updated = if (on) sources + option.id else sources - option.id
                    onSourcesChange(updated)
                }
            }
            Spacer(Modifier.height(10.dp))
            if (option.id == "peertube") {
                OutlinedTextField(
                    value = peertubeServer,
                    onValueChange = onPeertubeServerChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("PeerTube server") },
                    placeholder = { Text("https://framatube.org") },
                    singleLine = true
                )
                Text(
                    "Any PeerTube server address works. New: https://joinpeertube.org/instances",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
            }
            if (option.id == "jamendo") {
                OutlinedTextField(
                    value = jamendoClientId,
                    onValueChange = onJamendoChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Jamendo client id (optional)") },
                    singleLine = true
                )
                Text(
                    "Optional: paste a free developer client id from developer.jamendo.com (app name: Sonar) to use Jamendo's API. Without one, Sonar reads Jamendo's public search page.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
            }
        }
        Text(
            "Spotify: a Spotify link only reads the track name and finds the audio on YouTube. Spotify's own audio is not downloaded.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "SoundCloud playlists: paste a SoundCloud set link and every track loads for Download all.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Internet Archive: archive.org audio items. Jamendo, ccMixter and Free Music Archive: Creative Commons music. Audius: artist-uploaded tracks. Pixabay: royalty-free music. Dailymotion and Vimeo: video pages. PeerTube: videos and audio from the server above. SoundCloud uses its public api without a login.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SourceRow(
    option: SourceOption,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    if (option.builtIn) "${option.label} · Built in" else "${option.label} · Add-on",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    option.blurb,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(8.dp))
            if (option.builtIn) {
                Switch(checked = true, onCheckedChange = null, enabled = false)
            } else {
                Switch(checked = checked, onCheckedChange = onCheckedChange)
            }
        }
    }
}
