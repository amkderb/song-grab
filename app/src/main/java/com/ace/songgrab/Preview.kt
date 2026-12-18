package com.ace.songgrab

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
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
    private var player: ExoPlayer? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    fun play(
        url: String,
        onStarted: () -> Unit,
        onDone: () -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        stop()
        return try {
            val httpFactory = DefaultHttpDataSource.Factory()
                .setUserAgent(NetDownloader.USER_AGENT)
                .setDefaultRequestProperties(mapOf("Accept" to "*/*"))
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(20000)
                .setReadTimeoutMs(30000)
            val exo = ExoPlayer.Builder(context)
                .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                    true
                )
                .setHandleAudioBecomingNoisy(true)
                .build()
            var started = false
            var finished = false
            exo.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (exo !== player) return
                    when (playbackState) {
                        Player.STATE_READY -> {
                            if (!started) {
                                started = true
                                onStarted()
                            }
                            exo.play()
                        }
                        Player.STATE_ENDED -> {
                            if (!finished) {
                                finished = true
                                onDone()
                                mainHandler.post { if (exo === player) stop() }
                            }
                        }
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (exo !== player) return
                    if (!finished) {
                        finished = true
                        onError(playerErrorText(error))
                        mainHandler.post { if (exo === player) stop() }
                    }
                }
            })
            player = exo
            exo.setMediaItem(MediaItem.fromUri(Uri.parse(url)))
            exo.playWhenReady = true
            exo.prepare()
            true
        } catch (e: Exception) {
            stop()
            onError(describeErrorText(e))
            false
        }
    }

    fun progress(): Float {
        val exo = player ?: return 0f
        return try {
            val total = exo.duration
            if (total != C.TIME_UNSET && total > 0) {
                (exo.currentPosition.toFloat() / total).coerceIn(0f, 1f)
            } else {
                0f
            }
        } catch (_: Exception) {
            0f
        }
    }

    fun stop() {
        val exo = player
        player = null
        if (exo != null) {
            try {
                exo.stop()
            } catch (_: Exception) {
            }
            try {
                exo.release()
            } catch (_: Exception) {
            }
        }
    }

    fun release() {
        stop()
    }
}

private fun playerErrorText(error: PlaybackException): String {
    val code = PlaybackException.getErrorCodeName(error.errorCode)
    val cause = error.cause
    if (cause != null && cause !== error) {
        val cm = cause.message
        if (!cm.isNullOrBlank()) return "$code ($cm)"
    }
    val msg = error.message
    return if (!msg.isNullOrBlank()) "$code: $msg" else code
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
