package com.ace.songgrab

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Foreground service that runs the download queue and the batch download so
 * downloads keep going when the app is closed, backgrounded or swiped away.
 *
 * Notification (2.7):
 *  - while downloading: "Downloading X of Y · <title>" with a determinate bar,
 *    the running MB/%, the overall batch progress and a STOP action
 *  - when paused: Resume / STOP
 *  - when everything finishes: a separate "Downloads complete" summary with how
 *    many saved and how many failed
 *
 * It holds a Wi-Fi lock and a partial wake lock while work is active, retries a
 * download that failed on a network error (resuming from the bytes it already
 * has), and after the process is killed the queue and the batch are picked back
 * up when the service restarts.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var foregroundStarted = false
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var batchWatcher: Job? = null
    private val retries = HashMap<String, Int>()
    private var runDone = 0
    private var runFailed = 0

    override fun onCreate() {
        super.onCreate()
        DownloadHub.bind(applicationContext)
        BatchJobs.bind(applicationContext)
        DownloadHub.serviceAlive = true
        createChannel()
        registerNetworkWatch()
        try {
            if (BatchJobs.restoreIfNeeded(applicationContext)) {
                ensureBatchWatcher()
            }
        } catch (_: Exception) {
        }
    }

    private fun registerNetworkWatch() {
        try {
            val cm = getSystemService(ConnectivityManager::class.java)
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    onNetworkState(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
                }

                override fun onLost(network: Network) {
                    onNetworkState(false)
                }
            }
            cm.registerDefaultNetworkCallback(cb)
            netCallback = cb
        } catch (_: Exception) {
        }
    }

    private fun onNetworkState(onWifi: Boolean) {
        val prefs = getSharedPreferences("songgrab", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("wifi_only", false)) return
        if (onWifi) {
            var any = false
            for (i in DownloadHub.queue.indices) {
                val e = DownloadHub.queue[i]
                if (e.status == QueueStatus.PAUSED && e.message?.contains("Wi-Fi", ignoreCase = true) == true) {
                    DownloadHub.queue[i] = e.copy(status = QueueStatus.QUEUED, message = "Queued")
                    any = true
                }
            }
            if (any) {
                DownloadHub.persist()
                DownloadService.start(applicationContext)
            }
        } else {
            val current = DownloadHub.currentDownloading()
            if (current != null) {
                DownloadHub.update(current.key) { it.copy(message = "Paused: waiting for Wi-Fi") }
                DownloadHub.controls[current.key]?.pauseRequested = true
            }
        }
    }

    private fun acquireLocks() {
        try {
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                @Suppress("DEPRECATION")
                wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "sonar:downloads")
                wifiLock?.setReferenceCounted(false)
            }
            val wl = wifiLock
            if (wl != null && !wl.isHeld) wl.acquire()
        } catch (_: Exception) {
        }
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sonar:downloads")
                wakeLock?.setReferenceCounted(false)
            }
            val kl = wakeLock
            if (kl != null) kl.acquire(45 * 60 * 1000L)
        } catch (_: Exception) {
        }
    }

    private fun releaseLocks() {
        try {
            val wl = wifiLock
            if (wl != null && wl.isHeld) wl.release()
        } catch (_: Exception) {
        }
        try {
            val kl = wakeLock
            if (kl != null && kl.isHeld) kl.release()
        } catch (_: Exception) {
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 2.7: swiping the task away does not stop the download service.
        super.onTaskRemoved(rootIntent)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        when (action) {
            ACTION_PAUSE -> DownloadHub.currentDownloading()?.let { DownloadHub.pause(it.key) }
            ACTION_RESUME -> {
                val paused = DownloadHub.queue.lastOrNull { it.status == QueueStatus.PAUSED }
                if (paused != null) DownloadHub.resume(applicationContext, paused.key)
            }
            ACTION_CANCEL -> {
                val current = DownloadHub.currentDownloading()
                val paused = DownloadHub.queue.lastOrNull { it.status == QueueStatus.PAUSED }
                val target = current ?: paused
                if (target != null) DownloadHub.cancel(applicationContext, target)
            }
            ACTION_STOP, ACTION_CANCEL_ALL -> {
                val snapshot = DownloadHub.queue.toList()
                for (entry in snapshot) {
                    if (entry.status == QueueStatus.QUEUED ||
                        entry.status == QueueStatus.DOWNLOADING ||
                        entry.status == QueueStatus.PAUSED
                    ) {
                        DownloadHub.cancel(applicationContext, entry)
                    }
                }
                BatchJobs.stop(applicationContext)
            }
            else -> {}
        }
        startForegroundNow()
        acquireLocks()
        if (BatchJobs.running) ensureBatchWatcher()
        ensureWorker()
        updateNotification()
        maybeStopIfIdle()
        return START_STICKY
    }

    override fun onDestroy() {
        try {
            netCallback?.let { cb ->
                val cm = getSystemService(ConnectivityManager::class.java)
                cm.unregisterNetworkCallback(cb)
            }
        } catch (_: Exception) {
        }
        releaseLocks()
        scope.cancel()
        foregroundStarted = false
        DownloadHub.serviceAlive = false
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Downloads",
                    NotificationManager.IMPORTANCE_LOW
                )
                channel.description = "Download progress and controls"
                channel.setShowBadge(false)
                manager.createNotificationChannel(channel)
            }
            if (manager.getNotificationChannel(CHANNEL_DONE) == null) {
                val done = NotificationChannel(
                    CHANNEL_DONE,
                    "Download finished",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
                done.description = "A summary when the downloads finish"
                manager.createNotificationChannel(done)
            }
        }
    }

    private fun startForegroundNow() {
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            foregroundStarted = true
        } catch (e: Exception) {
            try {
                startForeground(NOTIFICATION_ID, notification)
                foregroundStarted = true
            } catch (_: Exception) {
            }
        }
    }

    private fun ensureWorker() {
        if (DownloadHub.workerRunning) return
        DownloadHub.workerRunning = true
        scope.launch {
            try {
                while (true) {
                    val next = DownloadHub.queue.firstOrNull { it.status == QueueStatus.QUEUED }
                        ?: break
                    processOne(next)
                }
            } finally {
                DownloadHub.workerRunning = false
                val more = DownloadHub.queue.any { it.status == QueueStatus.QUEUED }
                val paused = DownloadHub.queue.any { it.status == QueueStatus.PAUSED }
                if (more) {
                    ensureWorker()
                } else if (paused) {
                    if (runDone + runFailed > 0) {
                        postCompletion(runDone, runFailed, DownloadHub.queue.count { it.status == QueueStatus.PAUSED })
                        runDone = 0
                        runFailed = 0
                    }
                    updateNotification()
                    if (BatchJobs.running) ensureBatchWatcher()
                } else if (BatchJobs.running) {
                    updateNotification()
                    ensureBatchWatcher()
                } else {
                    if (runDone + runFailed > 0) {
                        postCompletion(runDone, runFailed, 0)
                        runDone = 0
                        runFailed = 0
                    }
                    releaseLocks()
                    stopForegroundCompat()
                    stopSelf()
                }
            }
        }
    }

    private fun ensureBatchWatcher() {
        if (batchWatcher?.isActive == true) return
        acquireLocks()
        batchWatcher = scope.launch {
            try {
                while (BatchJobs.running) {
                    acquireLocks()
                    updateNotification()
                    delay(400)
                }
            } finally {
                updateNotification()
                val done = BatchJobs.doneCount()
                val failed = BatchJobs.failedCount()
                val stopped = BatchJobs.lines.count { it.status == BatchStatus.SKIPPED }
                if (done + failed + stopped > 0) postCompletion(done, failed, stopped)
                val queueBusy = DownloadHub.queue.any {
                    it.status == QueueStatus.QUEUED ||
                        it.status == QueueStatus.DOWNLOADING ||
                        it.status == QueueStatus.PAUSED
                }
                if (!queueBusy && !DownloadHub.workerRunning) {
                    releaseLocks()
                    stopForegroundCompat()
                    stopSelf()
                }
            }
        }
    }

    private fun maybeStopIfIdle() {
        if (DownloadHub.workerRunning || BatchJobs.running) return
        val busy = DownloadHub.queue.any {
            it.status == QueueStatus.QUEUED ||
                it.status == QueueStatus.DOWNLOADING ||
                it.status == QueueStatus.PAUSED
        }
        if (!busy) {
            releaseLocks()
            stopForegroundCompat()
            stopSelf()
        }
    }

    private suspend fun processOne(next: QueueEntry) {
        val key = next.key
        val prefs = getSharedPreferences("songgrab", Context.MODE_PRIVATE)
        val wifiOnly = prefs.getBoolean("wifi_only", false)
        if (wifiOnly && !isOnWifi(this)) {
            DownloadHub.update(key) {
                it.copy(status = QueueStatus.QUEUED, message = "Waiting for Wi-Fi…")
            }
            updateNotification()
            while (wifiOnly && !isOnWifi(this)) {
                delay(2500)
                currentCoroutineContext().ensureActive()
                if (DownloadHub.queue.none { it.key == key && it.status == QueueStatus.QUEUED }) return
            }
            DownloadHub.update(key) { it.copy(message = "Wi-Fi is on, starting…") }
        }
        val preparing = if (next.mode == DownloadMode.VIDEO) "Preparing video…" else "Preparing…"
        DownloadHub.update(key) {
            it.copy(
                status = QueueStatus.DOWNLOADING,
                message = if (it.bytes > 0) "Resuming…" else preparing
            )
        }
        val targetFolder = prefs.getString("folder_uri", null)
        val resumeFrom = if (next.ref != null && next.bytes > 0) {
            PartialDownload(
                name = next.name ?: "",
                ref = next.ref,
                path = next.path ?: "",
                suffix = next.suffix ?: "m4a",
                bytes = next.bytes
            )
        } else {
            null
        }
        val control = DownloadControl()
        control.bytesDone = resumeFrom?.bytes ?: 0L
        DownloadHub.controls[key] = control
        updateNotification()
        val job = scope.launch {
            try {
                val saved = if (next.song.url.startsWith(TEST_URL_PREFIX)) {
                    runTestDownload(next, control)
                } else {
                    withContext(Dispatchers.IO) {
                        downloadItem(applicationContext, next, targetFolder, resumeFrom, control) { pct, msg ->
                            scope.launch {
                                val tempPath = tempFileFor(applicationContext, key).absolutePath
                                DownloadHub.update(key) {
                                    it.copy(
                                        progress = pct,
                                        message = msg,
                                        bytes = control.bytesDone,
                                        ref = it.ref ?: tempPath,
                                        suffix = it.suffix ?: "part"
                                    )
                                }
                                updateNotification()
                            }
                        }
                    }
                }
                DownloadHub.finish(applicationContext, next, saved)
                retries.remove(key)
                runDone++
            } catch (p: PauseException) {
                val partial = p.partial
                val wifiPaused = getSharedPreferences("songgrab", Context.MODE_PRIVATE)
                    .getBoolean("wifi_only", false) && !isOnWifi(this@DownloadService)
                DownloadHub.update(key) {
                    it.copy(
                        status = QueueStatus.PAUSED,
                        message = if (wifiPaused) "Paused: waiting for Wi-Fi" else "Paused",
                        ref = partial.ref,
                        name = partial.name,
                        path = partial.path,
                        suffix = partial.suffix,
                        bytes = partial.bytes
                    )
                }
            } catch (e: CancellationException) {
                val keep = next.ref
                if (next.bytes > 0 && keep != null) {
                    deleteRef(applicationContext, keep)
                } else {
                    val t = tempFileFor(applicationContext, key)
                    if (t.exists()) t.delete()
                }
                DownloadHub.queue.removeAll { it.key == key }
                DownloadHub.persist()
                throw e
            } catch (e: Exception) {
                val blocked = isBlockedSourceError(e)
                val msg = if (blocked) "source blocked" else (e.message ?: e.javaClass.simpleName)
                val attempt = retries[key] ?: 0
                if (attempt < MAX_RETRIES && looksTransient(e)) {
                    retries[key] = attempt + 1
                    val waitMs = 1800L * (attempt + 1)
                    DownloadHub.update(key) {
                        it.copy(status = QueueStatus.QUEUED, message = "Retrying in ${waitMs / 1000}s…")
                    }
                    recordLastError(applicationContext, "download retry ${attempt + 1}: $msg")
                    updateNotification()
                    delay(waitMs)
                    if (DownloadHub.queue.any { it.key == key && it.status == QueueStatus.QUEUED }) {
                        DownloadHub.update(key) { it.copy(message = "Retrying…") }
                    }
                } else {
                    DownloadHub.update(key) {
                        it.copy(status = QueueStatus.FAILED, message = "Failed: $msg")
                    }
                    runFailed++
                    recordLastError(applicationContext, "download failed: $msg")
                    val temp = tempFileFor(applicationContext, key)
                    if (temp.exists()) temp.delete()
                }
            }
        }
        DownloadHub.jobs[key] = job
        job.join()
        DownloadHub.jobs.remove(key)
        DownloadHub.controls.remove(key)
        updateNotification()
    }

    private fun looksTransient(e: Exception): Boolean {
        if (isBlockedSourceError(e)) return false
        val msg = (e.message ?: "").lowercase()
        if (msg.contains("http 400") || msg.contains("http 401") || msg.contains("http 403") ||
            msg.contains("http 404") || msg.contains("http 410") || msg.contains("no audio stream") ||
            msg.contains("no video stream")
        ) {
            return false
        }
        val name = e.javaClass.simpleName.lowercase()
        if (name.contains("unknownhost") || name.contains("socket") || name.contains("connect")) return true
        val keys = listOf(
            "unknownhost", "timeout", "timed out", "connection", "connect", "reset",
            "unable to resolve", "network", "eof", "broken pipe", "refused", "temporary",
            "try again", "offline", "closed", "unreachable", "host"
        )
        if (keys.any { msg.contains(it) }) return true
        return e is java.io.IOException && !msg.contains("http")
    }

    private suspend fun runTestDownload(entry: QueueEntry, control: DownloadControl): SavedFile {
        val key = entry.key
        val total = 3_000_000L
        val temp = tempFileFor(applicationContext, key)
        var done = if (temp.exists()) temp.length().coerceAtMost(total) else 0L
        if (!temp.exists()) temp.writeBytes(ByteArray(0))
        var lastPct = -1
        while (done < total) {
            delay(140)
            currentCoroutineContext().ensureActive()
            if (control.pauseRequested) {
                throw PauseException(
                    PartialDownload(
                        name = temp.name,
                        ref = temp.absolutePath,
                        path = "cache",
                        suffix = "part",
                        bytes = done
                    )
                )
            }
            val chunk = 120_000L + (done % 5) * 12_000L
            val step = chunk.coerceAtMost(total - done)
            temp.appendBytes(ByteArray(step.toInt().coerceAtMost(4096)))
            done += step
            control.bytesDone = done
            val pct = ((done * 100) / total).toInt()
            if (pct != lastPct) {
                lastPct = pct
                DownloadHub.update(key) {
                    it.copy(
                        progress = (done.toFloat() / total).coerceIn(0f, 1f),
                        message = "Test download · $pct%",
                        bytes = done
                    )
                }
                updateNotification()
            }
        }
        val name = "sonar-test-${System.currentTimeMillis() % 100000}.m4a"
        val finalFile = File(tempDir(applicationContext), name)
        try {
            temp.copyTo(finalFile, overwrite = true)
            temp.delete()
        } catch (_: Exception) {
        }
        val size = if (finalFile.exists()) finalFile.length() else done
        val ref = if (finalFile.exists()) finalFile.absolutePath else temp.absolutePath
        return SavedFile(
            name = name,
            ref = ref,
            path = "Downloads/songgrab/$name (test)",
            size = size,
            note = "test file"
        )
    }

    private fun updateNotification() {
        if (!foregroundStarted) return
        try {
            val manager = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !manager.areNotificationsEnabled()) {
                return
            }
            manager.notify(NOTIFICATION_ID, buildNotification())
        } catch (_: Exception) {
        }
    }

    private fun postCompletion(done: Int, failed: Int, stopped: Int) {
        if (done + failed + stopped <= 0) return
        try {
            val manager = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !manager.areNotificationsEnabled()) return
            val title = when {
                done > 0 && failed + stopped == 0 -> "Downloads complete"
                done > 0 -> "Downloads finished"
                else -> "Downloads failed"
            }
            val text = buildString {
                append("$done downloaded")
                if (failed > 0) append(" · $failed failed")
                if (stopped > 0) append(" · $stopped stopped")
            }
            val notification = NotificationCompat.Builder(this, CHANNEL_DONE)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(openIntent())
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            manager.notify(DONE_NOTIFICATION_ID, notification)
        } catch (_: Exception) {
        }
    }

    private fun buildNotification(): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(openIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
        if (BatchJobs.running) {
            val total = BatchJobs.total().coerceAtLeast(1)
            val done = BatchJobs.doneCount()
            val failed = BatchJobs.failedCount()
            val pos = BatchJobs.activePosition().coerceIn(1, total)
            val current = BatchJobs.currentLine()
            val overall = BatchJobs.overallProgress()
            val songTitle = current?.songTitle?.takeIf { it.isNotBlank() } ?: current?.line ?: "Preparing…"
            val pct = (overall * 100).toInt().coerceIn(0, 100)
            builder.setContentTitle("Downloading $pos of $total · $songTitle")
            val text = buildString {
                val lineProgress = current?.progress ?: 0f
                if (current?.status == BatchStatus.DOWNLOADING && lineProgress > 0f) {
                    append("${(lineProgress * 100).toInt()}% · ")
                }
                append("$pct% of batch")
                if (done > 0) append(" · $done done")
                if (failed > 0) append(" · $failed failed")
                val left = BatchJobs.activeCount() - 1
                if (left > 0) append(" · $left left")
            }
            builder.setContentText(text)
            builder.setSubText("Batch $pct% · $pos/$total")
            builder.setProgress(100, pct, false)
            builder.addAction(0, "STOP", actionIntent(ACTION_STOP, 6))
            return builder.build()
        }
        val current = DownloadHub.currentDownloading()
        val paused = if (current == null) {
            DownloadHub.queue.lastOrNull { it.status == QueueStatus.PAUSED }
        } else {
            null
        }
        val waiting = DownloadHub.queue.count { it.status == QueueStatus.QUEUED }
        if (current != null) {
            val visible = DownloadHub.queue.filter { it.status != QueueStatus.CANCELLED }
            val total = visible.size.coerceAtLeast(1)
            val idx = visible.indexOfFirst { it.key == current.key }
            val pos = if (idx >= 0) idx + 1 else 1
            val pct = (current.progress * 100).toInt().coerceIn(0, 100)
            val doneCount = DownloadHub.queue.count { it.status == QueueStatus.DONE }
            val failedCount = DownloadHub.queue.count { it.status == QueueStatus.FAILED }
            val overall = if (total > 0) {
                ((doneCount + current.progress) / total).coerceIn(0f, 1f)
            } else {
                0f
            }
            builder.setContentTitle("Downloading $pos of $total · ${current.song.title}")
            val text = buildString {
                append("$pct%")
                if (current.bytes > 0) append(" · ").append(formatByteSize(current.bytes))
                if (!current.message.isNullOrBlank() && current.message != "Downloading…") {
                    append(" · ").append(current.message)
                }
                if (waiting > 0) append(" · $waiting waiting")
                if (failedCount > 0) append(" · $failedCount failed")
            }
            builder.setContentText(text)
            builder.setSubText("Batch ${(overall * 100).toInt()}% · ${if (current.mode == DownloadMode.VIDEO) "Video" else "Audio"}")
            if (current.progress > 0f) {
                builder.setProgress(100, pct, false)
            } else {
                builder.setProgress(0, 0, true)
            }
            builder.addAction(0, "Pause", actionIntent(ACTION_PAUSE, 2))
            builder.addAction(0, "STOP", actionIntent(ACTION_STOP, 6))
        } else if (paused != null) {
            val pct = (paused.progress * 100).toInt().coerceIn(0, 100)
            builder.setContentTitle("Paused · ${paused.song.title}")
            builder.setContentText("$pct% · tap Resume to keep going")
            builder.setProgress(100, pct, false)
            builder.addAction(0, "Resume", actionIntent(ACTION_RESUME, 5))
            builder.addAction(0, "STOP", actionIntent(ACTION_STOP, 6))
        } else if (waiting > 0) {
            builder.setContentTitle("Downloading · starting")
            builder.setContentText("$waiting waiting")
            builder.setProgress(0, 0, true)
            builder.addAction(0, "STOP", actionIntent(ACTION_STOP, 6))
        } else {
            builder.setContentTitle("Sonar")
            builder.setContentText("Starting…")
            builder.setProgress(0, 0, true)
            builder.addAction(0, "STOP", actionIntent(ACTION_STOP, 6))
        }
        return builder.build()
    }

    private fun openIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            1,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun actionIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, DownloadService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (_: Exception) {
        }
        foregroundStarted = false
    }

    companion object {
        const val CHANNEL_ID = "sonar_downloads"
        const val CHANNEL_DONE = "sonar_downloads_done"
        const val NOTIFICATION_ID = 4201
        const val DONE_NOTIFICATION_ID = 4202
        const val MAX_RETRIES = 2
        const val TEST_URL_PREFIX = "sonar-test://"
        const val ACTION_START = "com.ace.songgrab.action.START"
        const val ACTION_PAUSE = "com.ace.songgrab.action.PAUSE"
        const val ACTION_RESUME = "com.ace.songgrab.action.RESUME"
        const val ACTION_CANCEL = "com.ace.songgrab.action.CANCEL"
        const val ACTION_CANCEL_ALL = "com.ace.songgrab.action.CANCEL_ALL"
        const val ACTION_STOP = "com.ace.songgrab.action.STOP"
        const val ACTION_REFRESH = "com.ace.songgrab.action.REFRESH"

        fun start(context: Context) {
            try {
                val intent = Intent(context, DownloadService::class.java).setAction(ACTION_START)
                ContextCompat.startForegroundService(context, intent)
            } catch (_: Exception) {
            }
        }

        fun refresh(context: Context) {
            if (!DownloadHub.serviceAlive) return
            try {
                val intent = Intent(context, DownloadService::class.java).setAction(ACTION_REFRESH)
                ContextCompat.startForegroundService(context, intent)
            } catch (_: Exception) {
            }
        }
    }
}

internal fun tempDir(context: Context): File {
    val dir = File(context.cacheDir, "dl")
    if (!dir.exists()) dir.mkdirs()
    return dir
}

internal fun tempFileFor(context: Context, key: String): File {
    val safe = Integer.toHexString(key.hashCode()) + "_" + key.length
    return File(tempDir(context), "$safe.part")
}
