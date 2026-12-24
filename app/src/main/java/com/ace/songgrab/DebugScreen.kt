package com.ace.songgrab

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DebugScreen(onBack: () -> Unit, onOpenPlayer: () -> Unit = {}) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val prefs = remember { prefsOf(context) }
    var crash by remember { mutableStateOf(readCrash(context)) }
    val debugScope = rememberCoroutineScope()
    var testResult by remember { mutableStateOf<String?>(null) }
    val prefsText = remember {
        buildString {
            val all = prefs.all.toSortedMap()
            for ((key, value) in all) {
                val text = value?.toString().orEmpty()
                val shown = if (text.length > 400) text.take(400) + "…" else text
                appendLine("$key = $shown")
            }
        }
    }
    val report = buildString {
        appendLine("Sonar debug")
        appendLine("version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine("build sha: ${BuildConfig.GIT_SHA}")
        appendLine("android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("device: ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("last error: ${prefs.getString("last_error", "none")}")
        appendLine()
        appendLine("prefs:")
        append(prefsText)
        if (crash != null) {
            appendLine()
            appendLine("crash:")
            append(crash)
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
            Spacer(Modifier.padding(horizontal = 4.dp))
            Text("Debug info", style = MaterialTheme.typography.headlineSmall)
        }
        Spacer(Modifier.height(8.dp))
        Text("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.titleMedium)
        Text("Build sha ${BuildConfig.GIT_SHA}", style = MaterialTheme.typography.bodyMedium)
        Text(
            "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
        Text("Last error", style = MaterialTheme.typography.titleMedium)
        Text(
            prefs.getString("last_error", "none") ?: "none",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
        Text("Settings and saved values", style = MaterialTheme.typography.titleMedium)
        SelectionContainer {
            Text(
                prefsText.ifBlank { "empty" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(12.dp))
        Text("Last crash", style = MaterialTheme.typography.titleMedium)
        if (crash == null) {
            Text(
                "No crash report saved",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            SelectionContainer {
                Text(crash.orEmpty(), style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = {
                clearCrash(context)
                crash = null
            }) {
                Text("Clear crash report")
            }
        }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = {
            try {
                val file = writeTestTone(context)
                val started = PlayerHub.playLocal(
                    context,
                    android.net.Uri.fromFile(file).toString(),
                    "Sonar test tone",
                    "Debug · 8 second tone"
                )
                if (started) onOpenPlayer()
                else recordLastError(context, "test tone did not start")
            } catch (e: Exception) {
                recordLastError(context, "test tone failed: ${e.message}")
            }
        }) {
            Text("Play test tone")
        }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = {
            try {
                DownloadHub.bind(context)
                DownloadHub.enqueueMany(
                    context,
                    listOf(
                        SongResult(
                            url = "sonar-test://one",
                            title = "Sonar test tone 1",
                            uploader = "Debug",
                            duration = 8,
                            direct = true,
                            source = "Debug"
                        ),
                        SongResult(
                            url = "sonar-test://two",
                            title = "Sonar test tone 2",
                            uploader = "Debug",
                            duration = 8,
                            direct = true,
                            source = "Debug"
                        )
                    ),
                    DownloadMode.AUDIO
                )
            } catch (e: Exception) {
                recordLastError(context, "test download failed: ${e.message}")
            }
        }) {
            Text("Test download")
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val sample = "TUL8TE - the popular ones (copy the list into Sonar → Search → PASTE LIST and it takes the batch):\n1. Heseeny\n\"El Hob Gany\"\n- Habibi Leh\n• Ma Tegi A'adi Aleiki"
                val parsed = parseBatchLines(sample)
                testResult = "batch cleanup: ${parsed.size} lines · ${parsed.joinToString(" / ")}"
            }) {
                Text("Test batch cleanup")
            }
            OutlinedButton(onClick = {
                testResult = "testing lyrics…"
                debugScope.launch {
                    val res = withContext(Dispatchers.IO) {
                        try {
                            val text = fetchLyricsSmart("Eminem", "Lose Yourself")
                            "lyrics ok: ${text.length} chars"
                        } catch (e: Exception) {
                            "lyrics: ${e.message ?: e.javaClass.simpleName}"
                        }
                    }
                    testResult = res
                }
            }) {
                Text("Test lyrics")
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val sample = "[00:02.00]First line\n[01:00.00]Second line\n[03:00.00]Last line"
                val lines = parseTimedLyrics(sample)
                val shift = computeLyricShift(lines, 210000L, 0L)
                val plain = parseTimedLyrics("just a plain line\nanother plain line")
                val ok = lines.size == 3 && lines.first().timeMs == 2000L && shift == 19500L &&
                    plain.size == 2 && plain.all { it.timeMs < 0L }
                testResult = if (ok) "lyric sync: ok shift $shift ms · ${lines.size} lines"
                else "lyric sync: FAIL lines=${lines.size} shift=$shift plain=${plain.size}"
            }) {
                Text("Test lyric sync")
            }
        }
        testResult?.let { res ->
            Spacer(Modifier.height(6.dp))
            Text(res, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { clipboard.setText(AnnotatedString(report)) }) {
                Text("Copy debug info")
            }
            OutlinedButton(onClick = {
                recordLastError(context, "manual mark from debug screen")
            }) {
                Text("Mark error time")
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

private fun writeTestTone(context: android.content.Context): java.io.File {
    val file = java.io.File(context.cacheDir, "sonar_test_tone.wav")
    val sampleRate = 22050
    val seconds = 8
    val samples = sampleRate * seconds
    val dataSize = samples * 2
    val out = java.io.ByteArrayOutputStream(44 + dataSize)
    fun le16(v: Int) {
        out.write(v and 0xFF)
        out.write((v shr 8) and 0xFF)
    }
    fun le32(v: Int) {
        out.write(v and 0xFF)
        out.write((v shr 8) and 0xFF)
        out.write((v shr 16) and 0xFF)
        out.write((v shr 24) and 0xFF)
    }
    out.write("RIFF".toByteArray())
    le32(36 + dataSize)
    out.write("WAVE".toByteArray())
    out.write("fmt ".toByteArray())
    le32(16)
    le16(1)
    le16(1)
    le32(sampleRate)
    le32(sampleRate * 2)
    le16(2)
    le16(16)
    out.write("data".toByteArray())
    le32(dataSize)
    for (i in 0 until samples) {
        val t = i.toDouble() / sampleRate
        val env = kotlin.math.min(1.0, kotlin.math.min(t * 4.0, (seconds - t) * 4.0))
        val tone = 0.5 * kotlin.math.sin(2.0 * Math.PI * 440.0 * t) +
            0.25 * kotlin.math.sin(2.0 * Math.PI * 660.0 * t * 1.5)
        val sample = (tone * env * 14000.0).toInt().coerceIn(-32768, 32767)
        le16(sample and 0xFFFF)
    }
    file.writeBytes(out.toByteArray())
    return file
}
