package com.ace.songgrab

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL
import java.net.URLDecoder

data class ScannedMedia(
    val url: String,
    val title: String,
    val kind: String,
    val ext: String,
    val mime: String
)

private val MEDIA_EXT_LIST = listOf("mp4", "webm", "m4a", "mp3", "m3u8", "mov", "ogg", "oga")

fun normalizeAddress(raw: String): String {
    val t = raw.trim()
    return if (t.startsWith("http://", ignoreCase = true) ||
        t.startsWith("https://", ignoreCase = true)
    ) {
        t
    } else {
        "https://$t"
    }
}

private fun hostOf(url: String): String {
    return try {
        URL(url).host ?: ""
    } catch (_: Exception) {
        ""
    }
}

private fun kindForExt(ext: String): String {
    return when (ext.lowercase()) {
        "m4a", "mp3", "ogg", "oga" -> "Audio"
        "m3u8" -> "HLS"
        else -> "Video"
    }
}

private fun mimeFor(ext: String): String {
    return mimeForExt(ext)
}

/**
 * Fetches one web page with a plain HttpURLConnection (no WebView) and pulls
 * out every media URL it can find: <video>/<audio>/<source> src, og:video,
 * og:audio, twitter:player:stream, and any direct link ending in
 * .mp4/.webm/.m4a/.mp3/.m3u8/.mov/.ogg. HLS playlists are expanded into their
 * variant streams when it is a master playlist.
 */
fun scanPage(rawUrl: String): List<ScannedMedia> {
    val pageUrl = normalizeAddress(rawUrl)
    val path = pageUrl.substringBefore('#').substringBefore('?').lowercase()
    if (path.endsWith(".m3u8")) {
        val text = httpGetText(pageUrl)
        return parseHlsPlaylist(pageUrl, text)
    }
    val html = httpGetText(pageUrl)
    return extractMediaFromHtml(pageUrl, html)
}

fun extractMediaFromHtml(pageUrl: String, html: String): List<ScannedMedia> {
    val candidates = LinkedHashMap<String, String>()
    val metaKeys = setOf(
        "og:video", "og:video:url", "og:video:secure_url",
        "og:audio", "og:audio:url", "og:audio:secure_url",
        "twitter:player:stream"
    )

    fun addCandidate(raw: String?) {
        if (raw.isNullOrBlank()) return
        var cleaned = raw.trim()
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("\\/", "/")
        if (cleaned.startsWith("data:", true) || cleaned.startsWith("javascript:", true)) return
        if (cleaned.startsWith("//")) cleaned = "https:$cleaned"
        val absolute = if (cleaned.startsWith("http://", true) || cleaned.startsWith("https://", true)) {
            cleaned
        } else {
            resolveUrl(pageUrl, cleaned)
        }
        val ext = extFromUrl(absolute) ?: return
        if (ext !in MEDIA_EXT_LIST) return
        if (!candidates.containsKey(absolute)) candidates[absolute] = ext
    }

    // 1. <video>, <audio>, <source> tags and their src attributes
    val tagRegex = Regex("<(?:video|audio|source)\\b[^>]*>", RegexOption.IGNORE_CASE)
    val srcRegex = Regex("\\bsrc\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", RegexOption.IGNORE_CASE)
    for (tag in tagRegex.findAll(html)) {
        val m = srcRegex.find(tag.value) ?: continue
        val value = m.groupValues[1].ifEmpty { m.groupValues[2].ifEmpty { m.groupValues[3] } }
        addCandidate(value)
    }

    // 2. og:video / og:audio / twitter:player:stream meta tags
    val metaRegex = Regex("<meta\\b[^>]*>", RegexOption.IGNORE_CASE)
    val attrRegex = Regex("\\b(property|name|content)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", RegexOption.IGNORE_CASE)
    for (meta in metaRegex.findAll(html)) {
        var key: String? = null
        var content: String? = null
        for (a in attrRegex.findAll(meta.value)) {
            val name = a.groupValues[1].lowercase()
            val value = a.groupValues[2].ifEmpty { a.groupValues[3].ifEmpty { a.groupValues[4] } }
            if (name == "property" || name == "name") key = value.lowercase()
            if (name == "content") content = value
        }
        if (key != null && content != null && key in metaKeys) addCandidate(content)
    }

    // 3. any absolute URL in the page ending in a media extension
    val urlRegex = Regex(
        "(?:https?:)?//[^\\s\"'<>\\\\]+?\\.(?:" + MEDIA_EXT_LIST.joinToString("|") +
            ")(?:\\?[^\\s\"'<>\\\\]*)?",
        RegexOption.IGNORE_CASE
    )
    for (m in urlRegex.findAll(html)) addCandidate(m.value)

    // 4. quoted relative links to a media file (href/src/JSON values)
    val relRegex = Regex(
        "[\"'(]([^\"'()\\s<>]+?\\.(?:" + MEDIA_EXT_LIST.joinToString("|") +
            ")(?:\\?[^\"'()\\s<>]*)?)[\"')]",
        RegexOption.IGNORE_CASE
    )
    for (m in relRegex.findAll(html)) addCandidate(m.groupValues[1])

    val out = ArrayList<ScannedMedia>()
    for ((url, ext) in candidates) {
        if (ext == "m3u8") {
            try {
                val text = httpGetText(url)
                out.addAll(parseHlsPlaylist(url, text))
                continue
            } catch (_: Exception) {
            }
        }
        val name = fileNameOf(url) ?: url.substringAfterLast('/')
        out.add(
            ScannedMedia(
                url = url,
                title = name,
                kind = kindForExt(ext),
                ext = ext,
                mime = mimeFor(ext)
            )
        )
    }
    return out
}

private fun fileNameOf(url: String): String? {
    return try {
        val path = url.substringBefore('#').substringBefore('?')
        val last = path.substringAfterLast('/')
        if (last.isBlank()) null else URLDecoder.decode(last, "UTF-8")
    } catch (_: Exception) {
        null
    }
}

fun parseHlsPlaylist(url: String, text: String): List<ScannedMedia> {
    val out = ArrayList<ScannedMedia>()
    val lines = text.lines()
    val isMaster = text.contains("#EXT-X-STREAM-INF") && !text.contains("#EXTINF")
    if (isMaster) {
        var i = 0
        while (i < lines.size) {
            val line = lines[i].trim()
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                val attrs = line.substringAfter(":")
                val res = Regex("RESOLUTION=(\\d+)x(\\d+)").find(attrs)
                val bw = Regex("BANDWIDTH=(\\d+)").find(attrs)?.groupValues?.get(1)?.toLongOrNull()
                val label = when {
                    res != null -> "${res.groupValues[2]}p"
                    bw != null -> "${bw / 1000} kbps"
                    else -> "variant ${out.size + 1}"
                }
                var j = i + 1
                while (j < lines.size && (lines[j].trim().isEmpty() || lines[j].trim().startsWith("#"))) j++
                if (j < lines.size) {
                    val variantUrl = resolveUrl(url, lines[j].trim())
                    out.add(
                        ScannedMedia(
                            url = variantUrl,
                            title = "HLS $label",
                            kind = "HLS $label",
                            ext = "m3u8",
                            mime = "application/vnd.apple.mpegurl"
                        )
                    )
                    i = j
                }
            }
            i++
        }
    }
    if (out.isEmpty()) {
        val segments = lines.count { it.isNotBlank() && !it.trim().startsWith("#") }
        val name = url.substringBefore('?').substringAfterLast('/').ifBlank { "stream.m3u8" }
        out.add(
            ScannedMedia(
                url = url,
                title = "$name ($segments segments)",
                kind = "HLS",
                ext = "m3u8",
                mime = "application/vnd.apple.mpegurl"
            )
        )
    }
    return out
}

@Composable
fun BrowserTab(modifier: Modifier = Modifier, onQueue: (SongResult, DownloadMode) -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val previewPlayer = remember { PreviewPlayer(context) }
    DisposableEffect(Unit) {
        onDispose { previewPlayer.release() }
    }
    var address by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var items by remember { mutableStateOf<List<ScannedMedia>>(emptyList()) }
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

    fun stopPreview() {
        previewPlayer.stop()
        previewKey = null
        previewLoading = false
        previewPlaying = false
        previewError = null
        previewProgress = 0f
    }

    fun togglePreview(media: ScannedMedia) {
        val url = media.url
        if (previewKey == url && previewError == null) {
            stopPreview()
            return
        }
        stopPreview()
        previewKey = url
        previewLoading = true
        val started = previewPlayer.play(
            url,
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
    }

    fun runScan(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        scanning = true
        error = null
        note = null
        items = emptyList()
        stopPreview()
        scope.launch {
            try {
                val found = withContext(Dispatchers.IO) { scanPage(text) }
                items = found
                if (found.isEmpty()) note = "No media links found on that page"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = describeErrorText(e)
            } finally {
                scanning = false
            }
        }
    }

    fun queueMedia(media: ScannedMedia) {
        val ext = media.ext.lowercase()
        val mode = if (ext == "m4a" || ext == "mp3" || ext == "ogg" || ext == "oga") {
            DownloadMode.AUDIO
        } else {
            DownloadMode.VIDEO
        }
        val item = SongResult(
            url = media.url,
            title = media.title.ifBlank { "file" },
            uploader = hostOf(media.url),
            duration = 0,
            direct = true,
            ext = ext,
            mime = media.mime
        )
        onQueue(item, mode)
        Toast.makeText(context, "Queued: ${media.title}", Toast.LENGTH_SHORT).show()
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Web page or media link") },
                singleLine = true
            )
            Spacer(Modifier.width(8.dp))
            PressScale {
                Button(
                    onClick = { runScan(address) },
                    enabled = !scanning && address.isNotBlank()
                ) {
                    Text(if (scanning) "…" else "Scan")
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = {
                    val pasted = clipboard.getText()?.text?.trim().orEmpty()
                    if (pasted.isNotEmpty()) {
                        address = pasted
                        runScan(pasted)
                    } else {
                        note = "Clipboard is empty"
                    }
                },
                enabled = !scanning
            ) {
                Text("Paste and scan")
            }
            note?.let { n ->
                Text(
                    n,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        error?.let { err ->
            Text(
                "Could not read the page: $err",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (scanning) {
            GlowProgressBar(progress = null, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 8.dp)
        ) {
            if (scanning) {
                item(key = "b-skeleton") {
                    SearchSkeleton()
                }
            }
            itemsIndexed(items, key = { _, media -> "b:" + media.url }) { index, media ->
                val active = previewKey == media.url
                StaggeredAppear(index = index) {
                    BrowserRow(
                        media = media,
                        preview = PreviewRowState(
                            active = active,
                            loading = active && previewLoading,
                            playing = active && previewPlaying,
                            error = if (active) previewError else null,
                            progress = if (active) previewProgress else 0f
                        ),
                        onPreview = { togglePreview(media) },
                        onDownload = { queueMedia(media) }
                    )
                }
            }
        }
    }
}

@Composable
private fun BrowserRow(
    media: ScannedMedia,
    preview: PreviewRowState,
    onPreview: () -> Unit,
    onDownload: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(
                media.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "${media.kind} · .${media.ext} · ${hostOf(media.url)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                media.url,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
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
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = onPreview,
                    modifier = Modifier.height(36.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Text(if (preview.loading || preview.playing) "Stop" else "Play")
                }
                Spacer(Modifier.width(4.dp))
                PressScale {
                    Button(
                        onClick = onDownload,
                        modifier = Modifier.height(36.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) {
                        Text("Download")
                    }
                }
            }
        }
    }
}
