package com.ace.songgrab

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class SongResult(
    val url: String,
    val title: String,
    val uploader: String,
    val duration: Long,
    val thumb: String?
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF4ADE80),
                    background = Color(0xFF080A10),
                    surface = Color(0xFF111827)
                )
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    SongGrabScreen()
                }
            }
        }
    }
}

@Composable
private fun SongGrabScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val prefs = remember { context.getSharedPreferences("songgrab", Context.MODE_PRIVATE) }

    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<SongResult>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<SongResult?>(null) }
    var folderUri by remember { mutableStateOf(prefs.getString("folder_uri", null)) }
    var folderLabel by remember { mutableStateOf(folderLabelFor(context, folderUri)) }
    val progress = remember { mutableStateMapOf<String, Float>() }
    val status = remember { mutableStateMapOf<String, String>() }

    val folderPicker = rememberLauncherForActivityResult(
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
            folderUri = uri.toString()
            prefs.edit().putString("folder_uri", uri.toString()).apply()
            folderLabel = folderLabelFor(context, uri.toString())
        }
    }

    val startDownload: (SongResult) -> Unit = { item ->
        if (!progress.containsKey(item.url)) {
            progress[item.url] = 0f
            status[item.url] = "Preparing…"
            val targetFolder = folderUri
            scope.launch {
                try {
                    val savedName = withContext(Dispatchers.IO) {
                        downloadSong(context, item, targetFolder) { pct ->
                            withContext(Dispatchers.Main) {
                                progress[item.url] = pct
                            }
                        }
                    }
                    progress.remove(item.url)
                    status[item.url] = "Saved: $savedName"
                    Toast.makeText(context, "Saved: $savedName", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    progress.remove(item.url)
                    val msg = e.message ?: e.javaClass.simpleName
                    status[item.url] = "Failed: $msg"
                    Toast.makeText(context, "Download failed: $msg", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val item = pending
        pending = null
        if (granted && item != null) {
            startDownload(item)
        } else if (!granted) {
            Toast.makeText(context, "Storage permission is needed to save", Toast.LENGTH_SHORT).show()
        }
    }

    fun requestDownload(item: SongResult) {
        val needsPermission = Build.VERSION.SDK_INT < 29 &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            pending = item
            permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            startDownload(item)
        }
    }

    fun runSearch(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        searching = true
        message = null
        scope.launch {
            try {
                val found = withContext(Dispatchers.IO) { fetchResults(text) }
                results = found
                if (found.isEmpty()) message = "No results found"
            } catch (e: Exception) {
                message = "Failed: ${e.message ?: e.javaClass.simpleName}"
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
        Text("SongGrab", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(10.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Search any audio or paste a link") },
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
            message?.let { msg ->
                Spacer(Modifier.width(8.dp))
                Text(
                    msg,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { folderPicker.launch(null) },
                enabled = !searching
            ) {
                Text("Change folder")
            }
            Text(
                "Save to: $folderLabel",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (!folderUri.isNullOrBlank()) {
                TextButton(
                    onClick = {
                        folderUri = null
                        prefs.edit().remove("folder_uri").apply()
                        folderLabel = "Downloads/songgrab"
                    }
                ) {
                    Text("Default")
                }
            }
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
            items(results, key = { it.url }) { item ->
                SongRow(
                    item = item,
                    progress = progress[item.url],
                    status = status[item.url],
                    onDownload = { requestDownload(item) }
                )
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
private fun SongRow(
    item: SongResult,
    progress: Float?,
    status: String?,
    onDownload: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!item.thumb.isNullOrBlank()) {
                    AsyncImage(
                        model = item.thumb,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .width(96.dp)
                            .height(54.dp)
                            .clip(RoundedCornerShape(8.dp))
                    )
                    Spacer(Modifier.width(10.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        item.title,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    val meta = buildString {
                        if (item.uploader.isNotBlank()) append(item.uploader)
                        val dur = formatDuration(item.duration)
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
                }
            }
            Spacer(Modifier.height(8.dp))
            if (progress != null) {
                val p = progress
                if (p > 0f) {
                    LinearProgressIndicator(
                        progress = { p },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(6.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val saved = status?.startsWith("Saved") == true
                Button(
                    onClick = onDownload,
                    enabled = progress == null && !saved,
                    modifier = Modifier.height(36.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp)
                ) {
                    Text(
                        when {
                            progress != null -> "Downloading…"
                            saved -> "Downloaded"
                            else -> "Download"
                        }
                    )
                }
                if (status != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        status,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

private fun folderLabelFor(context: Context, uriString: String?): String {
    if (uriString.isNullOrBlank()) return "Downloads/songgrab"
    return try {
        val doc = DocumentFile.fromTreeUri(context, Uri.parse(uriString))
        doc?.name?.takeIf { it.isNotBlank() } ?: "Chosen folder"
    } catch (e: Exception) {
        "Chosen folder"
    }
}

private fun chooseFreeName(tree: DocumentFile, name: String): String {
    if (tree.findFile(name) == null) return name
    val base = name.removeSuffix(".m4a")
    var i = 2
    while (true) {
        val candidate = "$base ($i).m4a"
        if (tree.findFile(candidate) == null) return candidate
        i++
    }
}

private suspend fun saveToTree(
    context: Context,
    folderUri: String,
    name: String,
    input: InputStream,
    total: Long,
    onProgress: suspend (Float) -> Unit
): String {
    val tree = DocumentFile.fromTreeUri(context, Uri.parse(folderUri))
        ?: throw IOException("The chosen folder is not available")
    if (!tree.canWrite()) throw IOException("No write access to the chosen folder")
    val freeName = chooseFreeName(tree, name)
    val doc = tree.createFile("audio/mp4", freeName)
        ?: throw IOException("Cannot create the file in the chosen folder")
    try {
        val out = context.contentResolver.openOutputStream(doc.uri, "w")
            ?: throw IOException("Cannot open the file for writing")
        out.use { copyStream(input, it, total, onProgress) }
    } catch (e: Exception) {
        try {
            doc.delete()
        } catch (_: Exception) {
        }
        throw e
    }
    return doc.name ?: freeName
}

private fun isUrlLike(text: String): Boolean {
    val t = text.trim().lowercase()
    return t.startsWith("http://") || t.startsWith("https://") ||
        t.startsWith("youtube.com/") || t.startsWith("www.youtube.com/") ||
        t.startsWith("m.youtube.com/") || t.startsWith("youtu.be/")
}

private fun fetchResults(text: String): List<SongResult> {
    val service = ServiceList.YouTube
    if (isUrlLike(text)) {
        val url = if (text.startsWith("http://") || text.startsWith("https://")) {
            text
        } else {
            "https://$text"
        }
        val info = StreamInfo.getInfo(service, url)
        return listOf(
            SongResult(
                url = info.url,
                title = info.name ?: "Untitled",
                uploader = info.uploaderName ?: "",
                duration = info.duration,
                thumb = bestThumb(info.thumbnails)
            )
        )
    }
    val extractor = service.getSearchExtractor(text)
    val info = SearchInfo.getInfo(extractor)
    return info.relatedItems.orEmpty()
        .filterIsInstance<StreamInfoItem>()
        .map { item ->
            SongResult(
                url = item.url,
                title = item.name ?: "Untitled",
                uploader = item.uploaderName ?: "",
                duration = item.duration,
                thumb = bestThumb(item.thumbnails)
            )
        }
}

private fun bestThumb(thumbs: List<Image>): String? {
    return thumbs
        .filter { it.width > 0 && it.height > 0 }
        .maxByOrNull { it.width.toLong() * it.height }
        ?.url
        ?: thumbs.firstOrNull()?.url
}

private fun formatDuration(seconds: Long): String {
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

private fun pickAudio(streams: List<AudioStream>): AudioStream? {
    val m4a = streams.filter { it.format == MediaFormat.M4A && it.content.isNotBlank() }
    if (m4a.isEmpty()) return null
    val near128 = m4a.filter { it.averageBitrate in 1..135000 }
    return near128.maxByOrNull { it.averageBitrate }
        ?: m4a.minByOrNull { it.averageBitrate }
}

private fun safeFileName(raw: String): String {
    val cleaned = raw.map { ch ->
        if (ch == '/' || ch == '\\' || ch == ':' || ch == '*' || ch == '?' ||
            ch == '"' || ch == '<' || ch == '>' || ch == '|' || ch.code < 32
        ) {
            '_'
        } else {
            ch
        }
    }.joinToString("")
    var name = cleaned.replace(Regex("\\s+"), " ").trim().trim('.')
    if (name.isEmpty()) name = "song"
    if (name.length > 100) name = name.take(100).trim()
    if (!name.endsWith(".m4a", ignoreCase = true)) {
        name = "$name.m4a"
    }
    return name
}

private fun uniqueFile(dir: File, name: String): File {
    var candidate = File(dir, name)
    if (!candidate.exists()) return candidate
    val base = name.removeSuffix(".m4a")
    var i = 2
    while (true) {
        candidate = File(dir, "$base ($i).m4a")
        if (!candidate.exists()) return candidate
        i++
    }
}

private suspend fun copyStream(
    input: InputStream,
    out: OutputStream,
    total: Long,
    onProgress: suspend (Float) -> Unit
) {
    val buf = ByteArray(64 * 1024)
    var done = 0L
    var lastPct = -1
    while (true) {
        val read = input.read(buf)
        if (read < 0) break
        out.write(buf, 0, read)
        done += read
        if (total > 0) {
            val pct = ((done * 100) / total).toInt().coerceIn(0, 100)
            if (pct != lastPct) {
                lastPct = pct
                onProgress(pct / 100f)
            }
        }
    }
    out.flush()
}

private suspend fun downloadSong(
    context: Context,
    item: SongResult,
    folderUri: String?,
    onProgress: suspend (Float) -> Unit
): String {
    val info = StreamInfo.getInfo(ServiceList.YouTube, item.url)
    val stream = pickAudio(info.audioStreams)
        ?: throw IOException("No m4a audio stream found for this video")
    val url = stream.content
    val safeName = safeFileName(
        "${info.name ?: item.title} - ${info.uploaderName ?: item.uploader}"
    )

    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        instanceFollowRedirects = true
        connectTimeout = 20000
        readTimeout = 30000
        setRequestProperty("User-Agent", NetDownloader.USER_AGENT)
        setRequestProperty("Accept", "*/*")
    }
    try {
        val code = conn.responseCode
        if (code !in 200..299) throw IOException("HTTP $code")
        val total = conn.contentLengthLong

        if (!folderUri.isNullOrBlank()) {
            val savedName = conn.inputStream.use { input ->
                saveToTree(context, folderUri, safeName, input, total, onProgress)
            }
            return savedName
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, "audio/mp4")
                put(
                    MediaStore.Downloads.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/songgrab"
                )
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Cannot create the file in Downloads")
            try {
                conn.inputStream.use { input ->
                    val out = resolver.openOutputStream(uri)
                        ?: throw IOException("Cannot open the file for writing")
                    out.use { copyStream(input, it, total, onProgress) }
                }
                val done = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(uri, done, null, null)
            } catch (e: Exception) {
                try {
                    resolver.delete(uri, null, null)
                } catch (_: Exception) {
                }
                throw e
            }
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "songgrab"
            )
            if (!dir.exists() && !dir.mkdirs()) {
                throw IOException("Cannot create Downloads/songgrab")
            }
            val file = uniqueFile(dir, safeName)
            conn.inputStream.use { input ->
                FileOutputStream(file).use { out ->
                    copyStream(input, out, total, onProgress)
                }
            }
            MediaScannerConnection.scanFile(
                context,
                arrayOf(file.absolutePath),
                arrayOf("audio/mp4"),
                null
            )
        }
        return safeName
    } finally {
        conn.disconnect()
    }
}
