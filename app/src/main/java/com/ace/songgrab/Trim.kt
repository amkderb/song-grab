package com.ace.songgrab

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * Cuts a clip out of an mp4/m4a/mov/webm file without re-encoding: samples
 * between startMs and endMs are copied into a new container. The start snaps
 * to the nearest sync frame before startMs, so a video clip can start a little
 * earlier than asked. Returns null on success, or an error text.
 */
fun trimContainer(input: File, output: File, startMs: Long, endMs: Long, ext: String): String? {
    var extractor: MediaExtractor? = null
    var muxer: MediaMuxer? = null
    try {
        val ex = MediaExtractor()
        extractor = ex
        ex.setDataSource(input.absolutePath)
        if (startMs > 0) {
            ex.seekTo(startMs * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        }
        val format = when (ext.lowercase()) {
            "webm" -> MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
            else -> MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
        }
        val mux = MediaMuxer(output.absolutePath, format)
        muxer = mux
        val trackMap = HashMap<Int, Int>()
        for (i in 0 until ex.trackCount) {
            val mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
            if (!mime.startsWith("audio/") && !mime.startsWith("video/")) continue
            ex.selectTrack(i)
            trackMap[i] = mux.addTrack(ex.getTrackFormat(i))
        }
        if (trackMap.isEmpty()) return "no audio or video track to trim"
        mux.start()
        val buf = ByteBuffer.allocate(512 * 1024)
        val info = MediaCodec.BufferInfo()
        val endUs = if (endMs > 0) endMs * 1000L else Long.MAX_VALUE
        var firstTime = -1L
        while (true) {
            val idx = ex.sampleTrackIndex
            if (idx < 0) break
            val timeUs = ex.sampleTime
            if (timeUs > endUs) break
            if (firstTime < 0) firstTime = timeUs
            val outTrack = trackMap[idx] ?: -1
            if (outTrack >= 0) {
                buf.clear()
                val size = ex.readSampleData(buf, 0)
                if (size > 0) {
                    info.offset = 0
                    info.size = size
                    info.presentationTimeUs = (timeUs - firstTime).coerceAtLeast(0L)
                    info.flags = if ((ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    }
                    mux.writeSampleData(outTrack, buf, info)
                }
            }
            ex.advance()
        }
        mux.stop()
        return null
    } catch (e: Exception) {
        return describeErrorText(e)
    } finally {
        try {
            muxer?.release()
        } catch (_: Exception) {
        }
        try {
            extractor?.release()
        } catch (_: Exception) {
        }
    }
}
