package com.ace.songgrab

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Job

/**
 * The one in-process download queue. The foreground DownloadService works on it,
 * the UI reads it. All mutations happen on the main thread (service worker runs
 * on Dispatchers.Main.immediate and switches to IO for the blocking download).
 */
object DownloadHub {
    val queue = mutableStateListOf<QueueEntry>()
    val controls = mutableStateMapOf<String, DownloadControl>()
    val jobs = mutableStateMapOf<String, Job>()
    var workerRunning: Boolean = false
    var serviceAlive: Boolean = false
    var history: List<HistoryEntry> by mutableStateOf(emptyList())

    fun bind(context: Context) {
        val prefs = context.getSharedPreferences("songgrab", Context.MODE_PRIVATE)
        history = loadHistoryList(prefs)
    }

    fun entryKey(item: SongResult, mode: DownloadMode): String {
        return mode.name.lowercase() + "|" + item.url
    }

    fun update(key: String, change: (QueueEntry) -> QueueEntry) {
        val index = queue.indexOfFirst { it.key == key }
        if (index >= 0) queue[index] = change(queue[index])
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
                existing.status != QueueStatus.FAILED
            ) {
                continue
            }
            if (existing != null) queue.remove(existing)
            queue.add(QueueEntry(key = key, song = item, mode = mode))
            added = true
        }
        if (added) DownloadService.start(context)
    }

    fun pause(key: String) {
        controls[key]?.pauseRequested = true
    }

    fun resume(context: Context, key: String) {
        update(key) { it.copy(status = QueueStatus.QUEUED, message = "Queued", progress = 0f) }
        DownloadService.start(context)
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
                queue.remove(entry)
                DownloadService.refresh(context)
            }
            QueueStatus.DOWNLOADING -> jobs[entry.key]?.cancel()
            QueueStatus.PAUSED -> {
                entry.ref?.let { deleteRef(context, it) }
                queue.remove(entry)
                DownloadService.refresh(context)
            }
            else -> queue.remove(entry)
        }
    }

    fun move(key: String, delta: Int) {
        val i = queue.indexOfFirst { it.key == key }
        val j = i + delta
        if (i < 0 || j < 0 || j >= queue.size) return
        val a = queue[i]
        queue[i] = queue[j]
        queue[j] = a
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
        val prefs = context.getSharedPreferences("songgrab", Context.MODE_PRIVATE)
        val item = HistoryEntry(
            title = entry.song.title,
            path = saved.path,
            ref = saved.ref,
            date = System.currentTimeMillis(),
            size = saved.size
        )
        history = (listOf(item) + history).take(200)
        saveHistoryList(prefs, history)
    }
}
