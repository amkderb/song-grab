package com.ace.songgrab

import android.annotation.SuppressLint
import android.content.Context
import android.media.audiofx.Visualizer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.IOException
import kotlin.math.sqrt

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
    private var sessionId = 0
    private var visualizer: Visualizer? = null
    private var meterOn = false
    @Volatile
    private var level = 0f

    @OptIn(UnstableApi::class)
    private fun monoRenderers(): DefaultRenderersFactory {
        val mixing = ChannelMixingAudioProcessor()
        try {
            mixing.putChannelMixingMatrix(ChannelMixingMatrix.createForConstantPower(1, 1))
            mixing.putChannelMixingMatrix(ChannelMixingMatrix.createForConstantPower(2, 1))
            mixing.putChannelMixingMatrix(ChannelMixingMatrix.createForConstantPower(3, 1))
            mixing.putChannelMixingMatrix(ChannelMixingMatrix.createForConstantPower(4, 1))
            mixing.putChannelMixingMatrix(ChannelMixingMatrix.createForConstantPower(5, 1))
            mixing.putChannelMixingMatrix(ChannelMixingMatrix.createForConstantPower(6, 1))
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
            val builder = ExoPlayer.Builder(context)
                .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                    true
                )
                .setHandleAudioBecomingNoisy(true)
            if (PlayerFx.mono) {
                builder.setRenderersFactory(monoRenderers())
            }
            val exo = builder.build()
            exo.setPlaybackSpeed(PlayerFx.speed)
            var started = false
            var finished = false
            exo.addListener(object : Player.Listener {
                override fun onAudioSessionIdChanged(audioSessionId: Int) {
                    if (exo !== player) return
                    sessionId = audioSessionId
                    PlayerFx.apply(audioSessionId)
                    if (meterOn) startVisualizer(audioSessionId)
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (exo !== player) return
                    when (playbackState) {
                        Player.STATE_READY -> {
                            if (sessionId > 0) PlayerFx.apply(sessionId)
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
            sessionId = exo.audioSessionId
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

    fun setSpeed(speed: Float) {
        try {
            player?.setPlaybackSpeed(speed)
        } catch (_: Exception) {
        }
    }

    fun reapplyFx() {
        if (sessionId > 0) PlayerFx.apply(sessionId)
    }

    fun applySettings() {
        try {
            player?.setPlaybackSpeed(PlayerFx.speed)
        } catch (_: Exception) {
        }
        reapplyFx()
    }

    @SuppressLint("MissingPermission")
    fun setMeter(enabled: Boolean): Boolean {
        meterOn = enabled
        if (!enabled) {
            stopVisualizer()
            level = 0f
            return true
        }
        val id = sessionId
        if (id <= 0) return false
        startVisualizer(id)
        return visualizer != null
    }

    fun meterAvailable(): Boolean {
        return visualizer != null
    }

    fun level(): Float = level

    @SuppressLint("MissingPermission")
    private fun startVisualizer(id: Int) {
        stopVisualizer()
        try {
            val vis = Visualizer(0, id)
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
                        level = (rms.toFloat() * 1.8f).coerceIn(0f, 1f)
                    }

                    override fun onFftDataCapture(
                        visualizer: Visualizer?,
                        fft: ByteArray?,
                        samplingRate: Int
                    ) {
                    }
                },
                Visualizer.getMaxCaptureRate(),
                true,
                false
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
        stopVisualizer()
        level = 0f
        sessionId = 0
        PlayerFx.release()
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
