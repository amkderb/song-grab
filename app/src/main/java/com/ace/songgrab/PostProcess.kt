package com.ace.songgrab

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.IOException

/**
 * Background finishing for an audio download: mp3 conversion (m4a/mp4/aac),
 * title/artist tags and album art, then the finished file replaces the early
 * one in Downloads and in history. The queue already showed 100% and DONE
 * before this starts, so the UI never waits on it.
 */
internal suspend fun finishAudioDownload(
    context: Context,
    entry: QueueEntry,
    saved: SavedFile,
    folderUri: String?,
    coverUrl: String?,
    sourceName: String,
    base: String
) {
    val src = copyRefToTemp(context, saved.ref) ?: return
    var work = src
    var ext = saved.name.substringAfterLast('.', "m4a").lowercase()
    var mime = mimeForExt(ext)
    if (ext == "m4a" || ext == "mp4" || ext == "aac") {
        val mp3 = File(tempDir(context), "post_" + System.currentTimeMillis() + ".mp3")
        val err = convertToMp3(src, mp3)
        if (err == null && mp3.exists() && mp3.length() > 1024) {
            work = mp3
            ext = "mp3"
            mime = "audio/mpeg"
        } else if (mp3.exists()) {
            mp3.delete()
        }
    }
    val title = entry.song.title.ifBlank { "audio" }
    val artist = entry.song.uploader
    val cover = fetchThumbBytes(coverUrl)
    embedTags(work, title, artist, cover)
    val fileBase = sanitizeBaseName(base)
    val fileName = "$fileBase.$ext"
    val sub = subfolderFor(context, sourceName, artist)
    val newSaved = try {
        saveFinishedToDestination(context, folderUri, fileName, ext, mime, work, sub)
    } catch (_: Exception) {
        try {
            work.delete()
        } catch (_: Exception) {
        }
        return
    }
    try {
        work.delete()
    } catch (_: Exception) {
    }
    if (newSaved.ref != saved.ref) {
        deleteRef(context, saved.ref)
    }
    val prefs = context.getSharedPreferences("songgrab", Context.MODE_PRIVATE)
    val updated = loadHistoryList(prefs).map { h ->
        if (h.ref == saved.ref) {
            HistoryEntry(
                title = h.title,
                path = newSaved.path,
                ref = newSaved.ref,
                date = h.date,
                size = newSaved.size,
                url = h.url,
                source = h.source,
                uploader = h.uploader
            )
        } else {
            h
        }
    }
    saveHistoryList(prefs, updated)
    DownloadHub.history = updated
    DownloadHub.update(entry.key) {
        it.copy(name = newSaved.name, path = newSaved.path, ref = newSaved.ref)
    }
}

private fun saveFinishedToDestination(
    context: Context,
    folderUri: String?,
    fileName: String,
    ext: String,
    mime: String,
    source: File,
    subfolder: String?
): SavedFile {
    val sourceSize = source.length()
    if (!folderUri.isNullOrBlank()) {
        val tree = DocumentFile.fromTreeUri(context, Uri.parse(folderUri))
            ?: throw IOException("The chosen folder is not available")
        var dest = tree
        if (!subfolder.isNullOrBlank()) {
            val existing = dest.findFile(subfolder)
            dest = if (existing != null && existing.isDirectory) {
                existing
            } else {
                dest.createDirectory(subfolder) ?: throw IOException("Cannot create folder $subfolder")
            }
        }
        val finalName = chooseFreeName(dest, fileName, ext)
        val doc = dest.createFile(mime, finalName) ?: throw IOException("Cannot create the file")
        val baseLabel = folderLabelFor(context, folderUri)
        val label = if (subfolder.isNullOrBlank()) baseLabel else "$baseLabel/$subfolder"
        val out = context.contentResolver.openOutputStream(doc.uri, "wt") ?: throw IOException("Cannot open the file")
        out.use { output ->
            source.inputStream().use { input -> input.copyTo(output) }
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
        val out = resolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open the file")
        out.use { output ->
            source.inputStream().use { input -> input.copyTo(output) }
        }
        val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
        resolver.update(uri, done, null, null)
        return SavedFile(
            fileName,
            uri.toString(),
            "Downloads/songgrab/" + (if (subfolder.isNullOrBlank()) "" else "$subfolder/") + fileName,
            sourceSize
        )
    }
    val baseDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "songgrab")
    val dir = if (subfolder.isNullOrBlank()) baseDir else File(baseDir, subfolder)
    if (!dir.exists() && !dir.mkdirs()) throw IOException("Cannot create Downloads/songgrab")
    var target = File(dir, fileName)
    if (target.exists()) {
        val stem = fileName.removeSuffix(".$ext")
        var i = 2
        while (target.exists()) {
            target = File(dir, "$stem ($i).$ext")
            i++
        }
    }
    target.outputStream().use { output ->
        source.inputStream().use { input -> input.copyTo(output) }
    }
    MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(mime), null)
    return SavedFile(
        target.name,
        target.absolutePath,
        "Downloads/songgrab/" + (if (subfolder.isNullOrBlank()) "" else "$subfolder/") + target.name,
        sourceSize
    )
}
