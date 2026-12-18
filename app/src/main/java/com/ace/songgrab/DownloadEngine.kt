package com.ace.songgrab

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

private data class StreamPick(
    val url: String,
    val suffix: String,
    val mime: String,
    val title: String,
    val artist: String,
    val coverUrl: String?,
    val note: String?
)

/**
 * Runs one queue entry end to end: resolve the best stream for the chosen mode
 * (audio or video), download the bytes into the cache (resumable), convert an
 * m4a to mp3, embed title/artist/cover tags, then save the finished file to the
 * destination folder (Downloads/songgrab or the folder picked in Settings).
 */
suspend fun downloadItem(
    context: Context,
    entry: QueueEntry,
    folderUri: String?,
    resumeFrom: PartialDownload?,
    control: DownloadControl,
    onUpdate: suspend (Float, String?) -> Unit
): SavedFile {
    ensureNewPipe()
    val item = entry.song
    val key = entry.key
    var temp = if (resumeFrom != null && resumeFrom.ref.startsWith("/")) {
        File(resumeFrom.ref)
    } else {
        tempFileFor(context, key)
    }
    val pick = resolvePick(item, entry.mode)
    val notes = ArrayList<String>()
    if (!pick.note.isNullOrBlank()) notes.add(pick.note)

    var finalExt: String
    var finalMime: String

    if (item.direct && looksLikeHls(item.url, item.ext)) {
        onUpdate(0f, "Preparing HLS…")
        val out = downloadHls(context, item.url, control) { pct ->
            onUpdate(pct, "Downloading HLS…")
        }
        temp = out.file
        finalExt = out.ext
        finalMime = out.mime
    } else {
        val dlLabel = if (entry.mode == DownloadMode.VIDEO) "Downloading video…" else "Downloading…"
        try {
            downloadToFile(pick.url, temp, pick.suffix, control, resumeFrom) { pct ->
                onUpdate(pct, dlLabel)
            }
        } catch (e: IOException) {
            // A paused signed link can expire; one quiet retry from zero is kinder than failing.
            if (resumeFrom != null && e.message?.contains("403") == true) {
                if (temp.exists()) temp.delete()
                downloadToFile(pick.url, temp, pick.suffix, null, control) { pct ->
                    onUpdate(pct, dlLabel)
                }
            } else {
                throw e
            }
        }
        finalExt = pick.suffix.lowercase()
        finalMime = pick.mime

        if (entry.mode == DownloadMode.AUDIO && !item.direct) {
            if (finalExt == "m4a" || finalExt == "mp4" || finalExt == "aac") {
                onUpdate(1f, "Converting to mp3…")
                val mp3 = File(tempDir(context), temp.nameWithoutExtension + ".mp3")
                val err = convertToMp3(temp, mp3)
                if (err == null && mp3.exists() && mp3.length() > 1024) {
                    temp.delete()
                    temp = mp3
                    finalExt = "mp3"
                    finalMime = "audio/mpeg"
                } else {
                    if (mp3.exists()) mp3.delete()
                    notes.add("mp3 conversion skipped: ${err ?: "empty output"}")
                }
            } else if (finalExt != "mp3") {
                notes.add("kept .$finalExt, mp3 conversion only works on m4a")
            }
        }
    }

    if (finalExt == "mp3" || finalExt == "m4a" || finalExt == "mp4") {
        onUpdate(1f, "Writing tags…")
        val cover = fetchThumbBytes(pick.coverUrl)
        val tagTitle = pick.title.ifBlank { item.title }
        val tagArtist = pick.artist.ifBlank { item.uploader }
        val tagErr = embedTags(temp, tagTitle, tagArtist, cover)
        if (tagErr != null) notes.add("tags skipped: $tagErr")
    }

    onUpdate(1f, "Saving…")
    val base = sanitizeBaseName(
        listOf(pick.title, pick.artist)
            .filter { it.isNotBlank() }
            .joinToString(" - ")
            .ifBlank { item.title }
    )
    val fileName = "$base.$finalExt"
    val saved = saveToDestination(context, folderUri, fileName, finalExt, finalMime, temp)
    try {
        temp.delete()
    } catch (_: Exception) {
    }
    val note = notes.joinToString(" · ").takeIf { it.isNotBlank() }
    return saved.copy(note = note)
}

internal fun looksLikeHls(url: String, ext: String?): Boolean {
    val lower = url.lowercase()
    if (ext != null && ext.equals("m3u8", ignoreCase = true)) return true
    val path = lower.substringBefore('?')
    return path.endsWith(".m3u8")
}

private suspend fun resolvePick(item: SongResult, mode: DownloadMode): StreamPick {
    if (item.direct) {
        val ext = (item.ext ?: extFromUrl(item.url) ?: "bin").lowercase()
        val mime = item.mime ?: mimeForExt(ext)
        return StreamPick(
            url = item.url,
            suffix = ext,
            mime = mime,
            title = item.title.ifBlank { "file" },
            artist = item.uploader,
            coverUrl = null,
            note = null
        )
    }
    val service = NewPipe.getServiceByUrl(item.url)
    val info = StreamInfo.getInfo(service, item.url)
    val title = info.name ?: item.title
    val artist = info.uploaderName ?: item.uploader
    val cover = pickThumbnailUrl(info)
    if (mode == DownloadMode.VIDEO) {
        val vp = pickVideo(info)
        val suffix = vp.stream.format?.suffix ?: "mp4"
        val mime = vp.stream.format?.mimeType ?: mimeForExt(suffix)
        return StreamPick(vp.stream.content, suffix, mime, title, artist, cover, vp.note)
    }
    val stream = pickAudio(info.audioStreams)
        ?: throw IOException("No audio stream found for this video")
    val suffix = stream.format?.suffix ?: "m4a"
    val mime = stream.format?.mimeType ?: "audio/mp4"
    return StreamPick(stream.content, suffix, mime, title, artist, cover, null)
}

private fun pickThumbnailUrl(info: StreamInfo): String? {
    val list = info.thumbnails.orEmpty().filter { it.url.isNotBlank() }
    if (list.isEmpty()) {
        return try {
            info.thumbnailUrl.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }
    val known = list.filter { it.width > 0 }
    if (known.isEmpty()) return list.first().url
    val under = known.filter { it.width <= 720 }
    val pick = if (under.isNotEmpty()) {
        under.maxByOrNull { it.width } ?: under.first()
    } else {
        known.minByOrNull { it.width } ?: known.first()
    }
    return pick.url
}

internal fun extFromUrl(url: String): String? {
    val clean = url.substringBefore('#').substringBefore('?')
    val last = clean.substringAfterLast('/', "")
    val dot = last.lastIndexOf('.')
    if (dot <= 0 || dot == last.length - 1) return null
    return last.substring(dot + 1).lowercase()
}

internal fun mimeForExt(ext: String): String {
    return when (ext.lowercase()) {
        "mp4" -> "video/mp4"
        "webm" -> "video/webm"
        "mov" -> "video/quicktime"
        "m4a" -> "audio/mp4"
        "mp3" -> "audio/mpeg"
        "ogg", "oga" -> "audio/ogg"
        "wav" -> "audio/wav"
        "m3u8" -> "application/vnd.apple.mpegurl"
        "ts" -> "video/mp2t"
        else -> "application/octet-stream"
    }
}

private suspend fun downloadToFile(
    url: String,
    file: File,
    suffix: String,
    control: DownloadControl,
    resumeFrom: PartialDownload?,
    onProgress: suspend (Float) -> Unit
) {
    var startAt = 0L
    if (resumeFrom != null && file.exists()) {
        startAt = minOf(file.length(), resumeFrom.bytes)
    }
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        instanceFollowRedirects = true
        connectTimeout = 20000
        readTimeout = 25000
        setRequestProperty("User-Agent", NetDownloader.USER_AGENT)
        setRequestProperty("Accept", "*/*")
        if (startAt > 0) setRequestProperty("Range", "bytes=$startAt-")
    }
    try {
        val code = conn.responseCode
        if (code != 206 && code !in 200..299) {
            val rs = conn.responseMessage ?: ""
            throw IOException(("HTTP $code $rs").trim())
        }
        val resuming = startAt > 0 && code == 206
        val contentLength = conn.contentLengthLong
        val fullTotal = if (resuming) startAt + contentLength else contentLength
        val effectiveStart = if (resuming) startAt else 0L
        control.bytesDone = effectiveStart
        if (!resuming && file.exists()) file.delete()
        if (file.parentFile != null && !file.parentFile.exists()) file.parentFile.mkdirs()
        val out = FileOutputStream(file, resuming)
        try {
            conn.inputStream.use { input ->
                copyStream(input, out, effectiveStart, fullTotal, control, onProgress)
            }
        } catch (p: PauseSignal) {
            out.flush()
            out.close()
            throw PauseException(
                PartialDownload(
                    name = file.name,
                    ref = file.absolutePath,
                    path = "cache",
                    suffix = suffix,
                    bytes = control.bytesDone
                )
            )
        } finally {
            try {
                out.close()
            } catch (_: Exception) {
            }
        }
    } finally {
        conn.disconnect()
    }
}

private suspend fun copyStream(
    input: InputStream,
    out: OutputStream,
    startBytes: Long,
    totalBytes: Long,
    control: DownloadControl,
    onProgress: suspend (Float) -> Unit
) {
    val buf = ByteArray(64 * 1024)
    var done = startBytes
    control.bytesDone = done
    var lastPct = -1
    while (true) {
        if (control.pauseRequested) throw PauseSignal()
        currentCoroutineContext().ensureActive()
        val read = input.read(buf)
        if (read < 0) break
        out.write(buf, 0, read)
        done += read
        control.bytesDone = done
        if (totalBytes > 0) {
            val pct = ((done * 100) / totalBytes).toInt().coerceIn(0, 100)
            if (pct != lastPct) {
                lastPct = pct
                onProgress(pct / 100f)
            }
        }
    }
    out.flush()
}

private fun saveToDestination(
    context: Context,
    folderUri: String?,
    fileName: String,
    ext: String,
    mime: String,
    source: File
): SavedFile {
    val sourceSize = source.length()
    if (!folderUri.isNullOrBlank()) {
        val tree = DocumentFile.fromTreeUri(context, Uri.parse(folderUri))
            ?: throw IOException("The chosen folder is not available")
        if (!tree.canWrite()) throw IOException("No write access to the chosen folder")
        val finalName = chooseFreeName(tree, fileName, ext)
        val doc = tree.createFile(mime, finalName)
            ?: throw IOException("Cannot create the file in the chosen folder")
        val label = folderLabelFor(context, folderUri)
        try {
            val out = context.contentResolver.openOutputStream(doc.uri, "wt")
                ?: throw IOException("Cannot open the file for writing")
            out.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            }
        } catch (e: Exception) {
            try {
                doc.delete()
            } catch (_: Exception) {
            }
            throw e
        }
        return SavedFile(finalName, doc.uri.toString(), "$label/$finalName", sourceSize)
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/songgrab")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Cannot create the file in Downloads")
        try {
            val out = resolver.openOutputStream(uri, "wt")
                ?: throw IOException("Cannot open the file for writing")
            out.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            }
        } catch (e: Exception) {
            try {
                resolver.delete(uri, null, null)
            } catch (_: Exception) {
            }
            throw e
        }
        val done = ContentValues().apply {
            put(MediaStore.Downloads.IS_PENDING, 0)
        }
        resolver.update(uri, done, null, null)
        return SavedFile(
            fileName,
            uri.toString(),
            "Downloads/songgrab/$fileName",
            sourceSize
        )
    }

    val dir = File(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
        "songgrab"
    )
    if (!dir.exists() && !dir.mkdirs()) {
        throw IOException("Cannot create Downloads/songgrab")
    }
    var target = File(dir, fileName)
    if (target.exists()) {
        val stem = fileName.removeSuffix(".$ext")
        var i = 2
        while (target.exists()) {
            target = File(dir, "$stem ($i).$ext")
            i++
        }
    }
    try {
        target.outputStream().use { output ->
            source.inputStream().use { input -> input.copyTo(output) }
        }
    } catch (e: Exception) {
        try {
            target.delete()
        } catch (_: Exception) {
        }
        throw e
    }
    MediaScannerConnection.scanFile(
        context,
        arrayOf(target.absolutePath),
        arrayOf(mime),
        null
    )
    return SavedFile(
        target.name,
        target.absolutePath,
        "Downloads/songgrab/${target.name}",
        sourceSize
    )
}
