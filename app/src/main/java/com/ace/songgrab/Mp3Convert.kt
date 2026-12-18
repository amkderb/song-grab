package com.ace.songgrab

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import de.sciss.jump3r.mp3.BitStream
import de.sciss.jump3r.mp3.GainAnalysis
import de.sciss.jump3r.mp3.ID3Tag
import de.sciss.jump3r.mp3.Lame
import de.sciss.jump3r.mp3.LameGlobalFlags
import de.sciss.jump3r.mp3.Presets
import de.sciss.jump3r.mp3.Quantize
import de.sciss.jump3r.mp3.QuantizePVT
import de.sciss.jump3r.mp3.Reservoir
import de.sciss.jump3r.mp3.Takehiro
import de.sciss.jump3r.mp3.VBRTag
import de.sciss.jump3r.mp3.Version
import de.sciss.jump3r.mp3.Parse
import de.sciss.jump3r.mpg.Common
import de.sciss.jump3r.mpg.Interface
import de.sciss.jump3r.mpg.MPGLib
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * m4a (AAC) to mp3 with no ffmpeg: Android's own MediaCodec decodes the AAC to
 * 16-bit PCM and jump3r (a pure Java port of LAME, on Maven Central) encodes
 * that to a 128 kbps CBR mp3. jump3r's LameEncoder wrapper needs
 * javax.sound.sampled, which Android does not have, so the LAME engine
 * (de.sciss.jump3r.mp3.Lame) is driven directly.
 *
 * startMs/endMs (0 = none) cut a clip while converting: decoding starts at the
 * nearest sync frame and stops at endMs.
 */
suspend fun convertToMp3(input: File, output: File, startMs: Long = 0L, endMs: Long = 0L): String? {
    var extractor: MediaExtractor? = null
    var decoder: MediaCodec? = null
    val lame = LameEngine()
    var out: FileOutputStream? = null
    var error: String? = null
    try {
        val ex = MediaExtractor()
        extractor = ex
        ex.setDataSource(input.absolutePath)
        var trackIndex = -1
        var format: MediaFormat? = null
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: ""
            if (mime.startsWith("audio/")) {
                trackIndex = i
                format = f
                break
            }
        }
        if (trackIndex < 0 || format == null) {
            return "no audio track found in the m4a"
        }
        ex.selectTrack(trackIndex)
        if (startMs > 0) {
            ex.seekTo(startMs * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        }
        val clipEndUs = if (endMs > 0) endMs * 1000L else Long.MAX_VALUE
        val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
        val dec = MediaCodec.createDecoderByType(mime)
        decoder = dec
        dec.configure(format, null, null, 0)
        dec.start()

        var sampleRate = format.intOr(MediaFormat.KEY_SAMPLE_RATE, 44100)
        var channels = format.intOr(MediaFormat.KEY_CHANNEL_COUNT, 2)
        var pcmFloat = false
        var encoderReady = false
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        val fos = FileOutputStream(output)
        out = fos
        var chunks = 0

        while (!outputDone) {
            currentCoroutineContext().ensureActive()
            if (!inputDone) {
                val inIndex = dec.dequeueInputBuffer(10000L)
                if (inIndex >= 0) {
                    val inBuf = dec.getInputBuffer(inIndex)
                    if (inBuf == null) {
                        dec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        val sampleTime = ex.sampleTime
                        val sampleSize = if (sampleTime >= 0 && sampleTime > clipEndUs) {
                            -1
                        } else {
                            ex.readSampleData(inBuf, 0)
                        }
                        if (sampleSize < 0) {
                            dec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            dec.queueInputBuffer(inIndex, 0, sampleSize, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
            }
            val outIndex = dec.dequeueOutputBuffer(info, 10000L)
            if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val of = dec.outputFormat
                sampleRate = of.intOr(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                channels = of.intOr(MediaFormat.KEY_CHANNEL_COUNT, channels)
                if (Build.VERSION.SDK_INT >= 24 && of.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                    pcmFloat = try {
                        of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    } catch (_: Exception) {
                        false
                    }
                }
            } else if (outIndex >= 0) {
                val buf = dec.getOutputBuffer(outIndex)
                val size = info.size
                if (buf != null && size > 0 &&
                    (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                ) {
                    if (!encoderReady) {
                        val initErr = lame.init(sampleRate, channels)
                        if (initErr != null) {
                            decoderRelease(dec)
                            return "mp3 encoder: $initErr"
                        }
                        encoderReady = true
                    }
                    val bytes = ByteArray(size)
                    buf.position(info.offset)
                    buf.get(bytes, 0, size)
                    val encoded = lame.encode(bytes, pcmFloat)
                    if (encoded != null && encoded.isNotEmpty()) {
                        fos.write(encoded)
                        chunks++
                    }
                }
                dec.releaseOutputBuffer(outIndex, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
            }
        }
        if (!encoderReady || chunks == 0) {
            error = "decoder produced no audio"
        } else {
            val tail = lame.finish()
            if (tail != null && tail.isNotEmpty()) fos.write(tail)
            fos.flush()
            fos.close()
            out = null
            if (output.length() < 1024) error = "encoder produced an empty file"
        }
        decoderRelease(dec)
        try {
            ex.release()
        } catch (_: Exception) {
        }
        extractor = null
    } catch (e: CancellationException) {
        error = "cancelled"
        throw e
    } catch (e: Throwable) {
        error = describeErrorText(Exception(e.message ?: e.javaClass.simpleName, e))
    } finally {
        try {
            out?.close()
        } catch (_: Exception) {
        }
        decoderRelease(decoder)
        decoder = null
        try {
            extractor?.release()
        } catch (_: Exception) {
        }
        lame.release()
        if (error != null) {
            try {
                output.delete()
            } catch (_: Exception) {
            }
        }
    }
    return error
}

private fun decoderRelease(codec: MediaCodec?) {
    if (codec == null) return
    try {
        codec.stop()
    } catch (_: Exception) {
    }
    try {
        codec.release()
    } catch (_: Exception) {
    }
}

private fun MediaFormat.intOr(key: String, def: Int): Int {
    return try {
        if (containsKey(key)) getInteger(key) else def
    } catch (_: Exception) {
        def
    }
}

private class LameEngine {
    private val lame = Lame()
    private var gfp: LameGlobalFlags? = null
    private var channels = 2
    private val mp3buf = ByteArray(32768)

    fun init(sampleRate: Int, channelCount: Int): String? {
        return try {
            val ga = GainAnalysis()
            val bs = BitStream()
            val p = Presets()
            val qupvt = QuantizePVT()
            val qu = Quantize()
            val vbr = VBRTag()
            val ver = Version()
            val id3 = ID3Tag()
            val rv = Reservoir()
            val tak = Takehiro()
            val parse = Parse()
            val mpg = MPGLib()
            val intf = Interface()
            val common = Common()
            lame.setModules(ga, bs, p, qupvt, qu, vbr, ver, id3, mpg)
            bs.setModules(ga, mpg, ver, vbr)
            id3.setModules(bs, ver)
            p.setModules(lame)
            qu.setModules(bs, rv, qupvt, tak)
            qupvt.setModules(tak, rv, lame.enc.psy)
            rv.setModules(bs)
            tak.setModules(qupvt)
            vbr.setModules(lame, bs, ver)
            parse.setModules(ver, id3, p)
            mpg.setModules(intf, common)
            intf.setModules(vbr, common)
            val g = lame.lame_init() ?: return "lame_init failed"
            channels = if (channelCount >= 2) 2 else 1
            g.num_channels = channels
            g.in_samplerate = sampleRate
            g.brate = 128
            g.quality = 5
            g.findReplayGain = false
            g.bWriteVbrTag = false
            id3.id3tag_init(g)
            g.write_id3tag_automatic = false
            val rc = lame.lame_init_params(g)
            if (rc < 0) {
                try {
                    lame.lame_close(g)
                } catch (_: Exception) {
                }
                return "lame_init_params returned $rc"
            }
            gfp = g
            null
        } catch (e: Throwable) {
            try {
                release()
            } catch (_: Exception) {
            }
            describeErrorText(Exception(e.message ?: e.javaClass.simpleName, e))
        }
    }

    fun encode(pcm: ByteArray, isFloat: Boolean): ByteArray? {
        val g = gfp ?: return null
        val totalSamples = if (isFloat) pcm.size / 4 else pcm.size / 2
        if (totalSamples <= 0) return null
        val inter = IntArray(totalSamples)
        if (isFloat) {
            val bb = java.nio.ByteBuffer.wrap(pcm).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until totalSamples) {
                val f = bb.float.coerceIn(-1f, 1f)
                inter[i] = (f * 32767f).toInt() shl 16
            }
        } else {
            for (i in 0 until totalSamples) {
                val lo = pcm[i * 2].toInt() and 0xff
                val hi = pcm[i * 2 + 1].toInt()
                val s = ((hi shl 8) or lo).toShort().toInt()
                inter[i] = s shl 16
            }
        }
        val out = ByteArrayOutputStream()
        val perCall = 4096 * channels
        var offset = 0
        while (offset < totalSamples) {
            val count = minOf(perCall, totalSamples - offset)
            val perChannel = count / channels
            if (perChannel <= 0) break
            val left = IntArray(perChannel)
            val right = IntArray(perChannel)
            if (channels == 2) {
                for (i in 0 until perChannel) {
                    left[i] = inter[offset + i * 2]
                    right[i] = inter[offset + i * 2 + 1]
                }
            } else {
                for (i in 0 until perChannel) {
                    left[i] = inter[offset + i]
                    right[i] = left[i]
                }
            }
            val res = lame.lame_encode_buffer_int(g, left, right, perChannel, mp3buf, 0, mp3buf.size)
            if (res < 0) throw IllegalStateException("lame encode error $res")
            if (res > 0) out.write(mp3buf, 0, res)
            offset += count
        }
        return out.toByteArray()
    }

    fun finish(): ByteArray? {
        val g = gfp ?: return null
        val out = ByteArrayOutputStream()
        val res = lame.lame_encode_flush(g, mp3buf, 0, mp3buf.size)
        if (res > 0) out.write(mp3buf, 0, res)
        try {
            lame.lame_close(g)
        } catch (_: Exception) {
        }
        gfp = null
        return out.toByteArray()
    }

    fun release() {
        val g = gfp
        if (g != null) {
            try {
                lame.lame_close(g)
            } catch (_: Exception) {
            }
        }
        gfp = null
    }
}
