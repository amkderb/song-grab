package com.ace.songgrab

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.MediaPlayer
import android.media.MediaScannerConnection
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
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
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.coroutineContext

data class AppSettings(
    val theme: String = "dark",
    val accent: Long = 0xFF4ADE80L,
    val font: String = "serif",
    val bold: Boolean = true,
    val highContrast: Boolean = true,
    val wifiOnly: Boolean = false
)

data class SongResult(
    val url: String,
    val title: String,
    val uploader: String,
    val duration: Long
)

enum class QueueStatus { QUEUED, DOWNLOADING, PAUSED, DONE, FAILED, CANCELLED }

data class QueueEntry(
    val key: String,
    val song: SongResult,
    val status: QueueStatus = QueueStatus.QUEUED,
    val progress: Float = 0f,
    val message: String? = null,
    val ref: String? = null,
    val name: String? = null,
    val path: String? = null,
    val suffix: String? = null,
    val bytes: Long = 0L
)

data class HistoryEntry(
    val title: String,
    val path: String,
    val ref: String,
    val date: Long,
    val size: Long
)

data class SavedFile(
    val name: String,
    val ref: String,
    val path: String,
    val size: Long
)

data class PartialDownload(
    val name: String,
    val ref: String,
    val path: String,
    val suffix: String,
    val bytes: Long
)

class PauseSignal : Exception("Paused")

class PauseException(val partial: PartialDownload) : Exception("Paused")

class DownloadControl {
    @Volatile
    var pauseRequested = false

    @Volatile
    var bytesDone = 0L
}

data class SearchOutcome(
    val items: List<SongResult>,
    val note: String?
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SonarAppRoot()
        }
    }
}

@Composable
fun SonarAppRoot() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("songgrab", Context.MODE_PRIVATE) }
    var settings by remember { mutableStateOf(loadSettings(prefs)) }
    var showSettings by remember { mutableStateOf(false) }
    val configuration = LocalConfiguration.current
    val systemDark = (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
    val dark = when (settings.theme) {
        "light" -> false
        "system" -> systemDark
        else -> true
    }
    var folderUri by remember { mutableStateOf(prefs.getString("folder_uri", null)) }
    val colors = buildColorScheme(settings, dark)
    val typography = buildTypography(settings)
    MaterialTheme(colorScheme = colors, typography = typography) {
        Box(modifier = Modifier.fillMaxSize()) {
            SonarScreen(
                onOpenSettings = { showSettings = true },
                folderUri = folderUri
            )
            if (showSettings) {
                BackHandler { showSettings = false }
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    SettingsScreen(
                        settings = settings,
                        onSettingsChange = { updated ->
                            settings = updated
                            saveSettings(prefs, updated)
                        },
                        onBack = { showSettings = false },
                        folderUri = folderUri,
                        onFolderUriChange = { updated ->
                            folderUri = updated
                            if (updated == null) {
                                prefs.edit().remove("folder_uri").apply()
                            } else {
                                prefs.edit().putString("folder_uri", updated).apply()
                            }
                        }
                    )
                }
            }
        }
    }
}

private fun buildColorScheme(settings: AppSettings, dark: Boolean): ColorScheme {
    val accent = Color(settings.accent)
    return if (dark) {
        darkColorScheme(
            primary = accent,
            onPrimary = Color.Black,
            secondary = accent,
            background = if (settings.highContrast) Color.Black else Color(0xFF080A10),
            onBackground = Color.White,
            surface = if (settings.highContrast) Color(0xFF121212) else Color(0xFF111827),
            onSurface = Color.White,
            onSurfaceVariant = if (settings.highContrast) Color(0xFFE5E7EB) else Color(0xFF9CA3AF),
            error = Color(0xFFFF6B6B)
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = Color.Black,
            secondary = accent,
            background = Color.White,
            onBackground = Color.Black,
            surface = if (settings.highContrast) Color.White else Color(0xFFF3F4F6),
            onSurface = Color.Black,
            onSurfaceVariant = if (settings.highContrast) Color(0xFF1F2937) else Color(0xFF4B5563),
            error = Color(0xFFB91C1C)
        )
    }
}

private fun buildTypography(settings: AppSettings): Typography {
    val family = if (settings.font == "sans") FontFamily.SansSerif else FontFamily.Serif
    val weight = if (settings.bold) FontWeight.Bold else FontWeight.Normal
    val base = Typography()
    fun tweak(style: TextStyle): TextStyle = style.copy(fontFamily = family, fontWeight = weight)
    return Typography(
        displayLarge = tweak(base.displayLarge),
        displayMedium = tweak(base.displayMedium),
        displaySmall = tweak(base.displaySmall),
        headlineLarge = tweak(base.headlineLarge),
        headlineMedium = tweak(base.headlineMedium),
        headlineSmall = tweak(base.headlineSmall),
        titleLarge = tweak(base.titleLarge),
        titleMedium = tweak(base.titleMedium),
        titleSmall = tweak(base.titleSmall),
        bodyLarge = tweak(base.bodyLarge),
        bodyMedium = tweak(base.bodyMedium),
        bodySmall = tweak(base.bodySmall),
        labelLarge = tweak(base.labelLarge),
        labelMedium = tweak(base.labelMedium),
        labelSmall = tweak(base.labelSmall)
    )
}

fun loadSettings(prefs: SharedPreferences): AppSettings {
    return AppSettings(
        theme = prefs.getString("theme", "dark") ?: "dark",
        accent = prefs.getLong("accent", 0xFF4ADE80L),
        font = prefs.getString("font", "serif") ?: "serif",
        bold = prefs.getBoolean("bold", true),
        highContrast = prefs.getBoolean("high_contrast", true),
        wifiOnly = prefs.getBoolean("wifi_only", false)
    )
}

fun saveSettings(prefs: SharedPreferences, settings: AppSettings) {
    prefs.edit()
        .putString("theme", settings.theme)
        .putLong("accent", settings.accent)
        .putString("font", settings.font)
        .putBoolean("bold", settings.bold)
        .putBoolean("high_contrast", settings.highContrast)
        .putBoolean("wifi_only", settings.wifiOnly)
        .apply()
}

fun isOnWifi(context: Context): Boolean {
    return try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    } catch (e: Exception) {
        false
    }
}

class SimplePlayer(private val context: Context) {
    private var player: MediaPlayer? = null

    fun play(ref: String, onDone: () -> Unit): Boolean {
        stop()
        return try {
            val mp = if (ref.startsWith("content://")) {
                MediaPlayer.create(context, Uri.parse(ref))
            } else {
                MediaPlayer().apply {
                    setDataSource(ref)
                    prepare()
                }
            } ?: return false
            mp.setOnCompletionListener {
                onDone()
                stop()
            }
            mp.start()
            player = mp
            true
        } catch (e: Exception) {
            stop()
            false
        }
    }

    fun stop() {
        try {
            player?.stop()
        } catch (_: Exception) {
        }
        try {
            player?.release()
        } catch (_: Exception) {
        }
        player = null
    }

    fun release() {
        stop()
    }
}

private fun loadHistory(prefs: SharedPreferences): List<HistoryEntry> {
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

private fun saveHistory(prefs: SharedPreferences, list: List<HistoryEntry>) {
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

private fun formatDate(millis: Long): String {
    return SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(millis))
}

private fun formatSize(bytes: Long): String {
    if (bytes <= 0) return "0 KB"
    if (bytes >= 1024 * 1024) {
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }
    return String.format(Locale.US, "%d KB", bytes / 1024)
}

fun folderLabelFor(context: Context, uriString: String?): String {
    if (uriString.isNullOrBlank()) return "Downloads/songgrab"
    return try {
        val doc = DocumentFile.fromTreeUri(context, Uri.parse(uriString))
        doc?.name?.takeIf { it.isNotBlank() } ?: "Chosen folder"
    } catch (e: Exception) {
        "Chosen folder"
    }
}

private fun chooseFreeName(tree: DocumentFile, name: String, suffix: String): String {
    if (tree.findFile(name) == null) return name
    val base = name.removeSuffix(".$suffix")
    var i = 2
    while (true) {
        val candidate = "$base ($i).$suffix"
        if (tree.findFile(candidate) == null) return candidate
        i++
    }
}

private fun deleteRef(context: Context, ref: String) {
    try {
        if (ref.startsWith("content://")) {
            context.contentResolver.delete(Uri.parse(ref), null, null)
        } else {
            File(ref).delete()
        }
    } catch (_: Exception) {
    }
}

private fun isSpotifyLike(text: String): Boolean {
    val t = text.trim().lowercase()
    return t.startsWith("spotify:") || t.contains("spotify.com/")
}

private fun spotifyUrl(text: String): String {
    val t = text.trim()
    if (t.startsWith("spotify:", ignoreCase = true)) {
        val parts = t.split(":")
        if (parts.size >= 3) {
            return "https://open.spotify.com/${parts[1]}/${parts[2]}"
        }
    }
    return if (t.startsWith("http://") || t.startsWith("https://")) t else "https://$t"
}

private fun spotifyTitle(trackUrl: String): String? {
    val endpoint = "https://open.spotify.com/oembed?url=" +
        URLEncoder.encode(trackUrl, "UTF-8")
    val conn = URL(endpoint).openConnection() as HttpURLConnection
    conn.connectTimeout = 15000
    conn.readTimeout = 15000
    conn.setRequestProperty("User-Agent", NetDownloader.USER_AGENT)
    try {
        if (conn.responseCode !in 200..299) return null
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        return JSONObject(body).optString("title").takeIf { it.isNotBlank() }
    } finally {
        conn.disconnect()
    }
}

private fun isUrlLike(text: String): Boolean {
    val t = text.trim().lowercase()
    return t.startsWith("http://") || t.startsWith("https://") ||
        t.startsWith("youtube.com/") || t.startsWith("www.youtube.com/") ||
        t.startsWith("m.youtube.com/") || t.startsWith("youtu.be/")
}

private fun toResult(item: StreamInfoItem): SongResult {
    return SongResult(
        url = item.url,
        title = item.name ?: "Untitled",
        uploader = item.uploaderName ?: "",
        duration = item.duration
    )
}

private fun searchYoutube(query: String): List<SongResult> {
    val service = ServiceList.YouTube
    val extractor = service.getSearchExtractor(query)
    val info = SearchInfo.getInfo(extractor)
    return info.relatedItems.orEmpty()
        .filterIsInstance<StreamInfoItem>()
        .take(20)
        .map { toResult(it) }
}

fun fetchResults(text: String): SearchOutcome {
    if (isSpotifyLike(text)) {
        val url = spotifyUrl(text)
        val title = spotifyTitle(url) ?: throw IOException("Could not read that Spotify link")
        val items = searchYoutube(title)
        return SearchOutcome(
            items,
            "Spotify link: searched YouTube for \"$title\" (Spotify audio can't be downloaded)"
        )
    }
    if (isUrlLike(text)) {
        val url = if (text.startsWith("http://") || text.startsWith("https://")) {
            text.trim()
        } else {
            "https://${text.trim()}"
        }
        val service = try {
            NewPipe.getServiceByUrl(url)
        } catch (e: Exception) {
            throw IOException("Unsupported link")
        }
        val linkType = try {
            service.getLinkTypeByUrl(url)
        } catch (e: Exception) {
            StreamingService.LinkType.NONE
        }
        when (linkType) {
            StreamingService.LinkType.PLAYLIST -> {
                val info = PlaylistInfo.getInfo(service, url)
                val items = info.relatedItems.orEmpty()
                    .filterIsInstance<StreamInfoItem>()
                    .take(20)
                    .map { toResult(it) }
                return SearchOutcome(items, if (items.isEmpty()) "No videos in that playlist" else null)
            }
            StreamingService.LinkType.CHANNEL -> {
                val channel = ChannelInfo.getInfo(service, url)
                val tabs = channel.tabs
                val tab = tabs.firstOrNull { t ->
                    t.contentFilters.any { it.contains("video", ignoreCase = true) }
                } ?: tabs.firstOrNull()
                if (tab != null) {
                    val tabInfo = ChannelTabInfo.getInfo(service, tab)
                    val items = tabInfo.relatedItems.orEmpty()
                        .filterIsInstance<StreamInfoItem>()
                        .take(20)
                        .map { toResult(it) }
                    return SearchOutcome(items, if (items.isEmpty()) "No videos on that channel" else null)
                }
                return SearchOutcome(emptyList(), "No videos on that channel")
            }
            else -> {
                val info = StreamInfo.getInfo(service, url)
                val item = SongResult(
                    url = info.url,
                    title = info.name ?: "Untitled",
                    uploader = info.uploaderName ?: "",
                    duration = info.duration
                )
                return SearchOutcome(listOf(item), null)
            }
        }
    }
    return SearchOutcome(searchYoutube(text), null)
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

internal fun pickAudio(streams: List<AudioStream>): AudioStream? {
    val usable = streams.filter { it.content.isNotBlank() }
    if (usable.isEmpty()) return null
    val m4a = usable.filter { it.format == MediaFormat.M4A }
    val pool = if (m4a.isNotEmpty()) m4a else usable
    val withBitrate = pool.filter { it.averageBitrate > 0 }
    if (withBitrate.isEmpty()) return pool.maxByOrNull { it.averageBitrate } ?: pool.first()
    return withBitrate.minByOrNull { kotlin.math.abs(it.averageBitrate - 128000) }
}

private fun safeFileName(raw: String, suffix: String): String {
    val ext = if (suffix.isBlank()) "m4a" else suffix.lowercase()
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
    if (name.isEmpty()) name = "audio"
    if (name.length > 100) name = name.take(100).trim()
    if (!name.endsWith(".$ext", ignoreCase = true)) {
        name = "$name.$ext"
    }
    return name
}

private fun uniqueFile(dir: File, name: String, suffix: String): File {
    var candidate = File(dir, name)
    if (!candidate.exists()) return candidate
    val base = name.removeSuffix(".$suffix")
    var i = 2
    while (true) {
        candidate = File(dir, "$base ($i).$suffix")
        if (!candidate.exists()) return candidate
        i++
    }
}

private suspend fun copyStream(
    input: InputStream,
    out: OutputStream,
    startBytes: Long,
    totalBytes: Long,
    control: DownloadControl,
    onProgress: suspend (Float) -> Unit
) {
    val buf = ByteArray(64 * 1024)
    var done = startBytes
    control.bytesDone = done
    var lastPct = -1
    while (true) {
        if (control.pauseRequested) throw PauseSignal()
        coroutineContext.ensureActive()
        val read = input.read(buf)
        if (read < 0) break
        out.write(buf, 0, read)
        done += read
        control.bytesDone = done
        if (totalBytes > 0) {
            val pct = ((done * 100) / totalBytes).toInt().coerceIn(0, 100)
            if (pct != lastPct) {
                lastPct = pct
                onProgress(pct / 100f)
            }
        }
    }
    out.flush()
}

suspend fun downloadSong(
    context: Context,
    item: SongResult,
    folderUri: String?,
    resumeFrom: PartialDownload?,
    control: DownloadControl,
    onProgress: suspend (Float) -> Unit
): SavedFile {
    val extractorService = NewPipe.getServiceByUrl(item.url)
    val info = StreamInfo.getInfo(extractorService, item.url)
    val stream = pickAudio(info.audioStreams)
        ?: throw IOException("No audio stream found for this video")
    val suffix = stream.format?.suffix ?: "m4a"
    val mime = stream.format?.mimeType ?: "audio/mp4"
    val url = stream.content
    val safeName = resumeFrom?.name ?: safeFileName(
        "${info.name ?: item.title} - ${info.uploaderName ?: item.uploader}",
        suffix
    )
    val startAt = resumeFrom?.bytes ?: 0L

    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        instanceFollowRedirects = true
        connectTimeout = 20000
        readTimeout = 20000
        setRequestProperty("User-Agent", NetDownloader.USER_AGENT)
        setRequestProperty("Accept", "*/*")
        if (startAt > 0) setRequestProperty("Range", "bytes=$startAt-")
    }
    try {
        val code = conn.responseCode
        if (code != 206 && code !in 200..299) throw IOException("HTTP $code")
        val resuming = startAt > 0 && code == 206
        if (resumeFrom != null && !resuming) {
            deleteRef(context, resumeFrom.ref)
        }
        val contentLength = conn.contentLengthLong
        val fullTotal = if (resuming) startAt + contentLength else contentLength
        val effectiveStart = if (resuming) startAt else 0L
        control.bytesDone = effectiveStart

        if (!folderUri.isNullOrBlank()) {
            val tree = DocumentFile.fromTreeUri(context, Uri.parse(folderUri))
                ?: throw IOException("The chosen folder is not available")
            if (!tree.canWrite()) throw IOException("No write access to the chosen folder")
            val doc: DocumentFile
            val finalName: String
            if (resumeFrom != null && resuming) {
                doc = DocumentFile.fromSingleUri(context, Uri.parse(resumeFrom.ref))
                    ?: throw IOException("Paused file is gone")
                finalName = doc.name ?: safeName
            } else {
                finalName = chooseFreeName(tree, safeName, suffix)
                doc = tree.createFile("audio/$suffix", finalName)
                    ?: throw IOException("Cannot create the file in the chosen folder")
            }
            val label = folderLabelFor(context, folderUri)
            try {
                val out = context.contentResolver.openOutputStream(
                    doc.uri,
                    if (resuming) "wa" else "wt"
                ) ?: throw IOException("Cannot open the file for writing")
                out.use { output ->
                    conn.inputStream.use { input ->
                        copyStream(input, output, effectiveStart, fullTotal, control, onProgress)
                    }
                }
            } catch (p: PauseSignal) {
                throw PauseException(
                    PartialDownload(
                        finalName,
                        doc.uri.toString(),
                        "$label/$finalName",
                        suffix,
                        control.bytesDone
                    )
                )
            } catch (e: Exception) {
                try {
                    doc.delete()
                } catch (_: Exception) {
                }
                throw e
            }
            return SavedFile(finalName, doc.uri.toString(), "$label/$finalName", control.bytesDone)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val uri: Uri = if (resumeFrom != null && resuming) {
                Uri.parse(resumeFrom.ref)
            } else {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(
                        MediaStore.Downloads.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/songgrab"
                    )
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("Cannot create the file in Downloads")
            }
            try {
                val out = resolver.openOutputStream(uri, if (resuming) "wa" else "wt")
                    ?: throw IOException("Cannot open the file for writing")
                out.use { output ->
                    conn.inputStream.use { input ->
                        copyStream(input, output, effectiveStart, fullTotal, control, onProgress)
                    }
                }
            } catch (p: PauseSignal) {
                throw PauseException(
                    PartialDownload(
                        safeName,
                        uri.toString(),
                        "Downloads/songgrab/$safeName",
                        suffix,
                        control.bytesDone
                    )
                )
            } catch (e: Exception) {
                try {
                    resolver.delete(uri, null, null)
                } catch (_: Exception) {
                }
                throw e
            }
            val done = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(uri, done, null, null)
            return SavedFile(
                safeName,
                uri.toString(),
                "Downloads/songgrab/$safeName",
                control.bytesDone
            )
        }

        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "songgrab"
        )
        if (!dir.exists() && !dir.mkdirs()) {
            throw IOException("Cannot create Downloads/songgrab")
        }
        val file = if (resumeFrom != null && resuming) {
            File(resumeFrom.ref)
        } else {
            uniqueFile(dir, safeName, suffix)
        }
        try {
            conn.inputStream.use { input ->
                FileOutputStream(file, resuming).use { output ->
                    copyStream(input, output, effectiveStart, fullTotal, control, onProgress)
                }
            }
        } catch (p: PauseSignal) {
            throw PauseException(
                PartialDownload(
                    file.name,
                    file.absolutePath,
                    "Downloads/songgrab/${file.name}",
                    suffix,
                    control.bytesDone
                )
            )
        } catch (e: Exception) {
            try {
                file.delete()
            } catch (_: Exception) {
            }
            throw e
        }
        MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf(mime), null)
        return SavedFile(
            file.name,
            file.absolutePath,
            "Downloads/songgrab/${file.name}",
            control.bytesDone
        )
    } finally {
        conn.disconnect()
    }
}
