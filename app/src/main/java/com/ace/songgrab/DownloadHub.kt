package com.ace.songgrab

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Job
import org.json.JSONArray
import org.json.JSONObject

/**
 * The one in-process download queue. The foreground DownloadService works on it,
 * the UI reads it. All mutations happen on the main thread (service worker runs
 * on Dispatchers.Main.immediate and switches to IO for the blocking download).
 * The queue is mirrored to SharedPreferences so an app restart can pick the
 * interrupted downloads back up.
 */
object DownloadHub {
    val queue = mutableStateListOf<QueueEntry>()
    val controls = mutableStateMapOf<String, DownloadControl>()
    val jobs = mutableStateMapOf<String, Job>()
    var workerRunning: Boolean = false
    var serviceAlive: Boolean = false
    var history: List<HistoryEntry> by mutableStateOf(emptyList())
    private var appContext: Context? = null
    private var restored: Boolean = false

    fun bind(context: Context) {
        val app = context.applicationContext
        appContext = app
        val prefs = prefsOf(app)
        history = loadHistoryList(prefs)
        if (!restored) {
            restored = true
            restoreQueue(app, prefs)
        }
    }

    fun entryKey(item: SongResult, mode: DownloadMode): String {
        return mode.name.lowercase() + "|" + item.url
    }

    fun update(key: String, change: (QueueEntry) -> QueueEntry) {
        val index = queue.indexOfFirst { it.key == key }
        if (index >= 0) {
            queue[index] = change(queue[index])
            persist()
        }
    }

    fun statusFor(url: String): QueueStatus? {
        return queue.lastOrNull { it.song.url == url && it.status != QueueStatus.CANCELLED }?.status
    }

    fun currentDownloading(): QueueEntry? {
        return queue.firstOrNull { it.status == QueueStatus.DOWNLOADING }
    }

    fun enqueue(context: Context, item: SongResult, mode: DownloadMode) {
        enqueueMany(context, listOf(item), mode)
    }

    fun enqueueMany(context: Context, items: List<SongResult>, mode: DownloadMode) {
        var added = false
        for (item in items) {
            val key = entryKey(item, mode)
            val existing = queue.firstOrNull { it.key == key }
            if (existing != null &&
                existing.status != QueueStatus.CANCELLED &&
                existing.status != QueueStatus.FAILED &&
                existing.status != QueueStatus.DONE
            ) {
                continue
            }
            if (existing != null) queue.remove(existing)
            queue.add(QueueEntry(key = key, song = item, mode = mode))
            added = true
        }
        if (added) {
            persist()
            DownloadService.start(context)
        }
    }

    fun enqueueCustom(
        context: Context,
        item: SongResult,
        mode: DownloadMode,
        customName: String?,
        clipStart: Int,
        clipEnd: Int
    ) {
        val key = entryKey(item, mode)
        val existing = queue.firstOrNull { it.key == key }
        if (existing != null &&
            existing.status != QueueStatus.CANCELLED &&
            existing.status != QueueStatus.FAILED &&
            existing.status != QueueStatus.DONE
        ) {
            return
        }
        if (existing != null) queue.remove(existing)
        queue.add(
            QueueEntry(
                key = key,
                song = item,
                mode = mode,
                customName = customName?.takeIf { it.isNotBlank() },
                clipStartSec = clipStart.coerceAtLeast(0),
                clipEndSec = clipEnd.coerceAtLeast(0)
            )
        )
        persist()
        DownloadService.start(context)
    }

    fun pause(key: String) {
        controls[key]?.pauseRequested = true
    }

    fun resume(context: Context, key: String) {
        update(key) { it.copy(status = QueueStatus.QUEUED, message = "Queued", progress = 0f) }
        DownloadService.start(context)
    }

    fun resumeAll(context: Context) {
        var changed = false
        for (i in queue.indices) {
            val e = queue[i]
            if (e.status == QueueStatus.PAUSED || e.status == QueueStatus.FAILED) {
                queue[i] = e.copy(status = QueueStatus.QUEUED, message = "Queued")
                changed = true
            }
        }
        if (changed) {
            persist()
            DownloadService.start(context)
        }
    }

    fun retry(context: Context, key: String) {
        update(key) {
            it.copy(
                status = QueueStatus.QUEUED,
                message = "Queued",
                progress = 0f,
                ref = null,
                name = null,
                path = null,
                suffix = null,
                bytes = 0L
            )
        }
        DownloadService.start(context)
    }

    fun cancel(context: Context, entry: QueueEntry) {
        when (entry.status) {
            QueueStatus.QUEUED -> {
                queue.removeAll { it.key == entry.key }
                persist()
                DownloadService.refresh(context)
            }
            QueueStatus.DOWNLOADING -> jobs[entry.key]?.cancel()
            QueueStatus.PAUSED -> {
                entry.ref?.let { deleteRef(context, it) }
                queue.removeAll { it.key == entry.key }
                persist()
                DownloadService.refresh(context)
            }
            else -> {
                queue.removeAll { it.key == entry.key }
                persist()
            }
        }
    }

    fun renameQueued(key: String, name: String) {
        update(key) { it.copy(customName = name.trim().takeIf { n -> n.isNotEmpty() }) }
    }

    fun clearFinished() {
        queue.removeAll {
            it.status == QueueStatus.DONE || it.status == QueueStatus.FAILED || it.status == QueueStatus.CANCELLED
        }
        persist()
    }

    fun move(key: String, delta: Int) {
        val i = queue.indexOfFirst { it.key == key }
        val j = i + delta
        if (i < 0 || j < 0 || j >= queue.size) return
        val a = queue[i]
        queue[i] = queue[j]
        queue[j] = a
        persist()
    }

    fun finish(context: Context, entry: QueueEntry, saved: SavedFile) {
        val message = if (saved.note.isNullOrBlank()) "Saved" else "Saved · ${saved.note}"
        update(entry.key) {
            it.copy(
                status = QueueStatus.DONE,
                progress = 1f,
                message = message,
                ref = saved.ref,
                name = saved.name,
                path = saved.path,
                bytes = saved.size
            )
        }
        val prefs = prefsOf(context)
        val item = HistoryEntry(
            title = entry.song.title,
            path = saved.path,
            ref = saved.ref,
            date = System.currentTimeMillis(),
            size = saved.size,
            url = entry.song.url,
            source = entry.song.source.ifBlank { sourceLabelForUrl(entry.song.url) },
            uploader = entry.song.uploader
        )
        history = (listOf(item) + history).take(200)
        saveHistoryList(prefs, history)
        persist()
    }

    fun persist() {
        val context = appContext ?: return
        try {
            val arr = JSONArray()
            for (entry in queue) {
                if (entry.status == QueueStatus.CANCELLED) continue
                arr.put(entryToJson(entry))
            }
            prefsOf(context).edit().putString("queue_json", arr.toString()).apply()
        } catch (_: Exception) {
        }
    }

    private fun restoreQueue(context: Context, prefs: android.content.SharedPreferences) {
        val raw = prefs.getString("queue_json", null) ?: return
        val restoredEntries = ArrayList<QueueEntry>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val entry = entryFromJson(obj)
                val fixed = when (entry.status) {
                    // 2.7: a queue that was mid-download when the process died is picked back up
                    // automatically instead of waiting for a tap.
                    QueueStatus.DOWNLOADING -> entry.copy(
                        status = QueueStatus.QUEUED,
                        message = "Resuming after restart…"
                    )
                    QueueStatus.QUEUED -> entry.copy(message = "Queued")
                    else -> entry
                }
                restoredEntries.add(fixed)
            }
        } catch (_: Exception) {
            return
        }
        if (restoredEntries.isEmpty()) return
        queue.clear()
        queue.addAll(restoredEntries)
        if (queue.any { it.status == QueueStatus.QUEUED }) {
            DownloadService.start(context)
        }
    }

    private fun entryToJson(e: QueueEntry): JSONObject = JSONObject().apply {
        put("key", e.key)
        put("song", songToJson(e.song))
        put("mode", e.mode.name)
        put("status", e.status.name)
        put("progress", e.progress.toDouble())
        put("message", e.message ?: "")
        put("ref", e.ref ?: "")
        put("name", e.name ?: "")
        put("path", e.path ?: "")
        put("suffix", e.suffix ?: "")
        put("bytes", e.bytes)
        put("customName", e.customName ?: "")
        put("clipStartSec", e.clipStartSec)
        put("clipEndSec", e.clipEndSec)
        put("addedAt", e.addedAt)
    }

    private fun entryFromJson(o: JSONObject): QueueEntry {
        val songObj = o.optJSONObject("song") ?: JSONObject()
        val mode = try {
            DownloadMode.valueOf(o.optString("mode", "AUDIO"))
        } catch (_: Exception) {
            DownloadMode.AUDIO
        }
        val status = try {
            QueueStatus.valueOf(o.optString("status", "PAUSED"))
        } catch (_: Exception) {
            QueueStatus.PAUSED
        }
        return QueueEntry(
            key = o.optString("key"),
            song = songFromJson(songObj),
            mode = mode,
            status = status,
            progress = o.optDouble("progress", 0.0).toFloat(),
            message = o.optString("message").takeIf { it.isNotBlank() },
            ref = o.optString("ref").takeIf { it.isNotBlank() },
            name = o.optString("name").takeIf { it.isNotBlank() },
            path = o.optString("path").takeIf { it.isNotBlank() },
            suffix = o.optString("suffix").takeIf { it.isNotBlank() },
            bytes = o.optLong("bytes", 0L),
            customName = o.optString("customName").takeIf { it.isNotBlank() },
            clipStartSec = o.optInt("clipStartSec", 0),
            clipEndSec = o.optInt("clipEndSec", 0),
            addedAt = o.optLong("addedAt", System.currentTimeMillis())
        )
    }
}
