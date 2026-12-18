package com.ace.songgrab

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.TagOptionSingleton
import org.jaudiotagger.tag.images.StandardArtwork
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Cover art and title/artist tags.
 * mp3 gets a hand-written ID3v2.3 block (TIT2, TPE1, APIC) so it never depends
 * on image handling inside the tagging library. m4a/mp4 are tagged through
 * jaudiotagger (title and artist always; cover art when the library's image
 * code works on Android, otherwise it is skipped and said so). Any failure
 * leaves the file intact and comes back as error text, never faked.
 */
fun embedTags(file: File, title: String, artist: String, cover: ByteArray?): String? {
    val ext = file.extension.lowercase()
    if (ext == "mp3") {
        if (writeId3v2(file, title, artist, cover)) return null
    }
    var artNote: String? = null
    try {
        TagOptionSingleton.getInstance().setAndroid(true)
        val af = AudioFileIO.read(file)
        val tag = af.getTagOrCreateAndSetDefault()
        if (title.isNotBlank()) tag.setField(FieldKey.TITLE, title)
        if (artist.isNotBlank()) tag.setField(FieldKey.ARTIST, artist)
        if (cover != null && cover.isNotEmpty() && ext != "mp3") {
            try {
                val art = StandardArtwork()
                art.setBinaryData(cover)
                art.setMimeType("image/jpeg")
                art.setDescription("Cover")
                art.setPictureType(3)
                try {
                    tag.deleteArtworkField()
                } catch (_: Throwable) {
                }
                tag.setField(art)
            } catch (e: Throwable) {
                artNote = "cover art not embedded in .$ext"
            }
        }
        af.commit()
        return artNote
    } catch (e: Throwable) {
        return describeErrorText(Exception(e.message ?: e.javaClass.simpleName, e))
    }
}

fun fetchThumbBytes(url: String?): ByteArray? {
    if (url.isNullOrBlank()) return null
    return try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 15000
        conn.readTimeout = 15000
        conn.setRequestProperty("User-Agent", NetDownloader.USER_AGENT)
        conn.setRequestProperty("Accept", "image/*")
        try {
            if (conn.responseCode !in 200..299) {
                null
            } else {
                val raw = conn.inputStream.use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    var total = 0
                    var tooBig = false
                    while (true) {
                        val r = input.read(buf)
                        if (r < 0) break
                        total += r
                        if (total > 4 * 1024 * 1024) {
                            tooBig = true
                            break
                        }
                        out.write(buf, 0, r)
                    }
                    if (tooBig) null else out.toByteArray()
                }
                if (raw == null) null else shrinkToJpeg(raw)
            }
        } finally {
            conn.disconnect()
        }
    } catch (_: Throwable) {
        null
    }
}

private fun shrinkToJpeg(raw: ByteArray): ByteArray? {
    return try {
        val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return null
        val maxSide = maxOf(bmp.width, bmp.height)
        val scaled = if (maxSide > 640) {
            val ratio = 640f / maxSide.toFloat()
            val w = (bmp.width * ratio).toInt().coerceAtLeast(1)
            val h = (bmp.height * ratio).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bmp, w, h, true)
        } else {
            bmp
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
        out.toByteArray()
    } catch (_: Throwable) {
        null
    }
}

private fun writeId3v2(file: File, title: String, artist: String, cover: ByteArray?): Boolean {
    return try {
        val frames = ByteArrayOutputStream()
        fun putFrame(id: String, payload: ByteArray) {
            frames.write(id.toByteArray(Charsets.ISO_8859_1))
            val len = payload.size
            frames.write((len ushr 24) and 0xff)
            frames.write((len ushr 16) and 0xff)
            frames.write((len ushr 8) and 0xff)
            frames.write(len and 0xff)
            frames.write(0)
            frames.write(0)
            frames.write(payload)
        }
        fun utf16Payload(text: String): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(0x01)
            out.write(0xFF)
            out.write(0xFE)
            out.write(text.toByteArray(Charsets.UTF_16LE))
            return out.toByteArray()
        }
        if (title.isNotBlank()) putFrame("TIT2", utf16Payload(title))
        if (artist.isNotBlank()) putFrame("TPE1", utf16Payload(artist))
        if (cover != null && cover.isNotEmpty()) {
            val out = ByteArrayOutputStream()
            out.write(0x00)
            out.write("image/jpeg".toByteArray(Charsets.ISO_8859_1))
            out.write(0)
            out.write(0x03)
            out.write(0)
            out.write(cover)
            putFrame("APIC", out.toByteArray())
        }
        val body = frames.toByteArray()
        if (body.isEmpty()) return true
        val size = body.size
        val header = byteArrayOf(
            'I'.code.toByte(),
            'D'.code.toByte(),
            '3'.code.toByte(),
            3,
            0,
            0,
            ((size shr 21) and 0x7f).toByte(),
            ((size shr 14) and 0x7f).toByte(),
            ((size shr 7) and 0x7f).toByte(),
            (size and 0x7f).toByte()
        )
        val audioStart = existingId3Size(file)
        val tmp = File(file.parentFile, file.name + ".tagtmp")
        tmp.outputStream().use { out ->
            out.write(header)
            out.write(body)
            file.inputStream().use { input ->
                var skip = audioStart
                val buf = ByteArray(64 * 1024)
                while (skip > 0) {
                    val s = input.skip(skip)
                    if (s <= 0) break
                    skip -= s
                }
                while (true) {
                    val r = input.read(buf)
                    if (r < 0) break
                    out.write(buf, 0, r)
                }
            }
        }
        if (file.delete()) {
            if (tmp.renameTo(file)) {
                true
            } else {
                tmp.delete()
                false
            }
        } else {
            tmp.delete()
            false
        }
    } catch (_: Throwable) {
        false
    }
}

private fun existingId3Size(file: File): Long {
    return try {
        file.inputStream().use { input ->
            val head = ByteArray(10)
            var read = 0
            while (read < 10) {
                val r = input.read(head, read, 10 - read)
                if (r < 0) return 0L
                read += r
            }
            if (head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte()) {
                val size = ((head[6].toInt() and 0x7f) shl 21) or
                    ((head[7].toInt() and 0x7f) shl 14) or
                    ((head[8].toInt() and 0x7f) shl 7) or
                    (head[9].toInt() and 0x7f)
                (10 + size).toLong()
            } else {
                0L
            }
        }
    } catch (_: Throwable) {
        0L
    }
}
