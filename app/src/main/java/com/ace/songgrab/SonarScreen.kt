@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.ace.songgrab

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DownloadOptions(
    val mode: DownloadMode,
    val name: String,
    val clipStartSec: Int,
    val clipEndSec: Int
)

private data class QueueRowState(
    val isPlaying: Boolean,
    val canUp: Boolean,
    val canDown: Boolean,
    val compact: Boolean,
    val converting: Boolean
)

private class QueueRowActions(
    val onPause: () -> Unit,
    val onResume: () -> Unit,
    val onCancel: () -> Unit,
    val onRetry: () -> Unit,
    val onPlay: () -> Unit,
    val onUp: () -> Unit,
    val onDown: () -> Unit,
    val onConvert: () -> Unit
)

private data class ResultRowState(
    val selected: Boolean,
    val queuedStatus: QueueStatus?,
    val preview: PreviewRowState,
    val compact: Boolean,
    val level: Float,
    val meterOn: Boolean
)

private class ResultRowActions(
    val onToggle: () -> Unit,
    val onPreview: () -> Unit,
    val onDownload: (Rect) -> Unit,
    val onShare: () -> Unit,
    val onLyrics: () -> Unit
)

@Composable
fun SonarScreen(
    onOpenSettings: () -> Unit,
    onOpenPlayer: () -> Unit = {},
    folderUri: String?,
    settings: AppSettings,
    onOpenBatch: (String) -> Unit = {},
    initialQuery: String? = null,
    onInitialQueryUsed: () -> Unit = {}
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("songgrab", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val player = remember { SimplePlayer(context) }
    val previewPlayer = remember { PreviewPlayer(context) }
    remember { PlayerFx.load(prefs) }
    var meterOn by remember { mutableStateOf(prefs.getBoolean("meter_on", false)) }
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }
    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            meterOn = true
            prefs.edit().putBoolean("meter_on", true).apply()
            val ok = previewPlayer.setMeter(true)
            if (!ok) Toast.makeText(context, "Start a preview to see the meter", Toast.LENGTH_SHORT).show()
        } else {
            meterOn = false
            Toast.makeText(context, "Mic permission is needed for the level meter", Toast.LENGTH_SHORT).show()
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            player.release()
            previewPlayer.release()
        }
    }
    LaunchedEffect(Unit) {
        DownloadHub.bind(context)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            try {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } catch (_: Exception) {
            }
        }
    }

    val queue = DownloadHub.queue
    val history = DownloadHub.history
    var tab by remember { mutableStateOf(0) }
    var playingKey by remember { mutableStateOf<String?>(null) }
    var nowPlayingTitle by remember { mutableStateOf("") }
    var previewKey by remember { mutableStateOf<String?>(null) }
    var previewLoading by remember { mutableStateOf(false) }
    var previewPlaying by remember { mutableStateOf(false) }
    var previewError by remember { mutableStateOf<String?>(null) }
    var previewProgress by remember { mutableStateOf(0f) }
    var previewItem by remember { mutableStateOf<SongResult?>(null) }
    var previewLevel by remember { mutableStateOf(0f) }
    var sleepUntil by remember { mutableStateOf(0L) }
    var sleepLeft by remember { mutableStateOf(0) }
    var lyricsItem by remember { mutableStateOf<SongResult?>(null) }
    var lyricsText by remember { mutableStateOf<String?>(null) }
    var lyricsLoading by remember { mutableStateOf(false) }
    var lyricsError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(previewKey, previewPlaying) {
        while (previewKey != null && previewPlaying) {
            previewProgress = previewPlayer.progress()
            previewLevel = previewPlayer.level()
            delay(350)
        }
    }
    LaunchedEffect(sleepUntil) {
        if (sleepUntil <= 0L) {
            sleepLeft = 0
            return@LaunchedEffect
        }
        while (true) {
            val left = ((sleepUntil - System.currentTimeMillis()) / 1000L).toInt()
            sleepLeft = left.coerceAtLeast(0)
            if (left <= 0) {
                if (previewKey != null) {
                    previewPlayer.stop()
                    previewKey = null
                    previewItem = null
                    previewLoading = false
                    previewPlaying = false
                    previewError = null
                    previewProgress = 0f
                }
                player.stop()
                playingKey = null
                sleepUntil = 0L
                break
            }
            delay(500)
        }
    }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<SongResult>>(emptyList()) }
    var isCollection by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var sourceReports by remember { mutableStateOf<List<SourceReport>>(emptyList()) }
    var filterSource by remember { mutableStateOf("all") }
    var searching by remember { mutableStateOf(false) }
    var hasSearched by remember { mutableStateOf(false) }
    var searchSeq by remember { mutableStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(true) }
    var pending by remember { mutableStateOf<Pair<SongResult, DownloadMode>?>(null) }
    var choiceItem by remember { mutableStateOf<SongResult?>(null) }
    var duplicateRequest by remember { mutableStateOf<Pair<SongResult, DownloadOptions>?>(null) }
    var batchRenameOpen by remember { mutableStateOf(false) }
    var convertingKey by remember { mutableStateOf<String?>(null) }
    var recentSearches by remember { mutableStateOf(loadRecentSearches(prefs)) }
    var previewHistory by remember { mutableStateOf(loadPreviewHistory(prefs)) }
    var filterKind by remember { mutableStateOf("all") }
    var searchMode by remember { mutableStateOf("all") }
    var historySort by remember { mutableStateOf("newest") }
    var online by remember { mutableStateOf(isOnline(context)) }
    var overlayOpen by remember { mutableStateOf(false) }
    var overlayOrigin by remember { mutableStateOf<Rect?>(null) }
    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(5000)
            online = isOnline(context)
        }
    }
    val folderLabel = folderLabelFor(context, folderUri)
    val shownResults = remember(results, filterKind, searchMode, query, isCollection, filterSource) {
        val base = filterResults(results, filterKind, searchMode, query, isCollection)
        if (filterSource == "all") base else base.filter { it.source == filterSource }
    }
    val sortedHistory = remember(history, historySort) {
        when (historySort) {
            "largest" -> history.sortedByDescending { it.size }
            "source" -> history.sortedWith(compareBy({ entrySource(it).lowercase() }, { -it.date }))
            else -> history.sortedByDescending { it.date }
        }
    }
    val favorites = remember(history) { favoriteEntries(history) }

    // 2.7: confetti when the whole queue / batch finishes, and the floating download ring.
    var confettiKey by remember { mutableStateOf(0) }
    var wasBusy by remember { mutableStateOf(false) }
    val anyBusyNow = queue.any {
        it.status == QueueStatus.QUEUED || it.status == QueueStatus.DOWNLOADING
    } || BatchJobs.running
    LaunchedEffect(anyBusyNow) {
        if (wasBusy && !anyBusyNow) {
            val anyDone = queue.any { it.status == QueueStatus.DONE } ||
                BatchJobs.lines.any { it.status == BatchStatus.DONE }
            if (anyDone) confettiKey++
        }
        wasBusy = anyBusyNow
    }
    val qActiveEntry = queue.firstOrNull { it.status == QueueStatus.DOWNLOADING }
        ?: queue.firstOrNull { it.status == QueueStatus.QUEUED || it.status == QueueStatus.PAUSED }
    val qTotalVisible = queue.count { it.status != QueueStatus.CANCELLED }
    val qDoneVisible = queue.count { it.status == QueueStatus.DONE }
    val batchBusy = BatchJobs.running || BatchJobs.lines.any {
        it.status == BatchStatus.WAITING ||
            it.status == BatchStatus.SEARCHING ||
            it.status == BatchStatus.DOWNLOADING
    }
    val fabActive = qActiveEntry != null || batchBusy
    val fabProgress: Float? = when {
        batchBusy -> BatchJobs.overallProgress()
        qActiveEntry != null && qActiveEntry.status == QueueStatus.DOWNLOADING ->
            ((qDoneVisible + qActiveEntry.progress) / qTotalVisible.coerceAtLeast(1)).coerceIn(0f, 1f)
        qTotalVisible > 0 && qDoneVisible > 0 -> qDoneVisible.toFloat() / qTotalVisible
        else -> null
    }
    val fabPaused = !batchBusy && qActiveEntry?.status == QueueStatus.PAUSED

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val item = pending
        pending = null
        if (granted && item != null) {
            DownloadHub.enqueue(context, item.first, item.second)
            overlayOpen = true
        } else if (!granted) {
            Toast.makeText(context, "Storage permission is needed to save", Toast.LENGTH_SHORT).show()
        }
    }

    fun stopPreview() {
        previewPlayer.stop()
        previewKey = null
        previewItem = null
        previewLoading = false
        previewPlaying = false
        previewError = null
        previewProgress = 0f
        previewLevel = 0f
    }

    fun togglePreview(item: SongResult) {
        val url = item.url
        val same = previewKey == url
        if (same && previewError == null) {
            stopPreview()
            return
        }
        stopPreview()
        player.stop()
        playingKey = null
        previewKey = url
        previewItem = item
        previewLoading = true
        previewHistory = recordPreviewHistory(prefs, item)
        scope.launch {
            try {
                val streamUrl = withContext(Dispatchers.IO) { resolveAudioStreamUrl(item) }
                if (previewKey != url) return@launch
                val previewQueueTracks = shownResults
                    .filter { it.kind != "playlist" }
                    .map { TrackInfo(url = it.url, title = it.title, artist = it.uploader) }
                val previewQueueIndex = previewQueueTracks.indexOfFirst { it.url == url }
                val started = previewPlayer.play(
                    streamUrl,
                    onStarted = {
                        if (previewKey == url) {
                            previewLoading = false
                            previewPlaying = true
                            previewPlayer.setSpeed(PlayerFx.speed)
                            if (meterOn) previewPlayer.setMeter(true)
                        }
                    },
                    onDone = {
                        if (previewKey == url) {
                            val list = shownResults
                            val idx = list.indexOfFirst { it.url == url }
                            val next = if (settings.autoPlayNext && idx >= 0 && idx + 1 < list.size) {
                                list[idx + 1]
                            } else {
                                null
                            }
                            if (next != null) {
                                togglePreview(next)
                            } else {
                                stopPreview()
                            }
                        }
                    },
                    onError = { msg ->
                        if (previewKey == url) {
                            previewLoading = false
                            previewPlaying = false
                            previewError = msg
                        }
                    },
                    title = item.title,
                    artist = item.uploader,
                    queue = previewQueueTracks,
                    startIndex = previewQueueIndex
                )
                if (!started && previewKey == url) {
                    previewLoading = false
                    previewPlaying = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (previewKey == url) {
                    previewLoading = false
                    previewPlaying = false
                    previewError = describeErrorText(e)
                }
            }
        }
    }

    fun togglePlay(key: String, ref: String, title: String) {
        if (previewKey != null) stopPreview()
        if (playingKey == key) {
            player.stop()
            playingKey = null
        } else {
            player.stop()
            val ok = player.play(ref, title, "", { playingKey = null })
            if (ok) {
                playingKey = key
                nowPlayingTitle = title
                player.setSpeed(PlayerFx.speed)
                PlayerFx.apply(player.audioSessionId())
            } else {
                playingKey = null
                Toast.makeText(context, "Cannot play this file", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun refreshFx() {
        previewPlayer.applySettings()
        if (meterOn) previewPlayer.setMeter(true)
        PlayerFx.apply(player.audioSessionId())
        player.setSpeed(PlayerFx.speed)
    }

    fun cycleSpeed() {
        PlayerFx.nextSpeed()
        PlayerFx.save(prefs)
        refreshFx()
    }

    fun pickEq(preset: String) {
        PlayerFx.eqPreset = preset
        PlayerFx.save(prefs)
        refreshFx()
    }

    fun toggleBoost() {
        PlayerFx.boost = !PlayerFx.boost
        PlayerFx.save(prefs)
        refreshFx()
    }

    fun toggleMono() {
        PlayerFx.mono = !PlayerFx.mono
        PlayerFx.save(prefs)
        val item = previewItem
        if (previewKey != null && item != null) {
            stopPreview()
            togglePreview(item)
        } else {
            PlayerFx.apply(player.audioSessionId())
        }
    }

    fun toggleMeter() {
        if (meterOn) {
            meterOn = false
            prefs.edit().putBoolean("meter_on", false).apply()
            previewPlayer.setMeter(false)
            previewLevel = 0f
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            meterOn = true
            prefs.edit().putBoolean("meter_on", true).apply()
            val ok = previewPlayer.setMeter(true)
            if (!ok) Toast.makeText(context, "Start a preview to see the meter", Toast.LENGTH_SHORT).show()
        } else {
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun pickSleep(minutes: Int) {
        if (minutes <= 0) {
            sleepUntil = 0L
            sleepLeft = 0
        } else {
            sleepUntil = System.currentTimeMillis() + minutes * 60000L
        }
    }

    fun startLyrics(item: SongResult) {
        lyricsItem = item
        lyricsText = null
        lyricsError = null
        lyricsLoading = true
        scope.launch {
            try {
                val pair = bestLyricsArtistTitle(item)
                val text = withContext(Dispatchers.IO) { fetchLyricsSmart(pair.first, pair.second) }
                lyricsText = text
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lyricsError = describeErrorText(e)
            } finally {
                lyricsLoading = false
            }
        }
    }

    fun enqueueNow(item: SongResult, options: DownloadOptions) {
        val needsPermission = Build.VERSION.SDK_INT < 29 &&
            folderUri.isNullOrBlank() &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        if (needsPermission && options.clipStartSec == 0 && options.clipEndSec == 0 && options.name.isBlank()) {
            pending = Pair(item, options.mode)
            permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            DownloadHub.enqueueCustom(
                context,
                item,
                options.mode,
                options.name,
                options.clipStartSec,
                options.clipEndSec
            )
            overlayOpen = true
        }
    }

    fun requestQueue(item: SongResult, options: DownloadOptions) {
        val already = DownloadHub.history.firstOrNull { h ->
            (h.url.isNotBlank() && h.url == item.url) ||
                (h.title.isNotBlank() && h.title.equals(item.title, ignoreCase = true))
        }
        if (already != null) {
            duplicateRequest = Pair(item, options)
        } else {
            enqueueNow(item, options)
        }
    }

    fun runSearch(raw: String, forceFilter: String? = null) {
        val text = raw.trim()
        if (text.isEmpty()) return
        val seq = searchSeq + 1
        searchSeq = seq
        searching = true
        hasSearched = false
        message = null
        messageIsError = true
        selected = emptySet()
        sourceReports = emptyList()
        filterSource = "all"
        val effectiveFilter = forceFilter ?: filterKind
        val enabled = loadEnabledSources(prefs)
        scope.launch {
            try {
                val outcome = withContext(Dispatchers.IO) {
                    if (effectiveFilter == "playlists") {
                        searchPlaylists(text, enabled)
                    } else {
                        searchAll(text, enabled)
                    }
                }
                isCollection = outcome.isCollection
                sourceReports = outcome.reports
                results = outcome.items.take(if (outcome.isCollection) 100 else 20)
                if (results.isEmpty()) {
                    message = outcome.note ?: "No results found"
                    val note = outcome.note
                    messageIsError = note != null && (
                        note.contains("failed", ignoreCase = true) ||
                            note.contains("error", ignoreCase = true) ||
                            note.contains("Unsupported", ignoreCase = true) ||
                            note.contains("Could not", ignoreCase = true) ||
                            note.contains("returned", ignoreCase = true) ||
                            note.contains("HTTP")
                        )
                } else {
                    message = outcome.note
                    messageIsError = false
                    recentSearches = addRecentSearch(prefs, text)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                results = emptyList()
                isCollection = false
                sourceReports = emptyList()
                message = "Failed: ${e.message ?: e.javaClass.simpleName}"
                messageIsError = true
            } finally {
                if (searchSeq == seq) {
                    searching = false
                    hasSearched = true
                }
            }
        }
    }

    LaunchedEffect(initialQuery) {
        val q = initialQuery
        if (q != null) {
            query = q
            if (q.isNotBlank()) runSearch(q)
            onInitialQueryUsed()
        }
    }

    Box(modifier = Modifier.fillMaxSize().onSizeChanged { rootSize = it }) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Sonar",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onOpenSettings) {
                Text("Settings")
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TabButton("Search", tab == 0) { tab = 0 }
            TabButton("Browser", tab == 1) { tab = 1 }
            TabButton("Library", tab == 2) { tab = 2 }
            TabButton("Favorites", tab == 3) { tab = 3 }
        }
        if (!online) {
            Text(
                "Offline · downloads in Library still play",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        Spacer(Modifier.height(4.dp))

        AnimatedContent(
            targetState = tab,
            modifier = Modifier.weight(1f),
            transitionSpec = {
                (fadeIn(tween(220)) + slideInHorizontally(tween(220)) { it / 14 }) togetherWith
                    (fadeOut(tween(150)) + slideOutHorizontally(tween(150)) { -it / 14 })
            },
            label = "tabContent"
        ) { currentTab ->
        when (currentTab) {
            1 -> {
                BrowserTab(
                    modifier = Modifier.fillMaxSize(),
                    onQueue = { item, mode ->
                        overlayOrigin = null
                        requestQueue(item, DownloadOptions(mode, "", 0, 0))
                    }
                )
            }
            2 -> {
                LibraryTab(
                    modifier = Modifier.fillMaxSize(),
                    history = sortedHistory,
                    sort = historySort,
                    onSortChange = { historySort = it },
                    playingKey = playingKey,
                    compact = settings.compactList,
                    previews = previewHistory,
                    onPlay = { key, ref, title -> togglePlay(key, ref, title) },
                    onShare = { entry -> shareText(context, entry.url.ifBlank { entry.path }) },
                    onPreviewBack = { item ->
                        tab = 0
                        togglePreview(item)
                    },
                    onClearPreviews = {
                        clearPreviewHistory(prefs)
                        previewHistory = emptyList()
                    }
                )
            }
            3 -> {
                FavoritesTab(
                    modifier = Modifier.fillMaxSize(),
                    favorites = favorites,
                    playingKey = playingKey,
                    compact = settings.compactList,
                    onPlay = { key, ref, title -> togglePlay(key, ref, title) },
                    onShare = { entry -> shareText(context, entry.url) }
                )
            }
            else -> {
                Column(modifier = Modifier.fillMaxSize()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = {
                            query = it
                            if (results.isEmpty()) hasSearched = false
                        },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Search audio, or paste a link") },
                        singleLine = true
                    )
                    Spacer(Modifier.width(8.dp))
                    PressScale {
                        Button(
                            onClick = { runSearch(query) },
                            enabled = !searching && query.isNotBlank() && (online || results.isNotEmpty())
                        ) {
                            Text(if (searching) "…" else "Search")
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = {
                            val pasted = clipboard.getText()?.text?.trim().orEmpty()
                            if (pasted.isNotEmpty()) {
                                query = pasted
                                if (looksLikeLinkText(pasted)) {
                                    message = "Pasted link, looking it up…"
                                    messageIsError = false
                                }
                                runSearch(pasted)
                            } else {
                                message = "Clipboard is empty"
                                messageIsError = true
                            }
                        },
                        enabled = !searching
                    ) {
                        Text("Paste")
                    }
                    TextButton(
                        onClick = {
                            val pasted = clipboard.getText()?.text?.trim().orEmpty()
                            message = null
                            onOpenBatch(pasted)
                        }
                    ) {
                        Text("PASTE LIST")
                    }
                    Text(
                        "Save to: $folderLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Search:",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    ChipButton("Everything", searchMode == "all") { searchMode = "all" }
                    ChipButton("Artist only", searchMode == "artist") { searchMode = "artist" }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Filter:",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    ChipButton("All", filterKind == "all") { filterKind = "all" }
                    ChipButton("Songs", filterKind == "songs") { filterKind = "songs" }
                    ChipButton("Videos", filterKind == "videos") { filterKind = "videos" }
                    ChipButton("Playlists", filterKind == "playlists") {
                        filterKind = "playlists"
                        if (query.isNotBlank()) runSearch(query, "playlists")
                    }
                    ChipButton("Long mixes", filterKind == "long") { filterKind = "long" }
                }

                if (query.isBlank() && recentSearches.isNotEmpty()) {
                    RecentSearches(
                        recent = recentSearches,
                        onPick = { text ->
                            query = text
                            runSearch(text)
                        },
                        onClear = {
                            clearRecentSearches(prefs)
                            recentSearches = emptyList()
                        }
                    )
                }

                message?.let { msg ->
                    Text(
                        msg,
                        color = if (messageIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (searching) {
                    Text(
                        "Searching ${loadEnabledSources(prefs).size} sources…",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(if (settings.compactList) 4.dp else 8.dp),
                    contentPadding = PaddingValues(bottom = 8.dp)
                ) {
                    if (queue.isNotEmpty()) {
                        item(key = "queue-title") {
                            QueueHeader(
                                queue = queue,
                                onResumeAll = { DownloadHub.resumeAll(context) },
                                onBatchRename = { batchRenameOpen = true },
                                onClearDone = { DownloadHub.clearFinished() }
                            )
                        }
                        itemsIndexed(queue, key = { _, e -> "q:" + e.key }) { index, entry ->
                            Box(
                                modifier = Modifier.animateItem(
                                    fadeInSpec = tween(240),
                                    fadeOutSpec = tween(180),
                                    placementSpec = spring(
                                        stiffness = Spring.StiffnessMediumLow,
                                        dampingRatio = Spring.DampingRatioLowBouncy
                                    )
                                )
                            ) {
                            StaggeredAppear(index = index) {
                            QueueRow(
                                entry = entry,
                                state = QueueRowState(
                                    isPlaying = playingKey == "q:${entry.key}",
                                    canUp = index > 0,
                                    canDown = index < queue.size - 1,
                                    compact = settings.compactList,
                                    converting = convertingKey == entry.key
                                ),
                                actions = QueueRowActions(
                                    onPause = { DownloadHub.pause(entry.key) },
                                    onResume = { DownloadHub.resume(context, entry.key) },
                                    onCancel = { DownloadHub.cancel(context, entry) },
                                    onRetry = { DownloadHub.retry(context, entry.key) },
                                    onPlay = {
                                        entry.ref?.let { togglePlay("q:${entry.key}", it, entry.song.title) }
                                    },
                                    onUp = { DownloadHub.move(entry.key, -1) },
                                    onDown = { DownloadHub.move(entry.key, 1) },
                                    onConvert = {
                                        if (convertingKey == null) {
                                            convertingKey = entry.key
                                            val copy = entry
                                            scope.launch {
                                                try {
                                                    val saved = withContext(Dispatchers.IO) {
                                                        convertSavedToAudio(context, copy, folderUri)
                                                    }
                                                    Toast.makeText(
                                                        context,
                                                        "Saved ${saved.name}",
                                                        Toast.LENGTH_LONG
                                                    ).show()
                                                } catch (e: Exception) {
                                                    recordLastError(context, "video to mp3 failed: ${e.message}")
                                                    Toast.makeText(
                                                        context,
                                                        "Could not convert: ${e.message ?: "unknown"}",
                                                        Toast.LENGTH_LONG
                                                    ).show()
                                                } finally {
                                                    convertingKey = null
                                                }
                                            }
                                        }
                                    }
                                )
                            )
                            }
                            }
                        }
                    }
                    if (searching) {
                        item(key = "search-skeleton") {
                            SearchSkeleton()
                        }
                    }
                    if (!searching && sourceReports.isNotEmpty()) {
                        item(key = "source-reports") {
                            SourceReportBlock(
                                reports = sourceReports,
                                filterSource = filterSource,
                                onFilter = { filterSource = it },
                                showFilterChips = results.isNotEmpty()
                            )
                        }
                    }
                    if (results.isNotEmpty() && !searching) {
                        item(key = "results-title") {
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        if (isCollection) "Playlist · ${shownResults.size} of ${results.size} items"
                                        else "Results · ${shownResults.size} of ${results.size}",
                                        style = MaterialTheme.typography.titleMedium,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (selected.isNotEmpty()) {
                                        Button(
                                            onClick = {
                                                val picks = results.filter { it.url in selected }
                                                for (pick in picks) {
                                                    requestQueue(pick, DownloadOptions(DownloadMode.AUDIO, "", 0, 0))
                                                }
                                                selected = emptySet()
                                            },
                                            modifier = Modifier.height(36.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp)
                                        ) {
                                            Text("Download (${selected.size})")
                                        }
                                    }
                                }
                                if (isCollection) {
                                    Spacer(Modifier.height(4.dp))
                                    Button(
                                        onClick = {
                                            for (pick in results) {
                                                requestQueue(pick, DownloadOptions(DownloadMode.AUDIO, "", 0, 0))
                                            }
                                        },
                                        modifier = Modifier.height(36.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp)
                                    ) {
                                        Text("Download all (${results.size}) as audio")
                                    }
                                }
                            }
                        }
                        itemsIndexed(shownResults, key = { _, it -> "r:" + it.url }) { index, item ->
                            val previewActive = previewKey == item.url
                            StaggeredAppear(index = index) {
                            ResultRow(
                                item = item,
                                state = ResultRowState(
                                    selected = item.url in selected,
                                    queuedStatus = DownloadHub.statusFor(item.url),
                                    preview = PreviewRowState(
                                        active = previewActive,
                                        loading = previewActive && previewLoading,
                                        playing = previewActive && previewPlaying,
                                        error = if (previewActive) previewError else null,
                                        progress = if (previewActive) previewProgress else 0f
                                    ),
                                    compact = settings.compactList,
                                    level = if (previewActive) previewLevel else 0f,
                                    meterOn = meterOn
                                ),
                                actions = ResultRowActions(
                                    onToggle = {
                                        selected = if (item.url in selected) {
                                            selected - item.url
                                        } else {
                                            selected + item.url
                                        }
                                    },
                                    onPreview = {
                                        if (item.kind == "playlist") {
                                            query = item.url
                                            runSearch(item.url)
                                        } else {
                                            togglePreview(item)
                                        }
                                    },
                                    onDownload = { origin ->
                                        overlayOrigin = origin
                                        if (item.kind == "playlist") {
                                            query = item.url
                                            runSearch(item.url)
                                        } else {
                                            choiceItem = item
                                        }
                                    },
                                    onShare = { shareText(context, item.url) },
                                    onLyrics = { startLyrics(item) }
                                )
                            )
                            }
                        }
                    }
                    if (!searching && hasSearched && shownResults.isEmpty()) {
                        item(key = "search-empty") {
                            EmptySonar(message = message ?: "No results found")
                        }
                    }
                }
                }
            }
        }
        }

        val activePreview = previewItem
        val activeQueue = if (playingKey != null) {
            queue.firstOrNull { "q:${it.key}" == playingKey }
        } else {
            null
        }
        AnimatedVisibility(
            visible = previewKey != null || playingKey != null,
            enter = slideInVertically(
                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
                initialOffsetY = { it }
            ) + fadeIn(animationSpec = tween(durationMillis = 220)),
            exit = slideOutVertically(
                animationSpec = tween(durationMillis = 220),
                targetOffsetY = { it }
            ) + fadeOut(animationSpec = tween(durationMillis = 180)),
            label = "miniPlayer"
        ) {
            PlayerBar(
                state = PlayerBarState(
                    title = PlayerHub.current?.title?.takeIf { it.isNotBlank() }
                        ?: activePreview?.title ?: activeQueue?.song?.title ?: nowPlayingTitle,
                    subtitle = if (previewKey != null) "Preview" else "Playing",
                    isPreview = previewKey != null,
                    progress = if (previewKey != null || playingKey != null) PlayerHub.progress() else 1f,
                    speed = PlayerFx.speed,
                    eqPreset = PlayerFx.eqPreset,
                    boost = PlayerFx.boost,
                    mono = PlayerFx.mono,
                    sleepLeftSec = sleepLeft,
                    meterOn = meterOn,
                    level = previewLevel
                ),
                actions = PlayerBarActions(
                    onExpand = { onOpenPlayer() },
                    onStop = {
                        if (previewKey != null) {
                            stopPreview()
                        } else {
                            player.stop()
                            playingKey = null
                        }
                    },
                    onCycleSpeed = { cycleSpeed() },
                    onPickEq = { preset -> pickEq(preset) },
                    onToggleBoost = { toggleBoost() },
                    onToggleMono = { toggleMono() },
                    onPickSleep = { minutes -> pickSleep(minutes) },
                    onToggleMeter = { toggleMeter() }
                )
            )
        }

        Text(
            "Personal use only.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 6.dp)
        )
    }
    AnimatedVisibility(
        visible = overlayOpen,
        enter = EnterTransition.None,
        exit = fadeOut(animationSpec = tween(durationMillis = 220)),
        label = "downloadOverlay"
    ) {
        DownloadOverlay(origin = overlayOrigin, onClose = { overlayOpen = false })
    }
    DownloadPulseFab(
        active = fabActive,
        progress = fabProgress,
        paused = fabPaused,
        onClick = {
            overlayOrigin = null
            overlayOpen = true
        },
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(end = 16.dp, bottom = 64.dp)
    )
    BatchConfetti(trigger = confettiKey)
    }

    choiceItem?.let { item ->
        DownloadChoiceDialog(
            item = item,
            onPick = { options ->
                choiceItem = null
                requestQueue(item, options)
            },
            onDismiss = { choiceItem = null }
        )
    }

    duplicateRequest?.let { pair ->
        val item = pair.first
        val options = pair.second
        AlertDialog(
            onDismissRequest = { duplicateRequest = null },
            title = { Text("Already in your downloads?") },
            text = {
                Text(
                    "You already saved \"${DownloadHub.history.firstOrNull { it.url == item.url || it.title.equals(item.title, ignoreCase = true) }?.title ?: item.title}\". Download it again?",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(onClick = {
                    duplicateRequest = null
                    enqueueNow(item, options)
                }) {
                    Text("Download anyway")
                }
            },
            dismissButton = {
                TextButton(onClick = { duplicateRequest = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    lyricsItem?.let { item ->
        LyricsDialog(
            title = "${item.title} · lyrics",
            lyrics = lyricsText,
            loading = lyricsLoading,
            error = lyricsError,
            onRetry = { startLyrics(item) },
            onDismiss = { lyricsItem = null }
        )
    }

    if (batchRenameOpen) {
        BatchRenameDialog(
            entries = queue.filter { it.status == QueueStatus.QUEUED || it.status == QueueStatus.PAUSED },
            onApply = { names ->
                for ((key, name) in names) DownloadHub.renameQueued(key, name)
                batchRenameOpen = false
            },
            onDismiss = { batchRenameOpen = false }
        )
    }
}

private fun filterResults(
    results: List<SongResult>,
    filter: String,
    mode: String,
    query: String,
    isCollection: Boolean
): List<SongResult> {
    var list = results
    list = when (filter) {
        "songs" -> if (isCollection) list.filter { it.kind != "playlist" } else list.filter { it.kind == "audio" && it.duration in 0..1799 }
        "videos" -> if (isCollection) list.filter { it.kind != "playlist" } else list.filter { it.kind == "video" && it.duration in 0..1799 }
        "playlists" -> if (isCollection) list else list.filter { it.kind == "playlist" }
        "long" -> list.filter { it.duration >= 1800 }
        else -> list
    }
    if (mode == "artist") {
        val q = query.trim()
        list = list.filter { it.uploader.contains(q, ignoreCase = true) }
    }
    return list
}

private fun shareText(context: Context, text: String) {
    if (text.isBlank()) return
    try {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, "Share"))
    } catch (_: Exception) {
    }
}

@Composable
private fun TabButton(label: String, selected: Boolean, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val onAccent = MaterialTheme.colorScheme.onPrimary
    val bg by animateColorAsState(
        targetValue = if (selected) accent else Color.Transparent,
        animationSpec = tween(durationMillis = 200),
        label = "tabBg"
    )
    val fg by animateColorAsState(
        targetValue = if (selected) onAccent else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(durationMillis = 200),
        label = "tabFg"
    )
    val scale by animateFloatAsState(
        targetValue = if (selected) 1.05f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "tabScale"
    )
    PressScale {
        Box(
            modifier = Modifier
                .padding(horizontal = 2.dp)
                .height(34.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(RoundedCornerShape(50))
                .background(bg)
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(label, color = fg)
        }
    }
}

@Composable
private fun SourceReportBlock(
    reports: List<SourceReport>,
    filterSource: String,
    onFilter: (String) -> Unit,
    showFilterChips: Boolean
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (showFilterChips) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ChipButton("All sources", filterSource == "all") { onFilter("all") }
                for (report in reports) {
                    val label = if (report.error != null && report.count == 0) {
                        "${report.label} !"
                    } else {
                        "${report.label} ${report.count}"
                    }
                    ChipButton(label, filterSource == report.label) {
                        onFilter(report.label)
                    }
                }
            }
        }
        val slowest = reports.maxOfOrNull { it.ms } ?: 0L
        val secs = String.format(java.util.Locale.US, "%.1f", slowest / 1000.0)
        val failed = reports.filter { it.error != null }
        Text(
            "Searched ${reports.size} sources · $secs s · ${reports.size - failed.size} ok" +
                (if (failed.isNotEmpty()) " · ${failed.size} failed" else ""),
            style = MaterialTheme.typography.labelSmall,
            color = if (failed.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            reports.joinToString(" · ") { r ->
                if (r.error != null) "${r.label}: failed" else "${r.label} ${r.count}"
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        for (report in failed) {
            Text(
                "${report.label}: ${report.error}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ChipButton(label: String, selected: Boolean, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val onAccent = MaterialTheme.colorScheme.onPrimary
    val outline = MaterialTheme.colorScheme.onSurfaceVariant
    val bg by animateColorAsState(
        targetValue = if (selected) accent else Color.Transparent,
        animationSpec = tween(durationMillis = 200),
        label = "chipBg"
    )
    val fg by animateColorAsState(
        targetValue = if (selected) onAccent else outline,
        animationSpec = tween(durationMillis = 200),
        label = "chipFg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) accent else outline.copy(alpha = 0.5f),
        animationSpec = tween(durationMillis = 200),
        label = "chipBorder"
    )
    val scale by animateFloatAsState(
        targetValue = if (selected) 1.06f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "chipScale"
    )
    PressScale {
        Box(
            modifier = Modifier
                .padding(horizontal = 3.dp)
                .height(30.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(RoundedCornerShape(50))
                .background(bg)
                .border(1.dp, borderColor, RoundedCornerShape(50))
                .clickable(onClick = onClick)
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = fg)
        }
    }
}

@Composable
private fun RecentSearches(recent: List<String>, onPick: (String) -> Unit, onClear: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Recent searches",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onClear, contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text("Clear", style = MaterialTheme.typography.labelSmall)
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
        ) {
            for (text in recent.take(8)) {
                OutlinedButton(
                    onClick = { onPick(text) },
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = Modifier.padding(horizontal = 3.dp).height(32.dp)
                ) {
                    Text(text, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun QueueHeader(
    queue: List<QueueEntry>,
    onResumeAll: () -> Unit,
    onBatchRename: () -> Unit,
    onClearDone: () -> Unit
) {
    val pausedOrFailed = queue.any { it.status == QueueStatus.PAUSED || it.status == QueueStatus.FAILED }
    val queued = queue.any { it.status == QueueStatus.QUEUED || it.status == QueueStatus.PAUSED }
    val done = queue.any { it.status == QueueStatus.DONE || it.status == QueueStatus.FAILED }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Download queue",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f)
            )
            if (pausedOrFailed) {
                TextButton(
                    onClick = onResumeAll,
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) {
                    Text("Resume all", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        val qTotal = queue.count { it.status != QueueStatus.CANCELLED }
        val qDone = queue.count { it.status == QueueStatus.DONE }
        val qCurrent = queue.firstOrNull { it.status == QueueStatus.DOWNLOADING }
        val anyActive = queue.any {
            it.status == QueueStatus.DOWNLOADING || it.status == QueueStatus.QUEUED || it.status == QueueStatus.PAUSED
        }
        if (anyActive && qTotal > 0) {
            val overall = if (qCurrent != null) {
                ((qDone + qCurrent.progress) / qTotal).coerceIn(0f, 1f)
            } else {
                qDone.toFloat() / qTotal
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Downloading ${(qDone + 1).coerceAtMost(qTotal)} of $qTotal",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(8.dp))
                GlowProgressBar(
                    progress = if (overall > 0f) overall else null,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (queued) {
                TextButton(
                    onClick = onBatchRename,
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) {
                    Text("Batch rename", style = MaterialTheme.typography.labelSmall)
                }
            }
            if (done) {
                TextButton(
                    onClick = onClearDone,
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) {
                    Text("Clear done", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun LibraryTab(
    modifier: Modifier,
    history: List<HistoryEntry>,
    sort: String,
    onSortChange: (String) -> Unit,
    playingKey: String?,
    compact: Boolean,
    previews: List<SongResult>,
    onPlay: (String, String, String) -> Unit,
    onShare: (HistoryEntry) -> Unit,
    onPreviewBack: (SongResult) -> Unit,
    onClearPreviews: () -> Unit
) {
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Sort:",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            ChipButton("Newest", sort == "newest") { onSortChange("newest") }
            ChipButton("Largest", sort == "largest") { onSortChange("largest") }
            ChipButton("By source", sort == "source") { onSortChange("source") }
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp),
            contentPadding = PaddingValues(bottom = 8.dp)
        ) {
            item(key = "lib-stats") {
                Text(
                    "${history.size} saved · ${formatByteSize(history.sumOf { it.size })}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (history.isEmpty()) {
                item(key = "lib-empty") {
                    Text(
                        "Nothing saved yet. Downloads show up here and play offline.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            itemsIndexed(history, key = { index, h -> "lib:$index:${h.date}" }) { _, h ->
                val key = "lib:${h.ref}:${h.date}"
                HistoryRow(
                    entry = h,
                    isPlaying = playingKey == key,
                    compact = compact,
                    onPlay = { onPlay(key, h.ref, h.title) },
                    onShare = { onShare(h) },
                    showCount = 0
                )
            }
            if (previews.isNotEmpty()) {
                item(key = "previews-title") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Last previews (${previews.size})",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onClearPreviews) {
                            Text("Clear", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                items(previews, key = { "pv:" + it.url }) { item ->
                    PreviewHistoryRow(item = item, onPlay = { onPreviewBack(item) })
                }
            }
        }
    }
}

@Composable
private fun FavoritesTab(
    modifier: Modifier,
    favorites: List<HistoryEntry>,
    playingKey: String?,
    compact: Boolean,
    onPlay: (String, String, String) -> Unit,
    onShare: (HistoryEntry) -> Unit
) {
    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp),
        contentPadding = PaddingValues(bottom = 8.dp)
    ) {
        if (favorites.isEmpty()) {
            item(key = "fav-empty") {
                Text(
                    "Favorites are things you grabbed more than once. Nothing here yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        itemsIndexed(favorites, key = { index, h -> "fav:$index:${h.date}" }) { _, h ->
            val key = "fav:${h.ref}:${h.date}"
            HistoryRow(
                entry = h,
                isPlaying = playingKey == key,
                compact = compact,
                onPlay = { onPlay(key, h.ref, h.title) },
                onShare = { onShare(h) },
                showCount = favoriteCounts(DownloadHub.history)[favoriteKey(h)] ?: 0
            )
        }
    }
}

@Composable
private fun PreviewHistoryRow(item: SongResult, onPlay: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = listOfNotNull(
                    item.source.takeIf { it.isNotBlank() },
                    item.uploader.takeIf { it.isNotBlank() },
                    formatDuration(item.duration).takeIf { it.isNotBlank() }
                ).joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(
                        meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            TextButton(
                onClick = onPlay,
                modifier = Modifier.height(34.dp),
                contentPadding = PaddingValues(horizontal = 8.dp)
            ) {
                Text("Play")
            }
        }
    }
}

@Composable
private fun DownloadChoiceDialog(
    item: SongResult,
    onPick: (DownloadOptions) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    var clipStart by remember { mutableStateOf("") }
    var clipEnd by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Download as audio (mp3 with tags) or video (mp4 up to 720p)? Rename or cut a clip first if you want.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Save as (optional)") },
                    placeholder = { Text(item.title) },
                    singleLine = true
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = clipStart,
                        onValueChange = { clipStart = it },
                        modifier = Modifier.weight(1f),
                        label = { Text("Clip start") },
                        placeholder = { Text("0:00") },
                        singleLine = true
                    )
                    Spacer(Modifier.width(6.dp))
                    OutlinedTextField(
                        value = clipEnd,
                        onValueChange = { clipEnd = it },
                        modifier = Modifier.weight(1f),
                        label = { Text("Clip end") },
                        placeholder = { Text("end") },
                        singleLine = true
                    )
                }
                Text(
                    "Leave clip empty for the whole file. Times like 1:30 or 90.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = {
                    onPick(
                        DownloadOptions(
                            DownloadMode.AUDIO,
                            name.trim(),
                            parseTimeInput(clipStart),
                            parseTimeInput(clipEnd)
                        )
                    )
                }) {
                    Text("Audio")
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = {
                    onPick(
                        DownloadOptions(
                            DownloadMode.VIDEO,
                            name.trim(),
                            parseTimeInput(clipStart),
                            parseTimeInput(clipEnd)
                        )
                    )
                }) {
                    Text("Video")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun BatchRenameDialog(
    entries: List<QueueEntry>,
    onApply: (Map<String, String>) -> Unit,
    onDismiss: () -> Unit
) {
    var names by remember {
        mutableStateOf(entries.associate { it.key to (it.customName ?: it.song.title) })
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Batch rename") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Names for the files waiting in the queue. The extension is added when saving.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(6.dp))
                for (entry in entries) {
                    OutlinedTextField(
                        value = names[entry.key].orEmpty(),
                        onValueChange = { updated ->
                            names = names.toMutableMap().apply { put(entry.key, updated) }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    Spacer(Modifier.height(4.dp))
                }
            }
        },
        confirmButton = {
            Button(onClick = { onApply(names) }, enabled = entries.isNotEmpty()) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun QueueRow(
    entry: QueueEntry,
    state: QueueRowState,
    actions: QueueRowActions
) {
    val shake = remember(entry.key) { Animatable(0f) }
    var failedSeen by remember(entry.key) { mutableStateOf(false) }
    LaunchedEffect(entry.status) {
        if (entry.status == QueueStatus.FAILED && !failedSeen) {
            failedSeen = true
            repeat(3) {
                shake.animateTo(16f, tween(55))
                shake.animateTo(-16f, tween(55))
            }
            shake.animateTo(0f, tween(55))
        } else if (entry.status != QueueStatus.FAILED) {
            failedSeen = false
        }
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { translationX = shake.value }
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            ),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(if (state.compact) 6.dp else 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusTick(status = entry.status)
                Spacer(Modifier.width(8.dp))
                Text(
                    entry.customName?.takeIf { it.isNotBlank() } ?: entry.song.title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (state.compact) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            val meta = listOfNotNull(
                if (entry.mode == DownloadMode.VIDEO) "Video" else "Audio",
                entry.song.source.takeIf { it.isNotBlank() },
                if (entry.clipStartSec > 0 || entry.clipEndSec > 0) "clip" else null,
                entry.message
            ).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(
                    meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (state.compact) 1 else 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (entry.status == QueueStatus.DOWNLOADING) {
                Spacer(Modifier.height(4.dp))
                val p = entry.progress
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlowProgressBar(
                        progress = if (p > 0f) p else null,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "${(p * 100).toInt().coerceIn(0, 100)}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(Modifier.height(4.dp))
            } else {
                Spacer(Modifier.height(4.dp))
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.horizontalScroll(rememberScrollState())
            ) {
                if (entry.status == QueueStatus.QUEUED) {
                    TextButton(
                        onClick = actions.onUp,
                        enabled = state.canUp,
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) {
                        Text("↑")
                    }
                    TextButton(
                        onClick = actions.onDown,
                        enabled = state.canDown,
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) {
                        Text("↓")
                    }
                }
                when (entry.status) {
                    QueueStatus.QUEUED -> {
                        Button(
                            onClick = actions.onCancel,
                            modifier = Modifier.height(34.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp)
                        ) {
                            Text("Cancel")
                        }
                    }
                    QueueStatus.DOWNLOADING -> {
                        Button(
                            onClick = actions.onPause,
                            modifier = Modifier.height(34.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp)
                        ) {
                            Text("Pause")
                        }
                        Spacer(Modifier.width(6.dp))
                        TextButton(onClick = actions.onCancel) {
                            Text("Cancel")
                        }
                    }
                    QueueStatus.PAUSED -> {
                        Button(
                            onClick = actions.onResume,
                            modifier = Modifier.height(34.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp)
                        ) {
                            Text("Resume")
                        }
                        Spacer(Modifier.width(6.dp))
                        TextButton(onClick = actions.onCancel) {
                            Text("Cancel")
                        }
                    }
                    QueueStatus.FAILED -> {
                        Button(
                            onClick = actions.onRetry,
                            modifier = Modifier.height(34.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp)
                        ) {
                            Text("Retry")
                        }
                        Spacer(Modifier.width(6.dp))
                        TextButton(onClick = actions.onCancel) {
                            Text("Remove")
                        }
                    }
                    QueueStatus.DONE -> {
                        Button(
                            onClick = actions.onPlay,
                            modifier = Modifier.height(34.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp)
                        ) {
                            Text(if (state.isPlaying) "Stop" else "Play")
                        }
                        Spacer(Modifier.width(6.dp))
                        if (entry.mode == DownloadMode.VIDEO) {
                            TextButton(
                                onClick = actions.onConvert,
                                enabled = !state.converting
                            ) {
                                Text(if (state.converting) "Converting…" else "To MP3")
                            }
                        }
                        TextButton(onClick = actions.onCancel) {
                            Text("Remove")
                        }
                    }
                    else -> {
                        TextButton(onClick = actions.onCancel) {
                            Text("Remove")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultRow(
    item: SongResult,
    state: ResultRowState,
    actions: ResultRowActions
) {
    val preview = state.preview
    var btnRect by remember { mutableStateOf(Rect.Zero) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(if (state.compact) 5.dp else 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = state.selected, onCheckedChange = { actions.onToggle() })
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        item.title,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = if (state.compact) 1 else 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    val meta = buildString {
                        val source = item.source.ifBlank { sourceLabelForUrl(item.url) }
                        if (source.isNotBlank()) append(source)
                        if (item.uploader.isNotBlank()) {
                            if (isNotEmpty()) append(" · ")
                            append(item.uploader)
                        }
                        val dur = formatDuration(item.duration)
                        if (dur.isNotEmpty()) {
                            if (isNotEmpty()) append(" · ")
                            append(dur)
                        }
                        if (item.kind == "playlist") {
                            if (isNotEmpty()) append(" · ")
                            append("playlist")
                        }
                    }
                    if (meta.isNotEmpty()) {
                        Text(
                            meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (preview.active) {
                        Spacer(Modifier.height(4.dp))
                        when {
                            preview.loading || preview.playing -> {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (preview.playing && state.meterOn) {
                                        LevelBars(level = state.level, active = true)
                                        Spacer(Modifier.width(6.dp))
                                    }
                                    if (preview.playing) {
                                        LinearProgressIndicator(
                                            progress = { preview.progress },
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(3.dp)
                                        )
                                    } else {
                                        LinearProgressIndicator(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(3.dp)
                                        )
                                    }
                                }
                            }
                            preview.error != null -> {
                                Text(
                                    "Preview failed: ${preview.error}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = actions.onPreview,
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) {
                    Text(if (preview.loading || preview.playing) "Stop" else "Play")
                }
                TextButton(
                    onClick = actions.onShare,
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) {
                    Text("Share")
                }
                if (item.kind != "playlist") {
                    TextButton(
                        onClick = actions.onLyrics,
                        modifier = Modifier.height(34.dp),
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) {
                        Text("Lyrics")
                    }
                }
                val label = when {
                    item.kind == "playlist" -> "Open"
                    state.queuedStatus == QueueStatus.QUEUED -> "Queued"
                    state.queuedStatus == QueueStatus.DOWNLOADING -> "Downloading"
                    state.queuedStatus == QueueStatus.PAUSED -> "Paused"
                    state.queuedStatus == QueueStatus.DONE -> "Downloaded"
                    state.queuedStatus == QueueStatus.FAILED -> "Retry"
                    else -> "Download"
                }
                val blocked = state.queuedStatus == QueueStatus.QUEUED ||
                    state.queuedStatus == QueueStatus.DOWNLOADING ||
                    state.queuedStatus == QueueStatus.PAUSED
                PressScale {
                    Button(
                        onClick = { actions.onDownload(btnRect) },
                        enabled = !blocked,
                        modifier = Modifier
                            .height(34.dp)
                            .onGloballyPositioned { coords ->
                                btnRect = coords.boundsInRoot()
                            },
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Text(label)
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(
    entry: HistoryEntry,
    isPlaying: Boolean,
    compact: Boolean,
    onPlay: () -> Unit,
    onShare: () -> Unit,
    showCount: Int
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier.padding(if (compact) 6.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    entry.title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (compact) 1 else 2,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = buildString {
                    append(entrySource(entry))
                    if (entry.size > 0) append(" · ").append(formatByteSize(entry.size))
                    if (entry.date > 0) append(" · ").append(formatShortWhen(entry.date))
                    if (showCount > 1) append(" · saved $showCount times")
                }
                Text(
                    meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(4.dp))
            if (entry.url.isNotBlank()) {
                TextButton(
                    onClick = onShare,
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) {
                    Text("Share")
                }
            }
            Button(
                onClick = onPlay,
                modifier = Modifier.height(34.dp),
                contentPadding = PaddingValues(horizontal = 10.dp)
            ) {
                Text(if (isPlaying) "Stop" else "Play")
            }
        }
    }
}
