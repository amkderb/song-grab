package com.ace.songgrab

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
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

class PreviewPlayer(private val context: Context) {
    private var player: MediaPlayer? = null

    fun play(
        url: String,
        onStarted: () -> Unit,
        onDone: () -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        stop()
        return try {
            val headers = mapOf("User-Agent" to NetDownloader.USER_AGENT)
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(context, Uri.parse(url), headers)
                setOnPreparedListener {
                    onStarted()
                    it.start()
                }
                setOnCompletionListener {
                    onDone()
                    stop()
                }
                setOnErrorListener { _, what, extra ->
                    onError(mediaErrorText(what, extra))
                    stop()
                    true
                }
                prepareAsync()
            }
            player = mp
            true
        } catch (e: Exception) {
            stop()
            onError(describeErrorText(e))
            false
        }
    }

    fun progress(): Float {
        val mp = player ?: return 0f
        return try {
            val total = mp.duration
            if (total > 0) (mp.currentPosition.toFloat() / total).coerceIn(0f, 1f) else 0f
        } catch (_: Exception) {
            0f
        }
    }

    fun stop() {
        try {
            player?.reset()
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

private fun mediaErrorText(what: Int, extra: Int): String {
    val whatName = when (what) {
        MediaPlayer.MEDIA_ERROR_UNKNOWN -> "MEDIA_ERROR_UNKNOWN"
        MediaPlayer.MEDIA_ERROR_SERVER_DIED -> "MEDIA_ERROR_SERVER_DIED"
        else -> "what=$what"
    }
    val extraName = when (extra) {
        MediaPlayer.MEDIA_ERROR_IO -> "MEDIA_ERROR_IO"
        MediaPlayer.MEDIA_ERROR_MALFORMED -> "MEDIA_ERROR_MALFORMED"
        MediaPlayer.MEDIA_ERROR_UNSUPPORTED -> "MEDIA_ERROR_UNSUPPORTED"
        MediaPlayer.MEDIA_ERROR_TIMED_OUT -> "MEDIA_ERROR_TIMED_OUT"
        else -> "extra=$extra"
    }
    return "$whatName ($extraName)"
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

fun resolveAudioStreamUrl(item: SongResult): String {
    ensureNewPipe()
    val service = NewPipe.getServiceByUrl(item.url)
    val info = StreamInfo.getInfo(service, item.url)
    val stream = pickAudio(info.audioStreams)
        ?: throw IOException("No audio stream found for this video")
    val content: String? = stream.content
    if (content.isNullOrBlank()) throw IOException("Empty audio stream URL")
    return content
}
