package com.ace.songgrab

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.audiofx.Visualizer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * One built-in player for the whole app: previews, saved Library files and
 * the full-screen Now Playing sheet all play through this single ExoPlayer,
 * hosted by a MediaSessionService so the notification and lock screen carry
 * play/pause, previous/next and seek while the app is in the background.
 */
data class TrackInfo(
    val url: String,
    val title: String,
    val artist: String = "",
    val local: Boolean = false
)

class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val exo = PlayerHub.get(this)
        try {
            session = MediaSession.Builder(this, exo).build()
        } catch (_: Throwable) {
            session = null
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = PlayerHub.peek()
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        try {
            session?.release()
        } catch (_: Exception) {
        }
        session = null
        super.onDestroy()
    }
}

object PlayerHub {
    var current by mutableStateOf<TrackInfo?>(null)
    var isPlaying by mutableStateOf(false)
    var isBuffering by mutableStateOf(false)
    var positionMs by mutableStateOf(0L)
    var durationMs by mutableStateOf(0L)
    var speed by mutableStateOf(1f)
    var pitchPreserved by mutableStateOf(true)
    var repeatMode by mutableStateOf(0) // 0 off, 1 all, 2 one
    var shuffle by mutableStateOf(false)
    var abStartMs by mutableStateOf(-1L)
    var abEndMs by mutableStateOf(-1L)
    var bookmarks by mutableStateOf<List<Long>>(emptyList())
    var spectrum by mutableStateOf(List(16) { 0f })
    var level by mutableStateOf(0f)
    var sleepEndMs by mutableStateOf(0L)
    var fadeOut by mutableStateOf(true)
    var errorText by mutableStateOf<String?>(null)
    var hasTrack by mutableStateOf(false)

    private var appContext: Context? = null
    private var exo: ExoPlayer? = null
    private var builtMono = false
    private var sessionId = 0
    private var visualizer: Visualizer? = null
    private var meterOn = false
    private val handler = Handler(Looper.getMainLooper())
    private var tracks: List<TrackInfo> = emptyList()
    private var onStartedCb: (() -> Unit)? = null
    private var onDoneCb: (() -> Unit)? = null
    private var onErrorCb: ((String) -> Unit)? = null
    private var pendingSeekMs = -1L
    private var seeking = false
    private var seekTargetMs = -1L
    private var seekStartedAt = 0L
    private var resumeRestoreAllowed = false
    private var lastSavedPos = -1L
    private var lastTick = 0L
    private var tickerRunning = false

    private val listener = object : Player.Listener {
        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            sessionId = audioSessionId
            PlayerFx.apply(audioSessionId)
            if (meterOn) startVisualizer(audioSessionId)
        }

        override fun onIsPlayingChanged(playing: Boolean) {
            isPlaying = playing
            if (playing) {
                startTicker()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> isBuffering = true
                Player.STATE_READY -> {
                    isBuffering = false
                    val m = exo
                    if (m != null) {
                        val d = m.duration
                        if (d != C.TIME_UNSET && d > 0) durationMs = d
                        if (pendingSeekMs >= 0) {
                            val target = pendingSeekMs
                            pendingSeekMs = -1L
                            if (target in 1 until durationMs.coerceAtLeast(1)) {
                                beginSeek(target)
                                try {
                                    m.seekTo(target)
                                } catch (_: Exception) {
                                }
                            }
                        } else if (resumeRestoreAllowed && !seeking && positionMs == 0L) {
                            // 2.9: only restore the saved spot once per track, and never after
                            // the user deliberately sought (e.g. back to 0).
                            resumeRestoreAllowed = false
                            restoreResumePosition()
                        }
                    }
                    if (isPlaying) startTicker()
                    onStartedCb?.invoke()
                }
                Player.STATE_ENDED -> {
                    isBuffering = false
                    positionMs = durationMs
                    val cb = onDoneCb
                    onDoneCb = null
                    cb?.invoke()
                }
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val m = exo ?: return
            val idx = m.currentMediaItemIndex
            if (idx in tracks.indices) {
                val t = tracks[idx]
                current = t
                abStartMs = -1L
                abEndMs = -1L
                bookmarks = loadBookmarks(t.url)
                positionMs = 0L
                seeking = false
                resumeRestoreAllowed = true
                pendingSeekMs = resumePositionFor(t.url)
                val d = m.duration
                if (d != C.TIME_UNSET && d > 0) durationMs = d
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            isBuffering = false
            val text = playerErrorText(error, current?.local == true)
            errorText = text
            onErrorCb?.invoke(text)
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            tickerRunning = false
            val m = exo ?: return
            try {
                val now = System.currentTimeMillis()
                if (seeking) {
                    // 2.9: while a seek to 0 or anywhere is settling the old
                    // position must not overwrite the spot we just jumped to.
                    val cur = try {
                        m.currentPosition
                    } catch (_: Exception) {
                        seekTargetMs
                    }
                    val matches = abs(cur - seekTargetMs) <= 1200L
                    val elapsed = now - seekStartedAt
                    val settled = elapsed > 1500L ||
                        (elapsed > 150L && matches && m.playbackState != Player.STATE_BUFFERING)
                    if (settled) {
                        seeking = false
                        val d = m.duration
                        if (d != C.TIME_UNSET && d > 0) durationMs = d
                        positionMs = if (matches) cur.coerceAtLeast(0L) else seekTargetMs.coerceAtLeast(0L)
                    }
                }
                if (!seeking) {
                    val pos = m.currentPosition.coerceAtLeast(0L)
                    positionMs = pos
                    val d = m.duration
                    if (d != C.TIME_UNSET && d > 0) durationMs = d
                    // A-B repeat loop
                    if (abStartMs >= 0 && abEndMs > abStartMs && pos >= abEndMs) {
                        seekTo(abStartMs)
                    }
                    level = currentLevel
                    if (pos - lastSavedPos > 2500L) {
                        saveResumePosition(pos)
                    }
                }
                // Sleep timer with an optional fade over the last 15 seconds
                if (sleepEndMs > 0L) {
                    val left = sleepEndMs - System.currentTimeMillis()
                    if (left <= 0L) {
                        m.volume = 1f
                        m.playWhenReady = false
                        sleepEndMs = 0L
                    } else if (fadeOut) {
                        val fadeMs = 15000L
                        m.volume = if (left < fadeMs) (left.toFloat() / fadeMs.toFloat()).coerceIn(0f, 1f) else 1f
                    } else {
                        m.volume = 1f
                    }
                } else if (m.volume != 1f) {
                    m.volume = 1f
                }
            } catch (_: Exception) {
            }
            if (m.playWhenReady) startTicker()
        }
    }

    private var currentLevel = 0f

    fun peek(): ExoPlayer? = exo

    fun get(context: Context): ExoPlayer {
        appContext = context.applicationContext
        exo?.let { return it }
        val built = buildPlayer(context.applicationContext)
        exo = built
        builtMono = PlayerFx.mono
        restoreModes(built)
        return built
    }

    private fun ensureService(context: Context) {
        try {
            val intent = Intent(context.applicationContext, PlaybackService::class.java)
            context.applicationContext.startService(intent)
        } catch (_: Exception) {
        }
    }

    @OptIn(UnstableApi::class)
    private fun monoRenderers(context: Context): DefaultRenderersFactory {
        val mixing = ChannelMixingAudioProcessor()
        try {
            mixing.putChannelMixingMatrix(ChannelMixingMatrix(1, 1, floatArrayOf(1f)))
            mixing.putChannelMixingMatrix(ChannelMixingMatrix(2, 1, floatArrayOf(0.5f, 0.5f)))
        } catch (_: Exception) {
        }
        return object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParams: Boolean
            ): AudioSink {
                val processors: Array<AudioProcessor> = arrayOf(mixing)
                return DefaultAudioSink.Builder(context)
                    .setAudioProcessors(processors)
                    .build()
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun buildPlayer(context: Context): ExoPlayer {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(NetDownloader.USER_AGENT)
            .setDefaultRequestProperties(mapOf("Accept" to "*/*"))
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(20000)
            .setReadTimeoutMs(30000)
        // DefaultDataSource picks FileDataSource for file:// and content:// URIs
        // and only uses the HTTP factory for http(s), so local files play too.
        val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)
        val builder = ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
        if (PlayerFx.mono) {
            builder.setRenderersFactory(monoRenderers(context))
        }
        val p = builder.build()
        p.addListener(listener)
        return p
    }

    private fun restoreModes(p: ExoPlayer) {
        try {
            p.repeatMode = when (repeatMode) {
                2 -> Player.REPEAT_MODE_ONE
                1 -> Player.REPEAT_MODE_ALL
                else -> Player.REPEAT_MODE_OFF
            }
            p.shuffleModeEnabled = shuffle
            p.setPlaybackParameters(
                PlaybackParameters(PlayerFx.speed, if (pitchPreserved) 1f else PlayerFx.speed)
            )
        } catch (_: Exception) {
        }
    }

    private fun prefs(): android.content.SharedPreferences? {
        val ctx = appContext ?: return null
        return ctx.getSharedPreferences("songgrab", Context.MODE_PRIVATE)
    }

    fun loadPrefs(context: Context) {
        appContext = context.applicationContext
        val p = prefs() ?: return
        pitchPreserved = p.getBoolean("pitch_preserved", true)
        repeatMode = p.getInt("repeat_mode", 0)
        shuffle = p.getBoolean("shuffle_on", false)
        fadeOut = p.getBoolean("sleep_fade", true)
        speed = PlayerFx.speed
    }

    fun saveUiPrefs() {
        prefs()?.edit()
            ?.putBoolean("pitch_preserved", pitchPreserved)
            ?.putInt("repeat_mode", repeatMode)
            ?.putBoolean("shuffle_on", shuffle)
            ?.putBoolean("sleep_fade", fadeOut)
            ?.apply()
    }

    private fun resumeKey(url: String): String = "resume_" + abs(url.hashCode()).toString(16)

    private fun resumePositionFor(url: String): Long {
        val p = prefs() ?: return -1L
        val pos = p.getLong(resumeKey(url), 0L)
        return if (pos > 5000L) pos else -1L
    }

    private fun restoreResumePosition() {
        val m = exo ?: return
        val t = current ?: return
        val pos = resumePositionFor(t.url)
        if (pos > 0 && pos < durationMs - 3000L) {
            beginSeek(pos)
            try {
                m.seekTo(pos)
            } catch (_: Exception) {
            }
        }
    }

    private fun saveResumePosition(pos: Long) {
        val t = current ?: return
        val p = prefs() ?: return
        lastSavedPos = pos
        try {
            if (durationMs > 0 && pos > durationMs - 4000L) {
                p.edit().remove(resumeKey(t.url)).apply()
            } else if (pos > 3000L) {
                p.edit().putLong(resumeKey(t.url), pos).apply()
            }
        } catch (_: Exception) {
        }
    }

    private fun loadBookmarks(url: String): List<Long> {
        val p = prefs() ?: return emptyList()
        val raw = p.getString("bookmarks_json", null) ?: return emptyList()
        return try {
            val root = JSONObject(raw)
            val arr = root.optJSONArray(url) ?: return emptyList()
            (0 until arr.length()).map { arr.optLong(it) }.filter { it >= 0 }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun persistBookmarks(url: String, list: List<Long>) {
        val p = prefs() ?: return
        val raw = p.getString("bookmarks_json", null)
        val root = try {
            if (raw.isNullOrBlank()) JSONObject() else JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
        val arr = JSONArray()
        for (ms in list) arr.put(ms)
        root.put(url, arr)
        p.edit().putString("bookmarks_json", root.toString()).apply()
    }

    /** A bare local path has no URL scheme, so ExoPlayer cannot open it: give it file://. */
    private fun localUri(ref: String): String {
        val t = ref.trim()
        return if (
            t.startsWith("file://") || t.startsWith("content://") ||
            t.startsWith("http://") || t.startsWith("https://")
        ) {
            t
        } else {
            Uri.fromFile(java.io.File(t)).toString()
        }
    }

    @OptIn(UnstableApi::class)
    private fun mediaItemFor(t: TrackInfo): MediaItem {
        val uri = if (t.local) Uri.parse(localUri(t.url)) else Uri.parse(t.url)
        return MediaItem.Builder()
            .setUri(uri)
            .setMediaId(t.url)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(t.title.ifBlank { "Sonar" })
                    .setArtist(t.artist.ifBlank { if (t.local) "Saved file" else "Preview" })
                    .build()
            )
            .build()
    }

    fun playUrl(
        context: Context,
        url: String,
        title: String,
        artist: String,
        queue: List<TrackInfo> = emptyList(),
        startIndex: Int = -1,
        onStarted: () -> Unit = {},
        onDone: () -> Unit = {},
        onError: (String) -> Unit = {}
    ): Boolean {
        val track = TrackInfo(url = url, title = title, artist = artist, local = false)
        return start(context, track, queue, startIndex, onStarted, onDone, onError)
    }

    fun playLocal(
        context: Context,
        ref: String,
        title: String,
        artist: String = "",
        onStarted: () -> Unit = {},
        onDone: () -> Unit = {},
        onError: (String) -> Unit = {}
    ): Boolean {
        val track = TrackInfo(url = localUri(ref), title = title, artist = artist, local = true)
        return start(context, track, emptyList(), -1, onStarted, onDone, onError)
    }

    private fun start(
        context: Context,
        track: TrackInfo,
        queue: List<TrackInfo>,
        startIndex: Int,
        onStarted: () -> Unit,
        onDone: () -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        return try {
            appContext = context.applicationContext
            val m = get(context)
            ensureService(context)
            errorText = null
            onStartedCb = onStarted
            onDoneCb = onDone
            onErrorCb = onError
            val list = if (queue.isEmpty()) listOf(track) else queue.toMutableList().also { q ->
                if (q.none { it.url == track.url }) q.add(track)
            }
            tracks = list
            val idx = if (startIndex in list.indices && list[startIndex].url == track.url) {
                startIndex
            } else {
                list.indexOfFirst { it.url == track.url }.coerceAtLeast(0)
            }
            current = track
            hasTrack = true
            abStartMs = -1L
            abEndMs = -1L
            bookmarks = loadBookmarks(track.url)
            positionMs = 0L
            durationMs = 0L
            lastSavedPos = -1L
            seeking = false
            seekTargetMs = -1L
            resumeRestoreAllowed = true
            pendingSeekMs = resumePositionFor(track.url)
            restoreModes(m)
            m.setMediaItems(list.map { mediaItemFor(it) }, idx, 0L)
            m.prepare()
            m.playWhenReady = true
            if (meterOn) startVisualizer(sessionId)
            startTicker()
            true
        } catch (e: Exception) {
            errorText = describeErrorText(e)
            onErrorCb?.invoke(errorText ?: "Player error")
            false
        }
    }

    fun togglePause() {
        val m = exo ?: return
        try {
            m.playWhenReady = !m.playWhenReady
            isPlaying = m.playWhenReady
        } catch (_: Exception) {
        }
    }

    fun pause() {
        try {
            exo?.playWhenReady = false
            isPlaying = false
        } catch (_: Exception) {
        }
    }

    fun resume() {
        val m = exo ?: return
        try {
            ensureService(appContext ?: return)
            m.playWhenReady = true
        } catch (_: Exception) {
        }
    }

    private fun beginSeek(target: Long) {
        seeking = true
        seekTargetMs = target
        seekStartedAt = System.currentTimeMillis()
        pendingSeekMs = -1L
        resumeRestoreAllowed = false
        positionMs = target
        lastSavedPos = -1L
        startTicker()
    }

    fun seekTo(ms: Long) {
        val m = exo ?: return
        try {
            val clamped = ms.coerceIn(0L, if (durationMs > 0) durationMs else Long.MAX_VALUE)
            beginSeek(clamped)
            m.seekTo(clamped)
            // 2.9: seeking to the start forgets the old resume point, so leaving
            // and reopening the track starts at 0 too instead of jumping back.
            val t = current
            val p = prefs()
            if (t != null && p != null) {
                lastSavedPos = clamped
                try {
                    if (clamped < 3000L) p.edit().remove(resumeKey(t.url)).apply()
                    else p.edit().putLong(resumeKey(t.url), clamped).apply()
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
    }

    fun skipBy(deltaMs: Long) {
        seekTo(positionMs + deltaMs)
    }

    fun next() {
        val m = exo ?: return
        try {
            if (m.hasNextMediaItem()) {
                m.seekToNextMediaItem()
                m.playWhenReady = true
            }
        } catch (_: Exception) {
        }
    }

    fun previous() {
        val m = exo ?: return
        try {
            if (positionMs > 3000L) {
                seekTo(0L)
            } else if (m.hasPreviousMediaItem()) {
                m.seekToPreviousMediaItem()
                m.playWhenReady = true
            }
        } catch (_: Exception) {
        }
    }

    fun cycleRepeat(): Int {
        repeatMode = (repeatMode + 1) % 3
        val m = exo
        try {
            m?.repeatMode = when (repeatMode) {
                2 -> Player.REPEAT_MODE_ONE
                1 -> Player.REPEAT_MODE_ALL
                else -> Player.REPEAT_MODE_OFF
            }
        } catch (_: Exception) {
        }
        saveUiPrefs()
        return repeatMode
    }

    fun toggleShuffle(): Boolean {
        shuffle = !shuffle
        try {
            exo?.shuffleModeEnabled = shuffle
        } catch (_: Exception) {
        }
        saveUiPrefs()
        return shuffle
    }

    fun setA(): Long {
        abStartMs = positionMs
        if (abEndMs >= 0 && abEndMs <= abStartMs) abEndMs = -1L
        return abStartMs
    }

    fun setB(): Long {
        if (abStartMs < 0) abStartMs = positionMs.coerceAtLeast(0L)
        abEndMs = positionMs
        if (abEndMs <= abStartMs + 500L) abEndMs = -1L
        return abEndMs
    }

    fun clearAB() {
        abStartMs = -1L
        abEndMs = -1L
    }

    fun addBookmark(): List<Long> {
        val t = current ?: return bookmarks
        val list = (bookmarks + positionMs).distinct().sorted()
        bookmarks = list
        persistBookmarks(t.url, list)
        return list
    }

    fun deleteBookmark(ms: Long) {
        val t = current ?: return
        val list = bookmarks.filter { it != ms }
        bookmarks = list
        persistBookmarks(t.url, list)
    }

    fun jumpBookmark(ms: Long) {
        seekTo(ms)
    }

    fun updateSpeed(speedValue: Float) {
        speed = speedValue
        applyPlaybackParams()
    }

    fun togglePitchPreserved(): Boolean {
        pitchPreserved = !pitchPreserved
        saveUiPrefs()
        applyPlaybackParams()
        return pitchPreserved
    }

    private fun applyPlaybackParams() {
        val m = exo ?: return
        try {
            val pitch = if (pitchPreserved) 1f else PlayerFx.speed
            m.setPlaybackParameters(PlaybackParameters(PlayerFx.speed, pitch))
        } catch (_: Exception) {
        }
    }

    fun applySettings() {
        appContext?.let { ctx ->
            val monoChanged = builtMono != PlayerFx.mono
            if (monoChanged) {
                rebuild(ctx)
            }
        }
        applyPlaybackParams()
        val sid = sessionId
        if (sid > 0) PlayerFx.apply(sid)
        if (meterOn) startVisualizer(sessionId)
    }

    private fun rebuild(context: Context) {
        val old = exo
        val wasPlaying = old?.playWhenReady ?: false
        val pos = old?.currentPosition ?: 0L
        val idx = old?.currentMediaItemIndex ?: 0
        val items = tracks
        try {
            old?.removeListener(listener)
            old?.release()
        } catch (_: Exception) {
        }
        stopVisualizer()
        exo = null
        sessionId = 0
        val built = buildPlayer(context)
        exo = built
        builtMono = PlayerFx.mono
        restoreModes(built)
        if (items.isNotEmpty()) {
            try {
                built.setMediaItems(items.map { mediaItemFor(it) }, idx.coerceIn(0, items.size - 1), pos)
                built.prepare()
                built.playWhenReady = wasPlaying
            } catch (_: Exception) {
            }
        }
    }

    fun stopPlayback() {
        val m = exo
        val t = current
        val pos = positionMs
        if (t != null && pos > 0) saveResumePosition(pos)
        try {
            m?.stop()
            m?.clearMediaItems()
        } catch (_: Exception) {
        }
        stopVisualizer()
        currentLevel = 0f
        level = 0f
        spectrum = List(16) { 0f }
        isPlaying = false
        isBuffering = false
        seeking = false
        seekTargetMs = -1L
        resumeRestoreAllowed = false
        positionMs = 0L
        durationMs = 0L
        current = null
        hasTrack = false
        onStartedCb = null
        onDoneCb = null
        onErrorCb = null
        tracks = emptyList()
        PlayerFx.release()
        sessionId = 0
        try {
            appContext?.stopService(Intent(appContext, PlaybackService::class.java))
        } catch (_: Exception) {
        }
    }

    fun audioSessionId(): Int = sessionId

    fun setSleepMinutes(minutes: Int) {
        sleepEndMs = if (minutes <= 0) 0L else System.currentTimeMillis() + minutes * 60000L
        if (minutes <= 0) {
            try {
                exo?.volume = 1f
            } catch (_: Exception) {
            }
        }
    }

    fun toggleFadeOut(): Boolean {
        fadeOut = !fadeOut
        saveUiPrefs()
        return fadeOut
    }

    @SuppressLint("MissingPermission")
    fun setMeter(enabled: Boolean): Boolean {
        meterOn = enabled
        if (!enabled) {
            stopVisualizer()
            currentLevel = 0f
            level = 0f
            spectrum = List(16) { 0f }
            return true
        }
        val id = sessionId
        if (id <= 0) return false
        startVisualizer(id)
        return visualizer != null
    }

    fun meterAvailable(): Boolean = visualizer != null

    @SuppressLint("MissingPermission")
    private fun startVisualizer(id: Int) {
        stopVisualizer()
        try {
            val vis = Visualizer(id)
            val size = Visualizer.getCaptureSizeRange()[0]
            vis.captureSize = size
            vis.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(
                        visualizer: Visualizer?,
                        waveform: ByteArray?,
                        samplingRate: Int
                    ) {
                        if (waveform == null || waveform.isEmpty()) return
                        var sum = 0.0
                        for (b in waveform) {
                            val v = b.toDouble()
                            sum += v * v
                        }
                        val rms = sqrt(sum / waveform.size) / 128.0
                        currentLevel = (rms.toFloat() * 1.8f).coerceIn(0f, 1f)
                    }

                    override fun onFftDataCapture(
                        visualizer: Visualizer?,
                        fft: ByteArray?,
                        samplingRate: Int
                    ) {
                        if (fft == null || fft.size < 32) return
                        val bands = 16
                        val half = fft.size / 2
                        val out = ArrayList<Float>(bands)
                        for (band in 0 until bands) {
                            val start = (band * half / bands).coerceAtLeast(1)
                            val end = ((band + 1) * half / bands).coerceAtLeast(start + 1)
                            var acc = 0f
                            var count = 0
                            var i = start
                            while (i < end && i < half) {
                                val mag = (fft[i].toInt() and 0xFF).toFloat() / 255f
                                acc += mag
                                count++
                                i++
                            }
                            val v = if (count > 0) acc / count else 0f
                            out.add((v * (1.1f + band * 0.04f)).coerceIn(0f, 1f))
                        }
                        spectrum = out
                    }
                },
                Visualizer.getMaxCaptureRate(),
                true,
                true
            )
            vis.enabled = true
            visualizer = vis
        } catch (_: Throwable) {
            visualizer = null
        }
    }

    private fun stopVisualizer() {
        try {
            visualizer?.enabled = false
        } catch (_: Exception) {
        }
        try {
            visualizer?.release()
        } catch (_: Exception) {
        }
        visualizer = null
    }

    fun progress(): Float {
        return if (durationMs > 0) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    }

    private fun startTicker() {
        if (tickerRunning) return
        tickerRunning = true
        handler.postDelayed(ticker, 250L)
    }
}

private fun playerErrorText(error: PlaybackException, local: Boolean = false): String {
    val name = PlaybackException.getErrorCodeName(error.errorCode)
    val detail = error.cause?.takeIf { it !== error }?.message?.takeIf { it.isNotBlank() }
    val friendly = when (name) {
        "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED",
        "ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT" ->
            if (local) "Could not open this local file" else "No internet connection for this stream"
        "ERROR_CODE_IO_BAD_HTTP_STATUS" ->
            if (local) "Could not open this local file" else "The server refused this stream (expired link or blocked)"
        "ERROR_CODE_IO_FILE_NOT_FOUND" ->
            if (local) "The saved file was not found (it may have been moved or deleted)"
            else "The stream link was not found (it may have expired)"
        "ERROR_CODE_IO_NO_PERMISSION" ->
            if (local) "Android blocked this local file" else "Android blocked this stream"
        "ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED" -> "This link is not HTTPS, so Android blocked it"
        "ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE" ->
            if (local) "This local file is not audio" else "The server sent something that isn't audio"
        "ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE" ->
            if (local) "The local file ended early" else "The stream ended early"
        "ERROR_CODE_TIMEOUT" ->
            if (local) "Opening the local file timed out" else "The stream timed out"
        "ERROR_CODE_DECODING_FAILED",
        "ERROR_CODE_DECODING_FORMAT_UNSUPPORTED",
        "ERROR_CODE_DECODER_INIT_FAILED" -> "This audio can't be decoded on this phone"
        "ERROR_CODE_PARSING_CONTAINER_MALFORMED",
        "ERROR_CODE_PARSING_MANIFEST_MALFORMED",
        "ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED" ->
            if (local) "This local file could not be read" else "The stream data was unreadable"
        else -> if (local) "Could not play this local file" else "Could not play this stream"
    }
    return if (detail != null) "$friendly ($detail)" else friendly
}
