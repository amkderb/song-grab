package com.ace.songgrab

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.media.MediaPlayer
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.File
import java.io.IOException
import java.util.Locale

data class AppSettings(
    val theme: String = "dark",
    val accent: Long = 0xFF4ADE80L,
    val font: String = "serif",
    val bold: Boolean = true,
    val highContrast: Boolean = true,
    val wifiOnly: Boolean = false,
    val compactList: Boolean = false,
    val autoPlayNext: Boolean = false,
    val subfolderMode: String = "off",
    val peertubeServer: String = "https://framatube.org",
    val jamendoClientId: String = "",
    val filenameTemplate: String = "{title} - {artist}"
)

data class SongResult(
    val url: String,
    val title: String,
    val uploader: String,
    val duration: Long,
    val direct: Boolean = false,
    val ext: String? = null,
    val mime: String? = null,
    val kind: String = "audio",
    val source: String = ""
)

enum class DownloadMode { AUDIO, VIDEO }

enum class QueueStatus { QUEUED, DOWNLOADING, PAUSED, DONE, FAILED, CANCELLED }

data class QueueEntry(
    val key: String,
    val song: SongResult,
    val mode: DownloadMode = DownloadMode.AUDIO,
    val status: QueueStatus = QueueStatus.QUEUED,
    val progress: Float = 0f,
    val message: String? = null,
    val ref: String? = null,
    val name: String? = null,
    val path: String? = null,
    val suffix: String? = null,
    val bytes: Long = 0L,
    val customName: String? = null,
    val clipStartSec: Int = 0,
    val clipEndSec: Int = 0,
    val addedAt: Long = System.currentTimeMillis()
)

data class HistoryEntry(
    val title: String,
    val path: String,
    val ref: String,
    val date: Long,
    val size: Long,
    val url: String = "",
    val source: String = "",
    val uploader: String = ""
)

data class SavedFile(
    val name: String,
    val ref: String,
    val path: String,
    val size: Long,
    val note: String? = null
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
    val note: String?,
    val isCollection: Boolean = false,
    val reports: List<SourceReport> = emptyList()
)

class MainActivity : ComponentActivity() {
    private var crashText by mutableStateOf<String?>(null)
    private var widgetQuery by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        crashText = readCrash(this)
        val incomingBatch = launchBatchFrom(intent)
        sonarBatchImport = incomingBatch
        widgetQuery = if (incomingBatch == null) launchQueryFrom(intent) else null
        setContent {
            val crash = crashText
            if (crash != null) {
                MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF4ADE80L))) {
                    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        CrashScreen(text = crash) {
                            clearCrash(this)
                            crashText = null
                        }
                    }
                }
            } else {
                SonarAppRoot(
                    widgetQuery = widgetQuery,
                    batchImport = sonarBatchImport,
                    onWidgetQueryUsed = { widgetQuery = null },
                    onBatchImportUsed = { sonarBatchImport = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val incomingBatch = launchBatchFrom(intent)
        if (incomingBatch != null) {
            sonarBatchImport = incomingBatch
            widgetQuery = null
        } else {
            val q = launchQueryFrom(intent)
            if (q != null) widgetQuery = q
        }
    }

    /** A widget query, a link shared into Sonar from another app's share sheet. */
    private fun launchQueryFrom(intent: Intent?): String? {
        if (intent == null) return null
        if (intent.action == ACTION_WIDGET_SEARCH || intent.hasExtra(EXTRA_WIDGET_QUERY)) {
            return intent.getStringExtra(EXTRA_WIDGET_QUERY) ?: ""
        }
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return null
            return extractSharedQuery(text)
        }
        return null
    }

    /** A batch list from a songgrab://batch or .../import?list= link, or a multi-line shared list. */
    private fun launchBatchFrom(intent: Intent?): String? {
        if (intent == null) return null
        if (intent.action == Intent.ACTION_VIEW) {
            batchListFromUri(intent.data)?.let { return it }
        }
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return null
            batchListFromSharedText(text)?.let { return it }
            if (looksLikeBatchList(text)) return text
        }
        return null
    }

    companion object {
        const val EXTRA_WIDGET_QUERY = "widget_query"
        const val ACTION_WIDGET_SEARCH = "com.ace.songgrab.action.WIDGET_SEARCH"
    }
}

/** Turns text shared from another app into a link (when it holds one) or a search. */
fun extractSharedQuery(raw: String): String {
    val text = raw.trim()
    if (text.isEmpty()) return text
    val url = Regex("https?://[^\\s<>\"']+").find(text)?.value
    if (url != null) return url.trimEnd('.', ',', ')', ']', ';', '!')
    val token = text.split(Regex("\\s+")).firstOrNull { it.contains('.') || it.startsWith("www.") }
    if (token != null) return token.trim().trimEnd('.', ',', ')', ']', ';', '!')
    return text.replace(Regex("\\s+"), " ").take(120)
}

@Composable
fun SonarAppRoot(
    widgetQuery: String? = null,
    batchImport: String? = null,
    onWidgetQueryUsed: () -> Unit = {},
    onBatchImportUsed: () -> Unit = {}
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("songgrab", Context.MODE_PRIVATE) }
    var settings by remember { mutableStateOf(loadSettings(prefs)) }
    var showSettings by remember { mutableStateOf(false) }
    var showPlayer by remember { mutableStateOf(false) }
    var showSplash by remember { mutableStateOf(true) }
    var batchList by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(1300)
        showSplash = false
    }
    androidx.compose.runtime.LaunchedEffect(batchImport) {
        val b = batchImport
        if (b != null) {
            batchList = b
            onBatchImportUsed()
        }
    }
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
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground
        ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (!showSplash) {
                SonarScreen(
                    onOpenSettings = { showSettings = true },
                    onOpenPlayer = { showPlayer = true },
                    folderUri = folderUri,
                    settings = settings,
                    onOpenBatch = { text -> batchList = text },
                    initialQuery = widgetQuery,
                    onInitialQueryUsed = onWidgetQueryUsed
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
                            onOpenPlayer = { showPlayer = true },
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
            if (showPlayer) {
                BackHandler { showPlayer = false }
                AnimatedVisibility(
                    visible = true,
                    enter = slideInVertically(
                        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
                        initialOffsetY = { it }
                    ) + fadeIn(animationSpec = tween(durationMillis = 200)),
                    label = "nowPlayingSheet"
                ) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        NowPlayingSheet(onClose = { showPlayer = false })
                    }
                }
            }
            val activeBatch = batchList
            if (activeBatch != null) {
                BackHandler { batchList = null }
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    BatchDownloadScreen(
                        initialList = activeBatch,
                        folderUri = folderUri,
                        onClose = { batchList = null }
                    )
                }
            }
            AnimatedVisibility(
                visible = showSplash,
                enter = fadeIn(animationSpec = tween(durationMillis = 120)),
                exit = fadeOut(animationSpec = tween(durationMillis = 520)),
                label = "splashFade"
            ) {
                SplashScreen()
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
        wifiOnly = prefs.getBoolean("wifi_only", false),
        compactList = prefs.getBoolean("compact_list", false),
        autoPlayNext = prefs.getBoolean("auto_play_next", false),
        subfolderMode = prefs.getString("subfolder_mode", "off") ?: "off",
        peertubeServer = prefs.getString("peertube_server", "https://framatube.org") ?: "https://framatube.org",
        jamendoClientId = prefs.getString("jamendo_client_id", "") ?: "",
        filenameTemplate = prefs.getString("filename_template", "{title} - {artist}") ?: "{title} - {artist}"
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
        .putBoolean("compact_list", settings.compactList)
        .putBoolean("auto_play_next", settings.autoPlayNext)
        .putString("subfolder_mode", settings.subfolderMode)
        .putString("peertube_server", settings.peertubeServer)
        .putString("jamendo_client_id", settings.jamendoClientId)
        .putString("filename_template", settings.filenameTemplate)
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
    fun audioSessionId(): Int = PlayerHub.audioSessionId()

    fun setSpeed(speed: Float) {
        PlayerHub.updateSpeed(speed)
    }

    fun play(ref: String, onDone: () -> Unit): Boolean = play(ref, "", "", onDone)

    fun play(ref: String, title: String, artist: String, onDone: () -> Unit): Boolean {
        return PlayerHub.playLocal(context, ref, title, artist, onDone = onDone)
    }

    fun stop() {
        PlayerHub.stopPlayback()
    }

    fun release() {
        // Playback lives in the media service, so it keeps going in the background.
    }
}

fun loadHistoryList(prefs: SharedPreferences): List<HistoryEntry> {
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
                size = obj.optLong("size"),
                url = obj.optString("url"),
                source = obj.optString("source"),
                uploader = obj.optString("uploader")
            )
        }
    } catch (e: Exception) {
        emptyList()
    }
}

fun saveHistoryList(prefs: SharedPreferences, list: List<HistoryEntry>) {
    val array = JSONArray()
    for (entry in list) {
        array.put(
            JSONObject().apply {
                put("title", entry.title)
                put("path", entry.path)
                put("ref", entry.ref)
                put("date", entry.date)
                put("size", entry.size)
                put("url", entry.url)
                put("source", entry.source)
                put("uploader", entry.uploader)
            }
        )
    }
    prefs.edit().putString("history", array.toString()).apply()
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

internal fun chooseFreeName(tree: DocumentFile, name: String, suffix: String): String {
    if (tree.findFile(name) == null) return name
    val base = name.removeSuffix(".$suffix")
    var i = 2
    while (true) {
        val candidate = "$base ($i).$suffix"
        if (tree.findFile(candidate) == null) return candidate
        i++
    }
}

internal fun deleteRef(context: Context, ref: String) {
    try {
        if (ref.startsWith("content://")) {
            context.contentResolver.delete(Uri.parse(ref), null, null)
        } else {
            File(ref).delete()
        }
    } catch (_: Exception) {
    }
}

internal fun sanitizeBaseName(raw: String): String {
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
    return name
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

data class VideoPick(val stream: VideoStream, val note: String?)

internal fun pickVideo(info: StreamInfo): VideoPick {
    val muxed = info.videoStreams.orEmpty().filter { it.content.isNotBlank() && !it.isVideoOnly }
    if (muxed.isEmpty()) {
        val separate = info.videoOnlyStreams.orEmpty().any { it.content.isNotBlank() }
        if (separate) {
            throw IOException(
                "Only separate video and audio streams exist for this one, and merging them isn't supported. Video can't be downloaded."
            )
        }
        throw IOException("No video stream found for this video")
    }
    val mp4 = muxed.filter {
        (it.format?.suffix ?: "").equals("mp4", ignoreCase = true)
    }
    val pool = if (mp4.isNotEmpty()) mp4 else muxed
    val capped = pool.filter { videoHeight(it) in 1..720 }
    val best = if (capped.isNotEmpty()) {
        capped.maxByOrNull { videoHeight(it) } ?: capped.first()
    } else {
        pool.maxByOrNull { videoHeight(it) } ?: pool.first()
    }
    val h = videoHeight(best)
    val note = if (h > 720 || h <= 0) {
        val label = best.resolution.takeIf { it.isNotBlank() } ?: "unknown quality"
        "Saved the highest muxed video ($label); no muxed version at 720p or lower"
    } else {
        null
    }
    return VideoPick(best, note)
}

private fun videoHeight(v: VideoStream): Int {
    if (v.height > 0) return v.height
    val m = Regex("(\\d{3,4})p").find(v.resolution)
    return m?.groupValues?.get(1)?.toIntOrNull() ?: 0
}

fun formatByteSize(bytes: Long): String {
    if (bytes <= 0) return "0 KB"
    if (bytes >= 1024L * 1024L) {
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }
    return String.format(Locale.US, "%d KB", bytes / 1024)
}
