package com.ace.songgrab

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

/**
 * 2.7: the batch downloader lives here instead of inside the screen, so a batch
 * (4 songs at a time, search + download + lyrics) keeps going after the app is
 * closed or the task is swiped away. The foreground DownloadService keeps the
 * process alive and shows the batch in its notification. The state is mirrored
 * to SharedPreferences after each change, so after a process death the service
 * picks the unfinished lines back up.
 */
object BatchJobs {
    val lines = mutableStateListOf<BatchLine>()
    var running by mutableStateOf(false)
        private set
    var statusMsg by mutableStateOf<String?>(null)
    var listText by mutableStateOf("")
    var folderUri: String? = null

    private var job: Job? = null
    private var appContext: Context? = null
    private var activeFolder: String? = null
    private var lastPersistAt = 0L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun bind(context: Context) {
        appContext = context.applicationContext
    }

    fun total(): Int = lines.size

    fun doneCount(): Int = lines.count { it.status == BatchStatus.DONE }

    fun failedCount(): Int = lines.count { it.status == BatchStatus.FAILED || it.status == BatchStatus.SKIPPED }

    fun activeCount(): Int = lines.count {
        it.status == BatchStatus.WAITING || it.status == BatchStatus.SEARCHING || it.status == BatchStatus.DOWNLOADING
    }

    fun currentLine(): BatchLine? {
        return lines.firstOrNull { it.status == BatchStatus.DOWNLOADING }
            ?: lines.firstOrNull { it.status == BatchStatus.SEARCHING }
            ?: lines.firstOrNull { it.status == BatchStatus.WAITING }
    }

    fun activePosition(): Int {
        val total = lines.size.coerceAtLeast(1)
        val activeIdx = lines.indexOfFirst {
            it.status == BatchStatus.DOWNLOADING || it.status == BatchStatus.SEARCHING
        }
        if (activeIdx >= 0) return (activeIdx + 1).coerceAtMost(total)
        val finished = lines.count {
            it.status == BatchStatus.DONE || it.status == BatchStatus.FAILED || it.status == BatchStatus.SKIPPED
        }
        return (finished + 1).coerceIn(1, total)
    }

    fun overallProgress(): Float {
        if (lines.isEmpty()) return 0f
        val finished = lines.count {
            it.status == BatchStatus.DONE || it.status == BatchStatus.FAILED || it.status == BatchStatus.SKIPPED
        }.toFloat()
        val partial = lines.filter { it.status == BatchStatus.DOWNLOADING }
            .sumOf { it.progress.toDouble().coerceIn(0.0, 1.0) }
            .toFloat()
        return ((finished + partial) / lines.size).coerceIn(0f, 1f)
    }

    fun updateLine(index: Int, change: (BatchLine) -> BatchLine) {
        if (index in lines.indices) {
            lines[index] = change(lines[index])
            persist(force = false)
        }
    }

    fun seed(context: Context, text: String) {
        bind(context)
        val prefs = prefsOf(context)
        val parsed = parseBatchLines(text)
        val doneSet = prefs.getStringSet("batch_done_lines", emptySet())?.toSet() ?: emptySet()
        lines.clear()
        for (raw in parsed) {
            if (raw.lowercase() in doneSet) {
                lines.add(BatchLine(raw, BatchStatus.DONE, note = "done before"))
            } else {
                lines.add(BatchLine(raw))
            }
        }
        listText = text
        statusMsg = null
    }

    fun start(context: Context, text: String, folderUri: String?) {
        if (running) return
        bind(context)
        val parsed = parseBatchLines(text)
        if (parsed.isEmpty()) {
            statusMsg = "One song per line: Artist - Title"
            return
        }
        val existing = lines.joinToString("\n") { it.line }
        if (lines.isEmpty() || existing != parsed.joinToString("\n")) {
            seed(context, text)
        } else {
            for (i in lines.indices) {
                if (lines[i].status == BatchStatus.SKIPPED) {
                    lines[i] = BatchLine(lines[i].line)
                }
            }
        }
        activeFolder = folderUri
        listText = text
        this.folderUri = folderUri
        statusMsg = null
        running = true
        persist(force = true)
        DownloadService.start(context)
        launchWorkers(context.applicationContext)
    }

    private fun launchWorkers(context: Context) {
        val prefs = prefsOf(context)
        val enabled = loadEnabledSources(prefs)
        job = scope.launch {
            try {
                val indices = lines.indices.filter { lines[it].status == BatchStatus.WAITING }
                val cursor = AtomicInteger(0)
                val workerCount = minOf(4, indices.size.coerceAtLeast(1))
                val workers = List(workerCount) {
                    launch {
                        while (running) {
                            val pos = cursor.getAndIncrement()
                            if (pos >= indices.size) break
                            val idx = indices[pos]
                            val rawLine = lines.getOrNull(idx)?.line ?: continue
                            updateLine(idx) { it.copy(status = BatchStatus.SEARCHING, note = "searching…") }
                            val candidates = try {
                                findBatchCandidates(context, rawLine, enabled)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                emptyList()
                            }
                            if (!running) break
                            if (candidates.isEmpty()) {
                                updateLine(idx) { it.copy(status = BatchStatus.FAILED, note = "no match") }
                                persist(force = true)
                                continue
                            }
                            var chosen: SongResult? = null
                            var savedFile: SavedFile? = null
                            var chosenEntry: QueueEntry? = null
                            var blockedTries = 0
                            var lastFailure = "no source worked"
                            for ((candIndex, cand) in candidates.withIndex()) {
                                if (!running) break
                                val firstTry = candIndex == 0
                                updateLine(idx) {
                                    it.copy(
                                        status = BatchStatus.DOWNLOADING,
                                        note = if (firstTry) cand.title else "blocked source, trying next · " + cand.title,
                                        songTitle = cand.title,
                                        progress = 0f
                                    )
                                }
                                persist(force = true)
                                val entry = QueueEntry(
                                    key = DownloadHub.entryKey(cand, DownloadMode.AUDIO),
                                    song = cand,
                                    mode = DownloadMode.AUDIO
                                )
                                val control = DownloadControl()
                                val saved = try {
                                    withContext(Dispatchers.IO) {
                                        downloadItem(context, entry, activeFolder, null, control) { pct, msg ->
                                            withContext(Dispatchers.Main) {
                                                updateLine(idx) {
                                                    it.copy(
                                                        progress = pct.coerceIn(0f, 1f),
                                                        note = if (firstTry) (msg ?: cand.title)
                                                        else "blocked source, trying next · " + (msg ?: cand.title)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    if (isBlockedSourceError(e)) {
                                        blockedTries++
                                        lastFailure = "source blocked"
                                        updateLine(idx) {
                                            it.copy(
                                                status = BatchStatus.SEARCHING,
                                                note = "blocked source, trying next",
                                                progress = 0f
                                            )
                                        }
                                    } else {
                                        lastFailure = e.message ?: e.javaClass.simpleName
                                        updateLine(idx) {
                                            it.copy(
                                                status = BatchStatus.SEARCHING,
                                                note = "failed: $lastFailure · trying next source",
                                                progress = 0f
                                            )
                                        }
                                    }
                                    persist(force = true)
                                    null
                                }
                                if (saved != null) {
                                    chosen = cand
                                    savedFile = saved
                                    chosenEntry = entry
                                    break
                                }
                            }
                            if (!running) break
                            val pick = chosen
                            val saved = savedFile
                            val usedEntry = chosenEntry
                            if (pick == null || saved == null || usedEntry == null) {
                                val note = if (blockedTries > 0) "failed: source blocked" else "failed: $lastFailure"
                                updateLine(idx) {
                                    it.copy(status = BatchStatus.FAILED, progress = 0f, note = note)
                                }
                                persist(force = true)
                                continue
                            }
                            try {
                                DownloadHub.finish(context, usedEntry, saved)
                                markBatchDone(prefs, rawLine)
                                val full = saved.size >= 80_000
                                updateLine(idx) {
                                    it.copy(
                                        status = BatchStatus.DONE,
                                        progress = 1f,
                                        note = if (full) {
                                            "saved · ${formatByteSize(saved.size)}"
                                        } else {
                                            "saved but small (${formatByteSize(saved.size)})"
                                        },
                                        lyricsState = "finding lyrics…"
                                    )
                                }
                                persist(force = true)
                                launch {
                                    val lyricNote = try {
                                        lyricsForDownloaded(context, activeFolder, pick, saved.name)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        "no lyrics found for this song"
                                    }
                                    updateLine(idx) { it.copy(lyricsState = lyricNote) }
                                    persist(force = true)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                updateLine(idx) {
                                    it.copy(
                                        status = BatchStatus.FAILED,
                                        note = "failed: ${e.message ?: e.javaClass.simpleName}"
                                    )
                                }
                                persist(force = true)
                            }
                        }
                    }
                }
                workers.joinAll()
            } finally {
                running = false
                persist(force = true)
                DownloadService.refresh(context)
            }
        }
    }

    fun retryFailed(context: Context) {
        if (running) return
        bind(context)
        var any = false
        for (i in lines.indices) {
            if (lines[i].status == BatchStatus.FAILED) {
                lines[i] = BatchLine(lines[i].line)
                any = true
            }
        }
        if (!any) return
        if (activeFolder == null) activeFolder = folderUri
        statusMsg = null
        running = true
        persist(force = true)
        DownloadService.start(context)
        launchWorkers(context.applicationContext)
    }

    fun stop(context: Context) {
        bind(context)
        val hadWork = running || lines.any {
            it.status == BatchStatus.WAITING ||
                it.status == BatchStatus.SEARCHING ||
                it.status == BatchStatus.DOWNLOADING
        }
        running = false
        job?.cancel()
        job = null
        for (i in lines.indices) {
            val st = lines[i].status
            if (st == BatchStatus.DONE || st == BatchStatus.FAILED || st == BatchStatus.SKIPPED) continue
            lines[i] = lines[i].copy(status = BatchStatus.SKIPPED, note = "stopped")
        }
        if (hadWork) {
            persist(force = true)
            DownloadService.refresh(context)
        }
    }

    fun persist(force: Boolean = false) {
        val ctx = appContext ?: return
        val now = System.currentTimeMillis()
        if (!force && now - lastPersistAt < 900L) return
        lastPersistAt = now
        try {
            val arr = JSONArray()
            for (l in lines) {
                arr.put(
                    JSONObject().apply {
                        put("line", l.line)
                        put("status", l.status.name)
                        put("note", l.note ?: "")
                        put("progress", l.progress.toDouble())
                        put("songTitle", l.songTitle ?: "")
                        put("lyricsState", l.lyricsState ?: "")
                    }
                )
            }
            prefsOf(ctx).edit()
                .putString("batch_state_json", arr.toString())
                .putString("batch_state_text", listText)
                .putString("batch_state_folder", folderUri ?: "")
                .putBoolean("batch_state_running", running)
                .apply()
        } catch (_: Exception) {
        }
    }

    /** Called by the service after a process restart. Resumes unfinished lines when a batch was running. */
    fun restoreIfNeeded(context: Context): Boolean {
        bind(context)
        if (running) return true
        val prefs = prefsOf(context)
        if (!prefs.getBoolean("batch_state_running", false)) return false
        val raw = prefs.getString("batch_state_json", null) ?: return false
        val restored = ArrayList<BatchLine>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val st = try {
                    BatchStatus.valueOf(o.optString("status", "WAITING"))
                } catch (_: Exception) {
                    BatchStatus.WAITING
                }
                val fixed = when (st) {
                    BatchStatus.DOWNLOADING, BatchStatus.SEARCHING -> BatchLine(
                        line = o.optString("line"),
                        status = BatchStatus.WAITING,
                        note = "resuming…"
                    )
                    else -> BatchLine(
                        line = o.optString("line"),
                        status = st,
                        note = o.optString("note").takeIf { it.isNotBlank() },
                        progress = o.optDouble("progress", 0.0).toFloat(),
                        songTitle = o.optString("songTitle").takeIf { it.isNotBlank() },
                        lyricsState = o.optString("lyricsState").takeIf { it.isNotBlank() }
                    )
                }
                restored.add(fixed)
            }
        } catch (_: Exception) {
            return false
        }
        if (restored.isEmpty() || restored.none { it.status == BatchStatus.WAITING }) {
            prefs.edit().putBoolean("batch_state_running", false).apply()
            return false
        }
        lines.clear()
        lines.addAll(restored)
        listText = prefs.getString("batch_state_text", "") ?: ""
        folderUri = prefs.getString("batch_state_folder", null)?.takeIf { it.isNotBlank() }
        activeFolder = folderUri
        statusMsg = null
        running = true
        launchWorkers(context.applicationContext)
        DownloadService.start(context.applicationContext)
        return true
    }
}
