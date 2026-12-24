package com.ace.songgrab

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.stream.AudioStream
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

/** Fills the user's file name template ({title}, {artist}, {source}, {duration}, {date}). */
internal fun applyFilenameTemplate(
    template: String,
    title: String,
    artist: String,
    source: String,
    durationSec: Long,
    dateMs: Long = System.currentTimeMillis()
): String {
    val tpl = template.ifBlank { "{title} - {artist}" }
    val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(dateMs))
    val filled = tpl
        .replace("{title}", title.trim())
        .replace("{artist}", artist.trim())
        .replace("{source}", source.trim())
        .replace("{duration}", formatDuration(durationSec))
        .replace("{date}", date)
    val clean = filled
        .replace(Regex("\\s+"), " ")
        .replace(Regex("(\\s*[-–_]\\s*){2,}"), " - ")
        .replace(Regex("\\s*\\[\\s*\\]"), "")
        .replace(Regex("\\s*\\(\\s*\\)"), "")
        .trim()
        .trim('-', '_', '.', ' ', '–')
    return clean.ifBlank {
        listOf(title.trim(), artist.trim()).filter { it.isNotBlank() }.joinToString(" - ").ifBlank { title.trim() }
    }
}

/**
 * Runs one queue entry end to end: resolve the best stream for the chosen mode
 * (audio or video), download the bytes into the cache (resumable), cut a clip
 * or convert an m4a to mp3, embed title/artist/cover tags, then save the
 * finished file to the destination folder (Downloads/songgrab, the folder
 * picked in Settings, with an optional source/artist subfolder).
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
    var pick = resolvePick(item, entry.mode)
    val notes = ArrayList<String>()
    val pickNote = pick.note
    if (!pickNote.isNullOrBlank()) notes.add(pickNote)
    val clipAsked = entry.clipStartSec > 0 || entry.clipEndSec > 0
    val clipValid = clipAsked && (entry.clipEndSec == 0 || entry.clipEndSec > entry.clipStartSec)
    if (clipAsked && !clipValid) notes.add("clip end was before start, so the whole file was saved")
    val clipStartMs = if (clipValid && entry.clipStartSec > 0) entry.clipStartSec * 1000L else 0L
    val clipEndMs = if (clipValid && entry.clipEndSec > 0) entry.clipEndSec * 1000L else 0L
    val pickExt = pick.suffix.lowercase()
    val deferPost = entry.mode == DownloadMode.AUDIO && !clipValid && !item.direct &&
        !looksLikeHls(pick.url, pick.suffix) &&
        (pickExt == "m4a" || pickExt == "mp4" || pickExt == "aac" || pickExt == "mp3")

    var finalExt: String
    var finalMime: String

    if (looksLikeHls(pick.url, pick.suffix)) {
        onUpdate(0f, "Preparing HLS…")
        val out = downloadHls(context, pick.url, control) { pct ->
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
                downloadToFile(pick.url, temp, pick.suffix, control, null) { pct ->
                    onUpdate(pct, dlLabel)
                }
            } else if (!item.direct && isBlockedSourceError(e)) {
                // 2.8: the signed media URL was rejected (403); resolve a fresh stream, preferring another container, once.
                val again = try {
                    resolvePick(item, entry.mode, alternate = true)
                } catch (_: Exception) {
                    null
                }
                if (again != null && again.url != pick.url) {
                    pick = again
                    if (temp.exists()) temp.delete()
                    downloadToFile(pick.url, temp, pick.suffix, control, null) { pct ->
                        onUpdate(pct, dlLabel)
                    }
                } else {
                    throw e
                }
            } else {
                throw e
            }
        }
        finalExt = pick.suffix.lowercase()
        finalMime = pick.mime

        if (entry.mode == DownloadMode.AUDIO && (!item.direct || clipValid) && !deferPost) {
            val wantTrim = clipValid
            if (finalExt == "m4a" || finalExt == "mp4" || finalExt == "aac") {
                onUpdate(1f, if (wantTrim) "Cutting clip and converting…" else "Converting to mp3…")
                val mp3 = File(tempDir(context), temp.nameWithoutExtension + "_c.mp3")
                val err = convertToMp3(temp, mp3, clipStartMs, clipEndMs)
                if (err == null && mp3.exists() && mp3.length() > 1024) {
                    temp.delete()
                    temp = mp3
                    finalExt = "mp3"
                    finalMime = "audio/mpeg"
                } else {
                    if (mp3.exists()) mp3.delete()
                    notes.add((if (wantTrim) "clip/mp3 conversion skipped: " else "mp3 conversion skipped: ") + (err ?: "empty output"))
                }
            } else if (finalExt == "mp3" && wantTrim) {
                onUpdate(1f, "Cutting clip…")
                val clipped = File(tempDir(context), temp.nameWithoutExtension + "_clip.mp3")
                val err = convertToMp3(temp, clipped, clipStartMs, clipEndMs)
                if (err == null && clipped.exists() && clipped.length() > 1024) {
                    temp.delete()
                    temp = clipped
                } else {
                    if (clipped.exists()) clipped.delete()
                    notes.add("clip skipped: ${err ?: "empty output"}")
                }
            } else if (wantTrim) {
                onUpdate(1f, "Cutting clip…")
                val out = File(tempDir(context), temp.nameWithoutExtension + "_clip." + finalExt)
                val err = trimContainer(temp, out, clipStartMs, clipEndMs, finalExt)
                if (err == null && out.exists() && out.length() > 512) {
                    temp.delete()
                    temp = out
                } else {
                    if (out.exists()) out.delete()
                    notes.add("clip skipped: ${err ?: "empty output"}")
                }
            } else if (finalExt != "mp3") {
                notes.add("kept .$finalExt, mp3 conversion only works on m4a")
            }
        }
    }

    if (entry.mode == DownloadMode.VIDEO && clipValid) {
        if (looksLikeHls(pick.url, pick.suffix)) {
            notes.add("clip skipped for HLS streams")
        } else {
            onUpdate(1f, "Cutting clip…")
            val out = File(tempDir(context), temp.nameWithoutExtension + "_clip." + finalExt)
            val err = trimContainer(temp, out, clipStartMs, clipEndMs, finalExt)
            if (err == null && out.exists() && out.length() > 512) {
                temp.delete()
                temp = out
            } else {
                if (out.exists()) out.delete()
                notes.add("clip skipped: ${err ?: "empty output"}")
            }
        }
    }

    if (!deferPost && (finalExt == "mp3" || finalExt == "m4a" || finalExt == "mp4")) {
        onUpdate(1f, "Writing tags…")
        val cover = fetchThumbBytes(pick.coverUrl)
        val tagTitle = pick.title.ifBlank { item.title }
        val tagArtist = pick.artist.ifBlank { item.uploader }
        val tagErr = embedTags(temp, tagTitle, tagArtist, cover)
        if (tagErr != null) notes.add("tags skipped: $tagErr")
    }

    onUpdate(1f, "Saving…")
    val sourceName = item.source.ifBlank { sourceLabelForUrl(item.url) }.ifBlank { "Other" }
    val template = prefsOf(context).getString("filename_template", "{title} - {artist}") ?: "{title} - {artist}"
    val autoName = applyFilenameTemplate(
        template = template,
        title = pick.title.ifBlank { item.title },
        artist = pick.artist.ifBlank { item.uploader },
        source = sourceName,
        durationSec = item.duration
    )
    val base = sanitizeBaseName(entry.customName?.takeIf { it.isNotBlank() } ?: autoName)
    val fileName = "$base.$finalExt"
    val subfolder = subfolderFor(context, sourceName, pick.artist.ifBlank { item.uploader })
    val saved = saveToDestination(context, folderUri, fileName, finalExt, finalMime, temp, subfolder)
    try {
        temp.delete()
    } catch (_: Exception) {
    }
    if (deferPost) {
        val coverUrl = pick.coverUrl
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                finishAudioDownload(context, entry, saved, folderUri, coverUrl, sourceName, base)
            } catch (e: Exception) {
                recordLastError(context, "background finish failed: ${e.message ?: e.javaClass.simpleName}")
            }
        }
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

private fun pickAlternateAudio(streams: List<AudioStream>): AudioStream? {
    val usable = streams.filter { it.content.isNotBlank() }
    if (usable.isEmpty()) return null
    val nonM4a = usable.filter { it.format != MediaFormat.M4A }
    val pool = if (nonM4a.isNotEmpty()) nonM4a else usable
    val withBitrate = pool.filter { it.averageBitrate > 0 }
    if (withBitrate.isEmpty()) return pool.first()
    return withBitrate.minByOrNull { kotlin.math.abs(it.averageBitrate - 128000) } ?: pool.first()
}

private suspend fun resolvePick(item: SongResult, mode: DownloadMode, alternate: Boolean = false): StreamPick {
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
    if (item.kind == "peertube") {
        val media = peertubeDirect(item.url)
        return StreamPick(media.url, media.ext, media.mime, item.title, item.uploader, null, media.note)
    }
    if (item.kind == "archive") {
        val media = archiveDirect(item.url)
        return StreamPick(media.url, media.ext, media.mime, item.title, item.uploader, null, media.note)
    }
    resolveAddonMedia(item)?.let { media ->
        return StreamPick(media.url, media.ext, media.mime, item.title, item.uploader, null, media.note)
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
    val stream = (if (alternate) pickAlternateAudio(info.audioStreams) else pickAudio(info.audioStreams))
        ?: throw IOException("No audio stream found for this video")
    val suffix = stream.format?.suffix ?: "m4a"
    val mime = stream.format?.mimeType ?: "audio/mp4"
    return StreamPick(stream.content, suffix, mime, title, artist, cover, null)
}

private fun pickThumbnailUrl(info: StreamInfo): String? {
    val list = info.thumbnails.orEmpty().filter { it.url.isNotBlank() }
    if (list.isEmpty()) return null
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
    source: File,
    subfolder: String? = null
): SavedFile {
    val sourceSize = source.length()
    if (!folderUri.isNullOrBlank()) {
        val tree = DocumentFile.fromTreeUri(context, Uri.parse(folderUri))
            ?: throw IOException("The chosen folder is not available")
        if (!tree.canWrite()) throw IOException("No write access to the chosen folder")
        var dest = tree
        if (!subfolder.isNullOrBlank()) {
            val existing = dest.findFile(subfolder)
            dest = if (existing != null && existing.isDirectory) {
                existing
            } else {
                dest.createDirectory(subfolder)
                    ?: throw IOException("Cannot create folder $subfolder")
            }
        }
        val finalName = chooseFreeName(dest, fileName, ext)
        val doc = dest.createFile(mime, finalName)
            ?: throw IOException("Cannot create the file in the chosen folder")
        val baseLabel = folderLabelFor(context, folderUri)
        val label = if (subfolder.isNullOrBlank()) baseLabel else "$baseLabel/$subfolder"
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
            put(
                MediaStore.Downloads.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + "/songgrab" + (if (subfolder.isNullOrBlank()) "" else "/" + subfolder)
            )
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
            "Downloads/songgrab/" + (if (subfolder.isNullOrBlank()) "" else "$subfolder/") + fileName,
            sourceSize
        )
    }

    val baseDir = File(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
        "songgrab"
    )
    val dir = if (subfolder.isNullOrBlank()) baseDir else File(baseDir, subfolder)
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
        "Downloads/songgrab/" + (if (subfolder.isNullOrBlank()) "" else "$subfolder/") + target.name,
        sourceSize
    )
}

internal fun subfolderFor(context: Context, source: String, artist: String): String? {
    val mode = prefsOf(context).getString("subfolder_mode", "off") ?: "off"
    return when (mode) {
        "source" -> sanitizeBaseName(source.ifBlank { "Other" })
        "artist" -> sanitizeBaseName(artist.ifBlank { "Unknown artist" })
        else -> null
    }
}

internal fun copyRefToTemp(context: Context, ref: String): File? {
    return try {
        val out = File(tempDir(context), "ref_" + System.currentTimeMillis() + ".bin")
        if (ref.startsWith("content://")) {
            val input = context.contentResolver.openInputStream(Uri.parse(ref)) ?: return null
            input.use { inp -> out.outputStream().use { o -> inp.copyTo(o) } }
        } else {
            val src = File(ref)
            if (!src.exists()) return null
            src.inputStream().use { inp -> out.outputStream().use { o -> inp.copyTo(o) } }
        }
        out
    } catch (_: Exception) {
        null
    }
}

/**
 * One tap after saving a video: take the saved file, pull the audio out as a
 * 128 kbps mp3 and save it next to the original. Returns the new saved file.
 */
suspend fun convertSavedToAudio(context: Context, entry: QueueEntry, folderUri: String?): SavedFile {
    val ref = entry.ref ?: throw IOException("No saved file to convert")
    val src = copyRefToTemp(context, ref) ?: throw IOException("Cannot read the saved file")
    val out = File(tempDir(context), "conv_" + System.currentTimeMillis() + ".mp3")
    val err = convertToMp3(src, out)
    if (err != null || !out.exists() || out.length() < 1024) {
        if (out.exists()) out.delete()
        src.delete()
        throw IOException(err ?: "mp3 conversion returned nothing")
    }
    val title = entry.song.title.ifBlank { "audio" }
    embedTags(out, title, entry.song.uploader, null)
    val sourceName = entry.song.source.ifBlank { sourceLabelForUrl(entry.song.url) }.ifBlank { "Other" }
    val template = prefsOf(context).getString("filename_template", "{title} - {artist}") ?: "{title} - {artist}"
    val autoName = applyFilenameTemplate(template, title, entry.song.uploader, sourceName, entry.song.duration)
    val base = sanitizeBaseName(entry.customName?.takeIf { it.isNotBlank() } ?: autoName)
    val name = "$base.mp3"
    val sub = subfolderFor(context, sourceName, entry.song.uploader)
    val saved = saveToDestination(context, folderUri, name, "mp3", "audio/mpeg", out, sub)
    try {
        out.delete()
        src.delete()
    } catch (_: Exception) {
    }
    return saved.copy(note = "mp3 made from video")
}
