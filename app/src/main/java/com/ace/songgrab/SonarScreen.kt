package com.ace.songgrab

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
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
    DisposableEffect(Unit) {
        onDispose {
            player.release()
            previewPlayer.release()
        }
    }

    val queue = remember { mutableStateListOf<QueueEntry>() }
    val activeJobs = remember { mutableStateMapOf<String, Job>() }
    val activeControls = remember { mutableStateMapOf<String, DownloadControl>() }
    var workerRunning by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(readHistory(prefs)) }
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
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var searching by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(true) }
    var pending by remember { mutableStateOf<SongResult?>(null) }
    val folderLabel = folderLabelFor(context, folderUri)

    fun updateEntry(key: String, change: (QueueEntry) -> QueueEntry) {
        val index = queue.indexOfFirst { it.key == key }
        if (index >= 0) queue[index] = change(queue[index])
    }

    fun finishDownload(entry: QueueEntry, saved: SavedFile) {
        updateEntry(entry.key) {
            it.copy(
                status = QueueStatus.DONE,
                progress = 1f,
                message = "Saved",
                ref = saved.ref,
                name = saved.name,
                path = saved.path,
                bytes = saved.size
            )
        }
        val item = HistoryEntry(
            title = entry.song.title,
            path = saved.path,
            ref = saved.ref,
            date = System.currentTimeMillis(),
            size = saved.size
        )
        history = (listOf(item) + history).take(200)
        writeHistory(prefs, history)
        Toast.makeText(context, "Saved: ${saved.name}", Toast.LENGTH_LONG).show()
    }

    fun startWorker() {
        if (workerRunning) return
        workerRunning = true
        scope.launch {
            try {
                while (true) {
                    val next = queue.firstOrNull { it.status == QueueStatus.QUEUED } ?: break
                    val key = next.key
                    if (prefs.getBoolean("wifi_only", false) && !isOnWifi(context)) {
                        updateEntry(key) {
                            it.copy(
                                status = QueueStatus.FAILED,
                                message = "Wi-Fi only is on. Connect to Wi-Fi and tap Retry."
                            )
                        }
                        continue
                    }
                    updateEntry(key) {
                        it.copy(
                            status = QueueStatus.DOWNLOADING,
                            message = if (it.bytes > 0) "Resuming…" else "Preparing…"
                        )
                    }
                    val targetFolder = prefs.getString("folder_uri", null)
                    val resumeFrom = if (next.ref != null && next.bytes > 0) {
                        PartialDownload(
                            name = next.name ?: "",
                            ref = next.ref,
                            path = next.path ?: "",
                            suffix = next.suffix ?: "m4a",
                            bytes = next.bytes
                        )
                    } else {
                        null
                    }
                    val control = DownloadControl()
                    control.bytesDone = resumeFrom?.bytes ?: 0L
                    activeControls[key] = control
                    val job = launch {
                        try {
                            val saved = withContext(Dispatchers.IO) {
                                downloadSong(context, next.song, targetFolder, resumeFrom, control) { pct ->
                                    withContext(Dispatchers.Main) {
                                        updateEntry(key) { it.copy(progress = pct) }
                                    }
                                }
                            }
                            finishDownload(next, saved)
                        } catch (p: PauseException) {
                            val partial = p.partial
                            updateEntry(key) {
                                it.copy(
                                    status = QueueStatus.PAUSED,
                                    message = "Paused",
                                    ref = partial.ref,
                                    name = partial.name,
                                    path = partial.path,
                                    suffix = partial.suffix,
                                    bytes = partial.bytes
                                )
                            }
                        } catch (e: CancellationException) {
                            updateEntry(key) {
                                it.copy(status = QueueStatus.CANCELLED, message = "Cancelled")
                            }
                        } catch (e: Exception) {
                            val msg = e.message ?: e.javaClass.simpleName
                            updateEntry(key) {
                                it.copy(status = QueueStatus.FAILED, message = "Failed: $msg")
                            }
                            Toast.makeText(context, "Download failed: $msg", Toast.LENGTH_LONG).show()
                        }
                    }
                    activeJobs[key] = job
                    job.join()
                    activeJobs.remove(key)
                    activeControls.remove(key)
                }
            } finally {
                workerRunning = false
            }
        }
    }

    fun enqueue(item: SongResult) {
        val existing = queue.firstOrNull { it.key == item.url }
        if (existing != null && existing.status != QueueStatus.CANCELLED &&
            existing.status != QueueStatus.FAILED
        ) {
            return
        }
        if (existing != null) queue.remove(existing)
        queue.add(QueueEntry(key = item.url, song = item))
        startWorker()
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val item = pending
        pending = null
        if (granted && item != null) {
            enqueue(item)
        } else if (!granted) {
            Toast.makeText(context, "Storage permission is needed to save", Toast.LENGTH_SHORT).show()
        }
    }

    fun requestDownload(item: SongResult) {
        val needsPermission = Build.VERSION.SDK_INT < 29 &&
            folderUri.isNullOrBlank() &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            pending = item
            permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            enqueue(item)
        }
    }

    fun resumeEntry(entry: QueueEntry) {
        updateEntry(entry.key) {
            it.copy(status = QueueStatus.QUEUED, message = "Queued", progress = 0f)
        }
        startWorker()
    }

    fun pauseEntry(entry: QueueEntry) {
        activeControls[entry.key]?.pauseRequested = true
    }

    fun deletePartial(target: Context, entry: QueueEntry) {
        val ref = entry.ref ?: return
        try {
            if (ref.startsWith("content://")) {
                target.contentResolver.delete(Uri.parse(ref), null, null)
            } else {
                File(ref).delete()
            }
        } catch (_: Exception) {
        }
    }

    fun cancelOrRemove(entry: QueueEntry) {
        when (entry.status) {
            QueueStatus.QUEUED -> updateEntry(entry.key) {
                it.copy(status = QueueStatus.CANCELLED, message = "Cancelled")
            }
            QueueStatus.DOWNLOADING -> activeJobs[entry.key]?.cancel()
            QueueStatus.PAUSED -> {
                deletePartial(context, entry)
                queue.remove(entry)
            }
            else -> {
                if (playingKey == "q:${entry.key}") {
                    player.stop()
                    playingKey = null
                }
                queue.remove(entry)
            }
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
                results = outcome.items.take(20)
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
                message = "Failed: ${e.message ?: e.javaClass.simpleName}"
                messageIsError = true
            } finally {
                searching = false
            }
        }
    }

    fun downloadSelected() {
        val picks = results.filter { it.url in selected }
        for (item in picks) {
            enqueue(item)
        }
        selected = emptySet()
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
            TextButton(onClick = onOpenSettings) {
                Text("Settings")
            }
        }
        Spacer(Modifier.height(6.dp))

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
                items(queue, key = { "q:" + it.key }) { entry ->
                    QueueRow(
                        entry = entry,
                        isPlaying = playingKey == "q:${entry.key}",
                        onPause = { pauseEntry(entry) },
                        onResume = { resumeEntry(entry) },
                        onCancel = { cancelOrRemove(entry) },
                        onPlay = {
                            entry.ref?.let { togglePlay("q:${entry.key}", it) }
                        }
                    )
                }
            }
            if (results.isNotEmpty()) {
                item(key = "results-title") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Results",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f)
                        )
                        if (selected.isNotEmpty()) {
                            Button(
                                onClick = { downloadSelected() },
                                modifier = Modifier.height(36.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp)
                            ) {
                                Text("Download selected (${selected.size})")
                            }
                        }
                    }
                }
                items(results, key = { "r:" + it.url }) { item ->
                    val previewActive = previewKey == item.url
                    ResultRow(
                        item = item,
                        selected = item.url in selected,
                        queuedStatus = queue.firstOrNull { it.key == item.url }?.status,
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
                        onDownload = { requestDownload(item) }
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

@Composable
private fun QueueRow(
    entry: QueueEntry,
    isPlaying: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onPlay: () -> Unit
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
                entry.song.uploader.takeIf { it.isNotBlank() },
                entry.message
            ).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(
                    meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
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
                queuedStatus == QueueStatus.PAUSED ||
                queuedStatus == QueueStatus.DONE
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
                    "${entry.path} · ${fmtDate(entry.date)} · ${fmtSize(entry.size)}",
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


private fun readHistory(prefs: android.content.SharedPreferences): List<HistoryEntry> {
    val raw = prefs.getString("history", null) ?: return emptyList()
    return try {
        val array = JSONArray(raw)
        (0 until array.length()).map { index ->
            val obj = array.getJSONObject(index)
            HistoryEntry(
                title = obj.optString("title"),
                path = obj.optString("path"),
                ref = obj.optString("ref"),
                date = obj.optLong("date"),
                size = obj.optLong("size")
            )
        }
    } catch (e: Exception) {
        emptyList()
    }
}

private fun writeHistory(prefs: android.content.SharedPreferences, list: List<HistoryEntry>) {
    val array = JSONArray()
    for (entry in list) {
        array.put(
            JSONObject().apply {
                put("title", entry.title)
                put("path", entry.path)
                put("ref", entry.ref)
                put("date", entry.date)
                put("size", entry.size)
            }
        )
    }
    prefs.edit().putString("history", array.toString()).apply()
}

private fun fmtDate(millis: Long): String {
    return SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(millis))
}

private fun fmtSize(bytes: Long): String {
    if (bytes <= 0) return "0 KB"
    if (bytes >= 1024 * 1024) {
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }
    return String.format(Locale.US, "%d KB", bytes / 1024)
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
