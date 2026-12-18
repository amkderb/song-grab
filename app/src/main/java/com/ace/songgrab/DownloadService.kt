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
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Foreground service that runs the download queue so downloads keep going when
 * the app is closed or in the background. The notification carries Pause/Resume
 * and Cancel actions for the download that is running.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var foregroundStarted = false
    private var netCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate() {
        super.onCreate()
        DownloadHub.bind(applicationContext)
        DownloadHub.serviceAlive = true
        createChannel()
        registerNetworkWatch()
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

    override fun onBind(intent: Intent?): IBinder? = null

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
            ACTION_CANCEL_ALL -> {
                val snapshot = DownloadHub.queue.toList()
                for (entry in snapshot) {
                    if (entry.status == QueueStatus.QUEUED ||
                        entry.status == QueueStatus.DOWNLOADING ||
                        entry.status == QueueStatus.PAUSED
                    ) {
                        DownloadHub.cancel(applicationContext, entry)
                    }
                }
            }
            else -> {}
        }
        startForegroundNow()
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
                    updateNotification()
                } else {
                    stopForegroundCompat()
                    stopSelf()
                }
            }
        }
    }

    private fun maybeStopIfIdle() {
        if (DownloadHub.workerRunning) return
        val busy = DownloadHub.queue.any {
            it.status == QueueStatus.QUEUED ||
                it.status == QueueStatus.DOWNLOADING ||
                it.status == QueueStatus.PAUSED
        }
        if (!busy) {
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
                val saved = withContext(Dispatchers.IO) {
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
                DownloadHub.finish(applicationContext, next, saved)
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
                val msg = e.message ?: e.javaClass.simpleName
                DownloadHub.update(key) {
                    it.copy(status = QueueStatus.FAILED, message = "Failed: $msg")
                }
                recordLastError(applicationContext, "download failed: $msg")
                val temp = tempFileFor(applicationContext, key)
                if (temp.exists()) temp.delete()
            }
        }
        DownloadHub.jobs[key] = job
        job.join()
        DownloadHub.jobs.remove(key)
        DownloadHub.controls.remove(key)
        updateNotification()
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

    private fun buildNotification(): Notification {
        val current = DownloadHub.currentDownloading()
        val paused = if (current == null) {
            DownloadHub.queue.lastOrNull { it.status == QueueStatus.PAUSED }
        } else {
            null
        }
        val waiting = DownloadHub.queue.count { it.status == QueueStatus.QUEUED }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Sonar")
            .setContentIntent(openIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
        if (current != null) {
            val pct = (current.progress * 100).toInt().coerceIn(0, 100)
            val text = buildString {
                append(current.song.title)
                if (!current.message.isNullOrBlank()) append(" · ").append(current.message)
                if (waiting > 0) append(" · ").append(waiting).append(" waiting")
            }
            builder.setContentText(text)
            builder.setSubText(if (current.mode == DownloadMode.VIDEO) "Video" else "Audio")
            if (current.progress > 0f) {
                builder.setProgress(100, pct, false)
            } else {
                builder.setProgress(0, 0, true)
            }
            builder.addAction(0, "Pause", actionIntent(ACTION_PAUSE, 2))
            builder.addAction(0, "Cancel", actionIntent(ACTION_CANCEL, 3))
        } else if (paused != null) {
            builder.setContentText("${paused.song.title} · Paused")
            builder.setProgress(100, (paused.progress * 100).toInt().coerceIn(0, 100), false)
            builder.addAction(0, "Resume", actionIntent(ACTION_RESUME, 5))
            builder.addAction(0, "Cancel", actionIntent(ACTION_CANCEL, 3))
        } else {
            builder.setContentText(if (waiting > 0) "$waiting waiting" else "Starting…")
            builder.setProgress(0, 0, true)
            builder.addAction(0, "Cancel all", actionIntent(ACTION_CANCEL_ALL, 4))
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
        const val NOTIFICATION_ID = 4201
        const val ACTION_START = "com.ace.songgrab.action.START"
        const val ACTION_PAUSE = "com.ace.songgrab.action.PAUSE"
        const val ACTION_RESUME = "com.ace.songgrab.action.RESUME"
        const val ACTION_CANCEL = "com.ace.songgrab.action.CANCEL"
        const val ACTION_CANCEL_ALL = "com.ace.songgrab.action.CANCEL_ALL"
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
