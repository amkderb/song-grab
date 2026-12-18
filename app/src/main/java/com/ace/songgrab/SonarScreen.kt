package com.ace.songgrab

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SonarScreen(onOpenSettings: () -> Unit, folderUri: String?) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("songgrab", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val player = remember { SimplePlayer(context) }
    val previewPlayer = remember { PreviewPlayer(context) }
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }
    DisposableEffect(Unit) {
        onDispose {
            player.release()
            previewPlayer.release()
        }
    }
    LaunchedEffect(Unit) {
        DownloadHub.bind(context)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            try {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } catch (_: Exception) {
            }
        }
    }

    val queue = DownloadHub.queue
    val history = DownloadHub.history
    var tab by remember { mutableStateOf(0) }
    var playingKey by remember { mutableStateOf<String?>(null) }
    var previewKey by remember { mutableStateOf<String?>(null) }
    var previewLoading by remember { mutableStateOf(false) }
    var previewPlaying by remember { mutableStateOf(false) }
    var previewError by remember { mutableStateOf<String?>(null) }
    var previewProgress by remember { mutableStateOf(0f) }
    LaunchedEffect(previewKey, previewPlaying) {
        while (previewKey != null && previewPlaying) {
            previewProgress = previewPlayer.progress()
            delay(400)
        }
    }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<SongResult>>(emptyList()) }
    var isCollection by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var searching by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(true) }
    var pending by remember { mutableStateOf<Pair<SongResult, DownloadMode>?>(null) }
    var choiceItem by remember { mutableStateOf<SongResult?>(null) }
    val folderLabel = folderLabelFor(context, folderUri)

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val item = pending
        pending = null
        if (granted && item != null) {
            DownloadHub.enqueue(context, item.first, item.second)
        } else if (!granted) {
            Toast.makeText(context, "Storage permission is needed to save", Toast.LENGTH_SHORT).show()
        }
    }
    fun stopPreview() {
        previewPlayer.stop()
        previewKey = null
        previewLoading = false
        previewPlaying = false
        previewError = null
        previewProgress = 0f
    }

    fun togglePreview(item: SongResult) {
        val url = item.url
        val same = previewKey == url
        if (same && previewError == null) {
            stopPreview()
            return
        }
        stopPreview()
        player.stop()
        playingKey = null
        previewKey = url
        previewLoading = true
        scope.launch {
            try {
                val streamUrl = withContext(Dispatchers.IO) { resolveAudioStreamUrl(item) }
                if (previewKey != url) return@launch
                val started = previewPlayer.play(
                    streamUrl,
                    onStarted = {
                        if (previewKey == url) {
                            previewLoading = false
                            previewPlaying = true
                        }
                    },
                    onDone = {
                        if (previewKey == url) stopPreview()
                    },
                    onError = { msg ->
                        if (previewKey == url) {
                            previewLoading = false
                            previewPlaying = false
                            previewError = msg
                        }
                    }
                )
                if (!started && previewKey == url) {
                    previewLoading = false
                    previewPlaying = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (previewKey == url) {
                    previewLoading = false
                    previewPlaying = false
                    previewError = describeErrorText(e)
                }
            }
        }
    }

    fun togglePlay(key: String, ref: String) {
        if (previewKey != null) stopPreview()
        if (playingKey == key) {
            player.stop()
            playingKey = null
        } else {
            player.stop()
            val ok = player.play(ref) { playingKey = null }
            if (ok) {
                playingKey = key
            } else {
                playingKey = null
                Toast.makeText(context, "Cannot play this file", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun queueItem(item: SongResult, mode: DownloadMode) {
        val needsPermission = Build.VERSION.SDK_INT < 29 &&
            folderUri.isNullOrBlank() &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            pending = Pair(item, mode)
            permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            DownloadHub.enqueue(context, item, mode)
        }
    }

    fun runSearch(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        searching = true
        message = null
        messageIsError = true
        selected = emptySet()
        val enabled = loadEnabledSources(prefs)
        scope.launch {
            try {
                val outcome = withContext(Dispatchers.IO) { searchAll(text, enabled) }
                isCollection = outcome.isCollection
                results = outcome.items.take(if (outcome.isCollection) 100 else 20)
                if (results.isEmpty()) {
                    message = outcome.note ?: "No results found"
                    val note = outcome.note
                    messageIsError = note != null && (
                        note.contains("failed", ignoreCase = true) ||
                            note.contains("error", ignoreCase = true) ||
                            note.contains("Unsupported", ignoreCase = true) ||
                            note.contains("Could not", ignoreCase = true) ||
                            note.contains("returned", ignoreCase = true) ||
                            note.contains("HTTP")
                        )
                } else {
                    message = outcome.note
                    messageIsError = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                results = emptyList()
                isCollection = false
                message = "Failed: ${e.message ?: e.javaClass.simpleName}"
                messageIsError = true
            } finally {
                searching = false
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Sonar",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = { tab = 0 },
                contentPadding = PaddingValues(horizontal = 8.dp)
            ) {
                Text(if (tab == 0) "[Search]" else "Search")
            }
            TextButton(
                onClick = { tab = 1 },
                contentPadding = PaddingValues(horizontal = 8.dp)
            ) {
                Text(if (tab == 1) "[Browser]" else "Browser")
            }
            TextButton(onClick = onOpenSettings) {
                Text("Settings")
            }
        }
        Spacer(Modifier.height(4.dp))

        if (tab == 1) {
            BrowserTab(
                modifier = Modifier.weight(1f),
                onQueue = { item, mode -> queueItem(item, mode) }
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Search audio, or paste a link") },
                    singleLine = true
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { runSearch(query) },
                    enabled = !searching && query.isNotBlank()
                ) {
                    Text(if (searching) "…" else "Search")
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = {
                        val pasted = clipboard.getText()?.text?.trim().orEmpty()
                        if (pasted.isNotEmpty()) {
                            query = pasted
                            runSearch(pasted)
                        } else {
                            message = "Clipboard is empty"
                        }
                    },
                    enabled = !searching
                ) {
                    Text("Paste link")
                }
                Text(
                    "Save to: $folderLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            message?.let { msg ->
                Text(
                    msg,
                    color = if (messageIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (searching) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 8.dp)
            ) {
                if (queue.isNotEmpty()) {
                    item(key = "queue-title") {
                        Text("Download queue", style = MaterialTheme.typography.titleMedium)
                    }
                    itemsIndexed(queue, key = { _, e -> "q:" + e.key }) { index, entry ->
                        QueueRow(
                            entry = entry,
                            isPlaying = playingKey == "q:${entry.key}",
                            canUp = index > 0,
                            canDown = index < queue.size - 1,
                            onPause = { DownloadHub.pause(entry.key) },
                            onResume = { DownloadHub.resume(context, entry.key) },
                            onCancel = { DownloadHub.cancel(context, entry) },
                            onRetry = { DownloadHub.retry(context, entry.key) },
                            onPlay = {
                                entry.ref?.let { togglePlay("q:${entry.key}", it) }
                            },
                            onUp = { DownloadHub.move(entry.key, -1) },
                            onDown = { DownloadHub.move(entry.key, 1) }
                        )
                    }
                }
                if (results.isNotEmpty()) {
                    item(key = "results-title") {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (isCollection) "Playlist · ${results.size} items" else "Results",
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                if (selected.isNotEmpty()) {
                                    Button(
                                        onClick = {
                                            val picks = results.filter { it.url in selected }
                                            DownloadHub.enqueueMany(context, picks, DownloadMode.AUDIO)
                                            selected = emptySet()
                                        },
                                        modifier = Modifier.height(36.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp)
                                    ) {
                                        Text("Download selected (${selected.size})")
                                    }
                                }
                            }
                            if (isCollection) {
                                Spacer(Modifier.height(4.dp))
                                Button(
                                    onClick = {
                                        DownloadHub.enqueueMany(context, results, DownloadMode.AUDIO)
                                    },
                                    modifier = Modifier.height(36.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp)
                                ) {
                                    Text("Download all (${results.size}) as audio")
                                }
                            }
                        }
                    }
                    items(results, key = { "r:" + it.url }) { item ->
                        val previewActive = previewKey == item.url
                        ResultRow(
                            item = item,
                            selected = item.url in selected,
                            queuedStatus = DownloadHub.statusFor(item.url),
                            preview = PreviewRowState(
                                active = previewActive,
                                loading = previewActive && previewLoading,
                                playing = previewActive && previewPlaying,
                                error = if (previewActive) previewError else null,
                                progress = if (previewActive) previewProgress else 0f
                            ),
                            onToggle = {
                                selected = if (item.url in selected) {
                                    selected - item.url
                                } else {
                                    selected + item.url
                                }
                            },
                            onPreview = { togglePreview(item) },
                            onDownload = { choiceItem = item }
                        )
                    }
                }
                if (history.isNotEmpty()) {
                    item(key = "history-title") {
                        Text("History", style = MaterialTheme.typography.titleMedium)
                    }
                    itemsIndexed(history, key = { index, h -> "h:$index:${h.date}" }) { index, h ->
                        HistoryRow(
                            entry = h,
                            isPlaying = playingKey == "h:$index:${h.date}",
                            onPlay = { togglePlay("h:$index:${h.date}", h.ref) }
                        )
                    }
                }
            }

            Text(
                "Personal use only.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp)
            )
        }
    }

    choiceItem?.let { item ->
        DownloadChoiceDialog(
            title = item.title,
            onPick = { mode ->
                choiceItem = null
                queueItem(item, mode)
            },
            onDismiss = { choiceItem = null }
        )
    }
}

@Composable
private fun DownloadChoiceDialog(
    title: String,
    onPick: (DownloadMode) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        text = {
            Text(
                "Download as audio (saved as mp3 with tags) or as video (muxed mp4 up to 720p)?",
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { onPick(DownloadMode.AUDIO) }) {
                    Text("Audio")
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { onPick(DownloadMode.VIDEO) }) {
                    Text("Video")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun QueueRow(
    entry: QueueEntry,
    isPlaying: Boolean,
    canUp: Boolean,
    canDown: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onPlay: () -> Unit,
    onUp: () -> Unit,
    onDown: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(
                entry.song.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val meta = listOfNotNull(
                if (entry.mode == DownloadMode.VIDEO) "Video" else "Audio",
                entry.song.uploader.takeIf { it.isNotBlank() },
                entry.message
            ).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(
                    meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (entry.status == QueueStatus.DOWNLOADING) {
                Spacer(Modifier.height(6.dp))
                val p = entry.progress
                if (p > 0f) {
                    LinearProgressIndicator(
                        progress = { p },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(6.dp))
            } else {
                Spacer(Modifier.height(6.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (entry.status == QueueStatus.QUEUED) {
                    TextButton(
                        onClick = onUp,
                        enabled = canUp,
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) {
                        Text("↑")
                    }
                    TextButton(
                        onClick = onDown,
                        enabled = canDown,
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) {
                        Text("↓")
                    }
                }
                when (entry.status) {
                    QueueStatus.QUEUED -> {
                        Button(
                            onClick = onCancel,
                            modifier = Modifier.height(36.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp)
                        ) {
                            Text("Cancel")
                        }
                    }
                    QueueStatus.DOWNLOADING -> {
                        Button(
                            onClick = onPause,
                            modifier = Modifier.height(36.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp)
                        ) {
                            Text("Pause")
                        }
                        Spacer(Modifier.width(6.dp))
                        TextButton(onClick = onCancel) {
                            Text("Cancel")
                        }
                    }
                    QueueStatus.PAUSED -> {
                        Button(
                            onClick = onResume,
                            modifier = Modifier.height(36.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp)
                        ) {
                            Text("Resume")
                        }
                        Spacer(Modifier.width(6.dp))
                        TextButton(onClick = onCancel) {
                            Text("Cancel")
                        }
                    }
                    QueueStatus.FAILED -> {
                        Button(
                            onClick = onRetry,
                            modifier = Modifier.height(36.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp)
                        ) {
                            Text("Retry")
                        }
                        Spacer(Modifier.width(6.dp))
                        TextButton(onClick = onCancel) {
                            Text("Remove")
                        }
                    }
                    QueueStatus.DONE -> {
                        Button(
                            onClick = onPlay,
                            modifier = Modifier.height(36.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp)
                        ) {
                            Text(if (isPlaying) "Stop" else "Play")
                        }
                        Spacer(Modifier.width(6.dp))
                        TextButton(onClick = onCancel) {
                            Text("Remove")
                        }
                    }
                    else -> {
                        TextButton(onClick = onCancel) {
                            Text("Remove")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultRow(
    item: SongResult,
    selected: Boolean,
    queuedStatus: QueueStatus?,
    preview: PreviewRowState,
    onToggle: () -> Unit,
    onPreview: () -> Unit,
    onDownload: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = selected, onCheckedChange = { onToggle() })
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = buildString {
                    val source = sourceLabelForUrl(item.url)
                    if (source.isNotBlank()) append(source)
                    if (item.uploader.isNotBlank()) {
                        if (isNotEmpty()) append(" · ")
                        append(item.uploader)
                    }
                    val dur = fmtDuration(item.duration)
                    if (dur.isNotEmpty()) {
                        if (isNotEmpty()) append(" · ")
                        append(dur)
                    }
                }
                if (meta.isNotEmpty()) {
                    Text(
                        meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (preview.active) {
                    Spacer(Modifier.height(4.dp))
                    when {
                        preview.loading || preview.playing -> {
                            if (preview.playing) {
                                LinearProgressIndicator(
                                    progress = { preview.progress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(3.dp)
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(3.dp)
                                )
                            }
                        }
                        preview.error != null -> {
                            Text(
                                "Preview failed: ${preview.error}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            TextButton(
                onClick = onPreview,
                modifier = Modifier.height(36.dp),
                contentPadding = PaddingValues(horizontal = 6.dp)
            ) {
                Text(if (preview.loading || preview.playing) "Stop" else "Play")
            }
            Spacer(Modifier.width(2.dp))
            val label = when (queuedStatus) {
                QueueStatus.QUEUED -> "Queued"
                QueueStatus.DOWNLOADING -> "Downloading"
                QueueStatus.PAUSED -> "Paused"
                QueueStatus.DONE -> "Downloaded"
                QueueStatus.FAILED -> "Retry"
                else -> "Download"
            }
            val blocked = queuedStatus == QueueStatus.QUEUED ||
                queuedStatus == QueueStatus.DOWNLOADING ||
                queuedStatus == QueueStatus.PAUSED
            Button(
                onClick = onDownload,
                enabled = !blocked,
                modifier = Modifier.height(36.dp),
                contentPadding = PaddingValues(horizontal = 10.dp)
            ) {
                Text(label)
            }
        }
    }
}

@Composable
private fun HistoryRow(
    entry: HistoryEntry,
    isPlaying: Boolean,
    onPlay: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    entry.title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${entry.path} · ${fmtDate(entry.date)} · ${formatByteSize(entry.size)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = onPlay,
                modifier = Modifier.height(36.dp),
                contentPadding = PaddingValues(horizontal = 14.dp)
            ) {
                Text(if (isPlaying) "Stop" else "Play")
            }
        }
    }
}

private fun fmtDate(millis: Long): String {
    return SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(millis))
}

private fun fmtDuration(seconds: Long): String {
    if (seconds <= 0) return ""
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%d:%02d", m, s)
    }
}
