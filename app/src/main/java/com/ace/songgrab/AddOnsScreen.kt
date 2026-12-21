package com.ace.songgrab

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.Locale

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
    val scope = rememberCoroutineScope()
    var tests by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var testingAll by remember { mutableStateOf(false) }

    fun runOne(option: SourceOption) {
        if (tests[option.id] == "Testing…") return
        tests = tests + (option.id to "Testing…")
        scope.launch {
            val report = testSource(option)
            tests = tests + (option.id to testLine(report))
        }
    }

    fun runAll() {
        if (testingAll) return
        testingAll = true
        val options = SourceOption.values().filter { it.builtIn || it.id in sources }
        tests = tests + options.associate { it.id to "Testing…" }
        scope.launch {
            try {
                val results = coroutineScope {
                    options.map { option ->
                        async { option.id to testSource(option) }
                    }.awaitAll()
                }
                val updated = tests.toMutableMap()
                for ((id, report) in results) updated[id] = testLine(report)
                tests = updated
            } finally {
                testingAll = false
            }
        }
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
            Text("Add-ons", style = MaterialTheme.typography.headlineSmall)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "Pick where Sonar searches. YouTube is built in and always on; the others are extras you can turn on or off",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = { runAll() },
            enabled = !testingAll,
            contentPadding = PaddingValues(horizontal = 14.dp)
        ) {
            Text(if (testingAll) "Testing sources…" else "Test all sources")
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "Each test runs a small search on that source and shows how many results came back and how long it took",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
        for (option in SourceOption.values()) {
            SourceRow(
                option = option,
                checked = option.builtIn || option.id in sources,
                testState = tests[option.id],
                onTest = { runOne(option) }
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

private fun testLine(report: SourceReport): String {
    val secs = String.format(Locale.US, "%.1f", report.ms / 1000.0)
    val err = report.error
    return if (err == null) {
        "OK · ${report.count} results · $secs s"
    } else {
        "Failed · $err · $secs s"
    }
}

@Composable
private fun SourceRow(
    option: SourceOption,
    checked: Boolean,
    testState: String?,
    onTest: () -> Unit,
    onCheckedChange: (Boolean) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = onTest,
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Text(if (testState == "Testing…") "Testing…" else "Test")
                }
                if (testState != null) {
                    Text(
                        testState,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (testState.startsWith("Failed")) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
        }
    }
}
