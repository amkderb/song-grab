package com.ace.songgrab

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicInteger

/** A batch list: one search per line ("Artist - Title"); blank lines dropped, duplicates removed. */
fun parseBatchLines(text: String): List<String> {
    val raw = text.replace("\r", "\n")
    val parts = if (raw.contains("\n")) raw.split('\n') else raw.split('|')
    val seen = LinkedHashSet<String>()
    for (p in parts) {
        var line = p.trim()
        if (line.startsWith("- ") || line.startsWith("• ")) line = line.substring(2).trim()
        if (line.isEmpty()) continue
        if (seen.none { it.equals(line, ignoreCase = true) }) seen.add(line)
    }
    return seen.toList()
}

/** The shareable link that opens Sonar's BATCH DOWNLOAD screen with this list. */
fun batchLinkFor(text: String): String {
    val encoded = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
    return "https://amkderb.github.io/song-grab/import?list=$encoded"
}

/** Reads the list from songgrab://batch?list=... or https://.../song-grab/import?list=... */
fun batchListFromUri(uri: Uri?): String? {
    if (uri == null) return null
    val scheme = uri.scheme?.lowercase() ?: return null
    val host = uri.host?.lowercase() ?: ""
    val path = uri.path?.lowercase() ?: ""
    val isBatch = (scheme == "songgrab" && host == "batch") || path.contains("/import")
    if (!isBatch) return null
    val raw = uri.getQueryParameter("list") ?: uri.getQueryParameter("q") ?: return null
    val list = parseBatchLines(raw)
    return if (list.isEmpty()) null else list.joinToString("\n")
}

/** Finds a batch link inside shared text (share sheet from another app). */
fun batchListFromSharedText(raw: String): String? {
    val match = Regex("(?:https?://[^\\s<>\"']+|songgrab://[^\\s<>\"']+)").find(raw)?.value ?: return null
    val url = match.trimEnd('.', ',', ')', ']', ';', '!')
    val lower = url.lowercase()
    if (!lower.contains("/song-grab/import") && !lower.startsWith("songgrab://batch")) return null
    return batchListFromUri(Uri.parse(url))
}

/** True for a shared multi-line list (one song per line). */
fun looksLikeBatchList(text: String): Boolean {
    val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
    return lines.size >= 2
}

/** Pending batch import list shared between MainActivity and the app root. */
var sonarBatchImport by mutableStateOf<String?>(null)

enum class BatchStatus { WAITING, SEARCHING, DOWNLOADING, DONE, SKIPPED, FAILED }

data class BatchLine(
    val line: String,
    val status: BatchStatus = BatchStatus.WAITING,
    val note: String? = null,
    val progress: Float = 0f,
    val songTitle: String? = null,
    val lyricsState: String? = null
)

internal fun markBatchDone(prefs: android.content.SharedPreferences, line: String) {
    val set = prefs.getStringSet("batch_done_lines", emptySet())?.toMutableSet() ?: mutableSetOf()
    set.add(line.lowercase())
    prefs.edit().putStringSet("batch_done_lines", set).apply()
}

private fun pickFullResult(items: List<SongResult>): SongResult? {
    val playable = items.filter { it.kind != "playlist" && it.url.isNotBlank() }
    return playable.firstOrNull { it.duration <= 0L || it.duration >= 60L }
        ?: playable.firstOrNull { it.duration >= 45L }
}

/** Best match for one batch line: YouTube first, fast fallback to the other enabled sources. Short previews are skipped. */
internal suspend fun findBestBatchSong(context: Context, line: String, enabled: Set<String>): SongResult? {
    val yt = try {
        withContext(Dispatchers.IO) { searchAll(line, setOf("youtube")) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        SearchOutcome(emptyList(), null)
    }
    pickFullResult(yt.items)?.let { return it }
    val others = enabled.filter { it != "youtube" }.toSet()
    if (others.isEmpty()) return null
    val rest = try {
        withContext(Dispatchers.IO) { searchAll(line, others) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        SearchOutcome(emptyList(), null)
    }
    return pickFullResult(rest.items)
}

internal suspend fun lyricsForDownloaded(context: Context, folderUri: String?, song: SongResult, savedName: String?): String {
    var pair = bestLyricsArtistTitle(song)
    if (pair.first.equals("Unknown", true)) {
        val fromLine = cleanSongLineForLyrics(song.title)
        if (fromLine.first.isNotBlank()) pair = fromLine
    }
    val hit = try {
        withContext(Dispatchers.IO) { lookupLyrics(pair.first, pair.second) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    } ?: return "no lyrics found"
    val base = (savedName ?: song.title).substringBeforeLast('.')
    val ext = if (hit.synced) "lrc" else "txt"
    val ok = withContext(Dispatchers.IO) { saveLyricsFile(context, folderUri, base, hit.text, ext) }
    return if (ok) "lyrics saved (.$ext)" else "lyrics found, save failed"
}

internal fun saveLyricsFile(context: Context, folderUri: String?, baseName: String, lyrics: String, ext: String): Boolean {
    val safeBase = sanitizeBaseName(baseName)
    val fileName = "$safeBase.$ext"
    return try {
        if (!folderUri.isNullOrBlank()) {
            val tree = DocumentFile.fromTreeUri(context, Uri.parse(folderUri)) ?: return false
            val name = chooseFreeName(tree, fileName, ext)
            val doc = tree.createFile("text/plain", name) ?: return false
            val out = context.contentResolver.openOutputStream(doc.uri, "wt") ?: return false
            out.use { it.write(lyrics.toByteArray(Charsets.UTF_8)) }
            true
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/songgrab")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
            val out = resolver.openOutputStream(uri, "wt") ?: return false
            out.use { it.write(lyrics.toByteArray(Charsets.UTF_8)) }
            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
            true
        } else {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "songgrab")
            if (!dir.exists()) dir.mkdirs()
            File(dir, fileName).writeText(lyrics)
            true
        }
    } catch (_: Exception) {
        false
    }
}

@Composable
fun BatchDownloadScreen(
    initialList: String,
    folderUri: String?,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("songgrab", Context.MODE_PRIVATE) }
    val lines = BatchJobs.lines
    val running = BatchJobs.running
    var listText by remember {
        mutableStateOf(
            if (BatchJobs.listText.isNotBlank()) BatchJobs.listText else initialList.trim()
        )
    }
    var startedOnce by remember { mutableStateOf(false) }

    fun start() {
        val text = if (running) BatchJobs.listText else listText
        if (parseBatchLines(text).isEmpty()) {
            BatchJobs.statusMsg = "One song per line: Artist - Title"
            return
        }
        BatchJobs.start(context, text, folderUri)
    }

    fun stop() {
        BatchJobs.stop(context)
    }

    fun copyLink() {
        val text = parseBatchLines(listText).joinToString("\n")
        if (text.isBlank()) return
        val link = batchLinkFor(text)
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Sonar batch link", link))
            Toast.makeText(context, "Batch link copied", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
        }
    }

    LaunchedEffect(Unit) {
        if (!startedOnce) {
            startedOnce = true
            if (BatchJobs.running) {
                listText = BatchJobs.listText
            } else if (parseBatchLines(listText).isNotEmpty()) {
                start()
            }
        }
    }

    BackHandler { onClose() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "BATCH DOWNLOAD",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onClose) { Text("Close") }
        }
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = listText,
            onValueChange = { if (!running) listText = it },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 84.dp, max = 170.dp),
            placeholder = { Text("One per line: Artist - Title") },
            enabled = !running,
            maxLines = 8
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!running) {
                Button(
                    onClick = { start() },
                    enabled = parseBatchLines(listText).isNotEmpty()
                ) { Text("START ALL") }
            } else {
                Button(
                    onClick = { stop() },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("STOP") }
            }
            Spacer(Modifier.width(8.dp))
            if (!running) {
                OutlinedButton(onClick = { copyLink() }) { Text("COPY LINK") }
            }
            Spacer(Modifier.width(8.dp))
            if (!running && lines.any { it.status == BatchStatus.DONE }) {
                TextButton(onClick = {
                    prefs.edit().remove("batch_done_lines").apply()
                    for (i in lines.indices) {
                        if (lines[i].status == BatchStatus.DONE) lines[i] = BatchLine(lines[i].line)
                    }
                    BatchJobs.persist(force = true)
                }) { Text("CLEAR DONE") }
            }
        }
        val doneN = lines.count { it.status == BatchStatus.DONE }
        val failN = lines.count { it.status == BatchStatus.FAILED || it.status == BatchStatus.SKIPPED }
        val activeN = lines.count {
            it.status == BatchStatus.WAITING || it.status == BatchStatus.SEARCHING || it.status == BatchStatus.DOWNLOADING
        }
        val summary = buildString {
            append("$doneN done · $failN failed · $activeN left")
            if (running) append(" · 4 at a time · keeps going in the background")
        }
        Text(
            summary,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        BatchJobs.statusMsg?.let { msg ->
            Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(6.dp))
        if (running) {
            val overall = BatchJobs.overallProgress()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Batch ${(overall * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(8.dp))
                GlowProgressBar(progress = if (overall > 0f) overall else null, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(6.dp))
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            itemsIndexed(lines) { _, line ->
                BatchRow(line)
            }
        }
    }
}

@Composable
private fun BatchRow(line: BatchLine) {
    val smoothProgress by animateFloatAsState(
        targetValue = line.progress.coerceIn(0f, 1f),
        animationSpec = androidx.compose.animation.core.tween(durationMillis = 320),
        label = "batchProgress"
    )
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = androidx.compose.animation.core.spring(
                dampingRatio = androidx.compose.animation.core.Spring.DampingRatioLowBouncy,
                stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
            )),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BatchStatusMark(line.status)
                Spacer(Modifier.width(8.dp))
                Text(
                    line.line,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(8.dp))
                val badge = when (line.status) {
                    BatchStatus.WAITING -> "WAITING"
                    BatchStatus.SEARCHING -> "SEARCHING…"
                    BatchStatus.DOWNLOADING -> "DOWNLOADING ${(line.progress * 100f).toInt()}%"
                    BatchStatus.DONE -> "DONE"
                    BatchStatus.SKIPPED -> "STOPPED"
                    BatchStatus.FAILED -> "FAILED"
                }
                val badgeColor = when (line.status) {
                    BatchStatus.DONE -> MaterialTheme.colorScheme.primary
                    BatchStatus.FAILED -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Text(
                    badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeColor
                )
            }
            if (!line.note.isNullOrBlank()) {
                Text(
                    line.note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!line.lyricsState.isNullOrBlank()) {
                Text(
                    line.lyricsState,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (line.status == BatchStatus.DOWNLOADING) {
                Spacer(Modifier.height(4.dp))
                GlowProgressBar(
                    progress = if (line.progress > 0f) smoothProgress else null,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun BatchStatusMark(status: BatchStatus) {
    val accent = MaterialTheme.colorScheme.primary
    val error = MaterialTheme.colorScheme.error
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val scale by animateFloatAsState(
        targetValue = when (status) {
            BatchStatus.DONE -> 1f
            BatchStatus.FAILED -> 0.92f
            else -> 0.86f
        },
        animationSpec = androidx.compose.animation.core.spring(
            dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
            stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
        ),
        label = "batchMarkScale"
    )
    androidx.compose.foundation.Canvas(
        modifier = Modifier
            .size(18.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
    ) {
        val color = when (status) {
            BatchStatus.DONE -> accent
            BatchStatus.FAILED -> error
            BatchStatus.DOWNLOADING, BatchStatus.SEARCHING -> accent
            else -> muted
        }
        val c = size.minDimension / 2f
        drawCircle(color = color.copy(alpha = if (status == BatchStatus.DONE) 0.24f else 0.14f), radius = c)
        when (status) {
            BatchStatus.DONE -> {
                val w = 2.2.dp.toPx()
                drawLine(
                    color = color,
                    start = androidx.compose.ui.geometry.Offset(size.width * 0.26f, size.height * 0.53f),
                    end = androidx.compose.ui.geometry.Offset(size.width * 0.44f, size.height * 0.71f),
                    strokeWidth = w,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
                drawLine(
                    color = color,
                    start = androidx.compose.ui.geometry.Offset(size.width * 0.44f, size.height * 0.71f),
                    end = androidx.compose.ui.geometry.Offset(size.width * 0.76f, size.height * 0.31f),
                    strokeWidth = w,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
            }
            BatchStatus.FAILED, BatchStatus.SKIPPED -> {
                val w = 2.2.dp.toPx()
                drawLine(
                    color = color,
                    start = androidx.compose.ui.geometry.Offset(size.width * 0.30f, size.height * 0.30f),
                    end = androidx.compose.ui.geometry.Offset(size.width * 0.70f, size.height * 0.70f),
                    strokeWidth = w,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
                drawLine(
                    color = color,
                    start = androidx.compose.ui.geometry.Offset(size.width * 0.70f, size.height * 0.30f),
                    end = androidx.compose.ui.geometry.Offset(size.width * 0.30f, size.height * 0.70f),
                    strokeWidth = w,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
            }
            BatchStatus.DOWNLOADING, BatchStatus.SEARCHING -> {
                drawArc(
                    color = color,
                    startAngle = 0f,
                    sweepAngle = 250f,
                    useCenter = false,
                    topLeft = androidx.compose.ui.geometry.Offset(c * 0.55f, c * 0.55f),
                    size = androidx.compose.ui.geometry.Size(c * 0.9f, c * 0.9f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx())
                )
            }
            else -> drawCircle(color = color, radius = c * 0.3f)
        }
    }
}
