package com.ace.songgrab

import android.content.Context
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

data class HlsOutput(val file: File, val ext: String, val mime: String)

private data class HlsKey(val method: String, val uri: String?, val ivHex: String?)

/**
 * Plain HTTP download of an HLS (.m3u8) stream: the variant is picked from a
 * master playlist, then every segment is fetched in order and joined into one
 * .ts file (or .mp4 when the playlist starts with an EXT-X-MAP init segment).
 * AES-128 encrypted segments are decrypted with the playlist's key.
 */
suspend fun downloadHls(
    context: Context,
    url: String,
    control: DownloadControl,
    onProgress: suspend (Float) -> Unit
): HlsOutput {
    var text = httpGetText(url)
    var currentUrl = url
    var depth = 0
    while (text.contains("#EXT-X-STREAM-INF") && !text.contains("#EXTINF") && depth < 3) {
        val variant = pickBestVariant(text, currentUrl)
            ?: throw IOException("HLS master playlist has no variant streams")
        currentUrl = variant
        text = httpGetText(currentUrl)
        depth++
    }
    val lines = text.lines()
    val segments = ArrayList<String>()
    val segmentKeyList = ArrayList<HlsKey?>()
    var mediaSeq = 0L
    var currentKey: HlsKey? = null
    var mapUri: String? = null
    var mapKey: HlsKey? = null
    for (raw in lines) {
        val line = raw.trim()
        if (line.isEmpty()) continue
        if (line.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
            mediaSeq = line.substringAfter(":").trim().toLongOrNull() ?: 0L
            continue
        }
        if (line.startsWith("#EXT-X-KEY:")) {
            currentKey = parseKey(line.substringAfter(":"))
            continue
        }
        if (line.startsWith("#EXT-X-MAP:")) {
            val uri = attrValue(line.substringAfter(":"), "URI")
            if (uri != null) {
                mapUri = resolveUrl(currentUrl, uri)
                mapKey = currentKey
            }
            continue
        }
        if (line.startsWith("#")) continue
        segments.add(resolveUrl(currentUrl, line))
        segmentKeyList.add(currentKey)
    }
    if (segments.isEmpty()) throw IOException("HLS playlist has no segments")
    if (segments.size > 4000) throw IOException("HLS playlist is too long (${segments.size} segments)")
    val ext = if (mapUri != null) "mp4" else "ts"
    val mime = if (ext == "mp4") "video/mp4" else "video/mp2t"
    val outFile = File(tempDir(context), "hls_" + System.currentTimeMillis() + "." + ext)
    val keys = HashMap<String, ByteArray>()

    suspend fun fetchKey(key: HlsKey): ByteArray {
        val uri = key.uri ?: throw IOException("HLS AES key has no URI")
        val abs = resolveUrl(currentUrl, uri)
        keys[abs]?.let { return it }
        val bytes = httpGetBytes(abs)
        keys[abs] = bytes
        return bytes
    }

    suspend fun decryptIfNeeded(data: ByteArray, key: HlsKey?, seq: Long): ByteArray {
        if (key == null) return data
        val method = key.method.uppercase()
        if (method == "NONE") return data
        if (method != "AES-128") throw IOException("HLS encryption $method is not supported")
        val keyBytes = fetchKey(key)
        val iv = parseIv(key.ivHex, seq)
        return aesDecrypt(data, keyBytes, iv)
    }

    FileOutputStream(outFile).use { out ->
        if (mapUri != null) {
            val init = httpGetBytes(mapUri)
            out.write(decryptIfNeeded(init, mapKey, mediaSeq))
        }
        var lastPct = -1
        for ((index, segUrl) in segments.withIndex()) {
            currentCoroutineContext().ensureActive()
            if (control.pauseRequested) {
                throw PauseException(PartialDownload("", "", "cache", ext, 0L))
            }
            val seq = mediaSeq + index
            val data = httpGetBytes(segUrl)
            val keyForSegment = segmentKeyList.getOrNull(index)
            out.write(decryptIfNeeded(data, keyForSegment, seq))
            val pct = ((index + 1) * 100 / segments.size).coerceIn(0, 100)
            if (pct != lastPct) {
                lastPct = pct
                onProgress(pct / 100f)
            }
        }
        out.flush()
    }
    return HlsOutput(outFile, ext, mime)
}

private fun pickBestVariant(text: String, baseUrl: String): String? {
    var bestUrl: String? = null
    var bestBandwidth = -1L
    val lines = text.lines()
    var i = 0
    while (i < lines.size) {
        val line = lines[i].trim()
        if (line.startsWith("#EXT-X-STREAM-INF:")) {
            val bw = attrValue(line.substringAfter(":"), "BANDWIDTH")?.toLongOrNull() ?: 0L
            var j = i + 1
            while (j < lines.size && (lines[j].trim().isEmpty() || lines[j].trim().startsWith("#"))) j++
            if (j < lines.size) {
                val uri = resolveUrl(baseUrl, lines[j].trim())
                if (bw > bestBandwidth) {
                    bestBandwidth = bw
                    bestUrl = uri
                }
                i = j
            }
        }
        i++
    }
    return bestUrl
}

private fun parseKey(attrs: String): HlsKey {
    val method = attrValue(attrs, "METHOD") ?: "NONE"
    val uri = attrValue(attrs, "URI")
    val iv = attrValue(attrs, "IV")
    return HlsKey(method, uri, iv)
}

private fun attrValue(attrs: String, name: String): String? {
    val re = Regex("(?:^|,)\\s*" + Regex.escape(name) + "\\s*=\\s*(\"[^\"]*\"|[^,]*)")
    val m = re.find(attrs) ?: return null
    var v = m.groupValues[1].trim()
    if (v.startsWith("\"") && v.endsWith("\"") && v.length >= 2) {
        v = v.substring(1, v.length - 1)
    }
    return v.ifBlank { null }
}

internal fun resolveUrl(base: String, ref: String): String {
    return try {
        URL(URL(base), ref).toString()
    } catch (_: Exception) {
        ref
    }
}

private fun parseIv(hex: String?, seq: Long): ByteArray {
    if (!hex.isNullOrBlank()) {
        val clean = hex.removePrefix("0x").removePrefix("0X")
        val out = ByteArray(16)
        val padded = clean.padStart(32, '0').takeLast(32)
        var i = 0
        while (i < 16) {
            val hi = padded[i * 2].digitToIntOrNull(16)
            val lo = padded[i * 2 + 1].digitToIntOrNull(16)
            if (hi == null || lo == null) break
            out[i] = ((hi shl 4) or lo).toByte()
            i++
        }
        return out
    }
    val out = ByteArray(16)
    var v = seq
    for (i in 15 downTo 8) {
        out[i] = (v and 0xff).toByte()
        v = v shr 8
    }
    return out
}

private fun aesDecrypt(data: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
    val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
    return cipher.doFinal(data)
}

internal fun httpGetText(url: String): String {
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        instanceFollowRedirects = true
        connectTimeout = 20000
        readTimeout = 25000
        setRequestProperty("User-Agent", NetDownloader.USER_AGENT)
        setRequestProperty("Accept", "*/*")
    }
    try {
        val code = conn.responseCode
        if (code !in 200..299) {
            val rs = conn.responseMessage ?: ""
            throw IOException(("HTTP $code $rs").trim())
        }
        return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    } finally {
        conn.disconnect()
    }
}

internal fun httpGetBytes(url: String): ByteArray {
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        instanceFollowRedirects = true
        connectTimeout = 20000
        readTimeout = 25000
        setRequestProperty("User-Agent", NetDownloader.USER_AGENT)
        setRequestProperty("Accept", "*/*")
    }
    try {
        val code = conn.responseCode
        if (code !in 200..299) {
            val rs = conn.responseMessage ?: ""
            throw IOException(("HTTP $code $rs").trim())
        }
        return conn.inputStream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (true) {
                val r = input.read(buf)
                if (r < 0) break
                out.write(buf, 0, r)
            }
            out.toByteArray()
        }
    } finally {
        conn.disconnect()
    }
}
