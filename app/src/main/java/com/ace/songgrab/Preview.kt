package com.ace.songgrab

import android.content.Context
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.IOException

data class PreviewRowState(
    val active: Boolean = false,
    val loading: Boolean = false,
    val playing: Boolean = false,
    val error: String? = null,
    val progress: Float = 0f
)

/**
 * Preview playback now rides on the single built-in player (PlayerHub) so the
 * mini player, the full-screen Now Playing sheet and the notification all
 * show the same song and the same controls.
 */
class PreviewPlayer(private val context: Context) {
    init {
        PlayerHub.loadPrefs(context)
    }

    fun play(
        url: String,
        onStarted: () -> Unit,
        onDone: () -> Unit,
        onError: (String) -> Unit,
        title: String = "",
        artist: String = "",
        queue: List<TrackInfo> = emptyList(),
        startIndex: Int = -1
    ): Boolean {
        return PlayerHub.playUrl(
            context = context,
            url = url,
            title = title,
            artist = artist,
            queue = queue,
            startIndex = startIndex,
            onStarted = onStarted,
            onDone = onDone,
            onError = onError
        )
    }

    fun setSpeed(speed: Float) {
        PlayerHub.updateSpeed(speed)
    }

    fun reapplyFx() {
        val id = PlayerHub.audioSessionId()
        if (id > 0) PlayerFx.apply(id)
    }

    fun applySettings() {
        PlayerHub.applySettings()
    }

    fun setMeter(enabled: Boolean): Boolean {
        return PlayerHub.setMeter(enabled)
    }

    fun meterAvailable(): Boolean {
        return PlayerHub.meterAvailable()
    }

    fun level(): Float = PlayerHub.level

    fun spectrum(): List<Float> = PlayerHub.spectrum

    fun progress(): Float = PlayerHub.progress()

    fun positionMs(): Long = PlayerHub.positionMs

    fun durationMs(): Long = PlayerHub.durationMs

    fun seekTo(ms: Long) {
        PlayerHub.seekTo(ms)
    }

    fun skipBy(seconds: Int) {
        PlayerHub.skipBy(seconds * 1000L)
    }

    fun togglePause() {
        PlayerHub.togglePause()
    }

    fun stop() {
        PlayerHub.stopPlayback()
    }

    fun release() {
        // The player lives in the playback service so audio keeps going in
        // the background; leaving the screen only detaches the callbacks.
    }
}

fun resolveAudioStreamUrl(item: SongResult): String {
    if (item.direct) return item.url
    if (item.kind == "peertube" || item.kind == "archive") return resolveDirectOrAddon(item)
    ensureNewPipe()
    val service = NewPipe.getServiceByUrl(item.url)
    val info = StreamInfo.getInfo(service, item.url)
    val stream = pickAudio(info.audioStreams)
        ?: throw IOException("No audio stream found for this video")
    val content: String? = stream.content
    if (content.isNullOrBlank()) throw IOException("Empty audio stream URL")
    return content
}

fun describeErrorText(e: Exception): String {
    val msg = e.message
    val base = if (!msg.isNullOrBlank()) msg else e.javaClass.simpleName
    val cause = e.cause
    if (cause != null && cause !== e) {
        val cm = cause.message
        if (!cm.isNullOrBlank() && !base.contains(cm)) return "$base ($cm)"
    }
    return base
}
