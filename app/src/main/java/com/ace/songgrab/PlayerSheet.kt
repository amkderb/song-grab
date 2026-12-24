package com.ace.songgrab

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.content.SharedPreferences
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.sin

internal data class LyricLine(val timeMs: Long, val text: String)

private fun formatMs(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(java.util.Locale.US, "%d:%02d", m, s)
}

/**
 * 2.9: real LRC timestamps are kept (a line with several tags gets one entry
 * per tag). A plain-lyrics text with no [mm:ss] tags comes back with timeMs
 * = -1 for every line so the panel shows it without pretending to be synced.
 */
internal fun parseTimedLyrics(raw: String): List<LyricLine> {
    val lrc = Regex("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?]")
    val rawLines = raw.replace(Regex("\\r\\n?"), "\n").lines().map { it.trim() }.filter { it.isNotEmpty() }
    val timed = ArrayList<LyricLine>()
    val plain = ArrayList<String>()
    for (line in rawLines) {
        val stamps = ArrayList<Long>()
        var lastEnd = 0
        for (m in lrc.findAll(line)) {
            val mm = m.groupValues[1].toLongOrNull() ?: 0L
            val ss = m.groupValues[2].toLongOrNull() ?: 0L
            val frac = m.groupValues[3]
            val extra = when {
                frac.isEmpty() -> 0L
                frac.length == 1 -> frac.toLong() * 100
                frac.length == 2 -> frac.toLong() * 10
                else -> frac.take(3).toLong()
            }
            stamps.add(mm * 60000L + ss * 1000L + extra)
            lastEnd = m.range.last + 1
        }
        if (stamps.isNotEmpty()) {
            val text = line.substring(lastEnd).trim()
            if (text.isNotEmpty()) {
                for (t in stamps) timed.add(LyricLine(t, text))
            }
        } else {
            val tag = line.startsWith("[") && line.endsWith("]")
            if (!tag) plain.add(line)
        }
    }
    if (timed.isNotEmpty()) return timed.sortedBy { it.timeMs }
    if (plain.isEmpty()) return emptyList()
    return plain.map { LyricLine(-1L, it) }
}

/**
 * 2.9: how far the synced lyrics have to move to line up with the actual
 * audio. A track that opens with an instrumental intro is longer than the
 * lyric sheet assumes, so the last line lands well before the track ends;
 * the gap past a normal song tail is the intro length. An LRCLIB offset, when
 * the service gives one, wins.
 */
internal fun computeLyricShift(lines: List<LyricLine>, durationMs: Long, lrcOffsetMs: Long = 0L): Long {
    val timed = lines.filter { it.timeMs >= 0L }
    if (timed.isEmpty() || durationMs <= 0L) return 0L
    if (lrcOffsetMs != 0L) return lrcOffsetMs
    val last = timed.last().timeMs
    val tail = (durationMs * 0.05).toLong().coerceIn(2500L, 12000L)
    val gap = durationMs - last
    return if (gap > tail + 6000L) gap - tail else 0L
}

internal fun lyricOffsetFor(prefs: SharedPreferences, url: String?): Long {
    if (url.isNullOrBlank()) return 0L
    return try {
        val raw = prefs.getString("lyric_offsets", null) ?: return 0L
        JSONObject(raw).optLong(url, 0L)
    } catch (_: Exception) {
        0L
    }
}

internal fun saveLyricOffset(prefs: SharedPreferences, url: String?, ms: Long) {
    if (url.isNullOrBlank()) return
    try {
        val raw = prefs.getString("lyric_offsets", null)
        val root = try {
            if (raw.isNullOrBlank()) JSONObject() else JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
        if (ms == 0L) root.remove(url) else root.put(url, ms)
        prefs.edit().putString("lyric_offsets", root.toString()).apply()
    } catch (_: Exception) {
    }
}

private fun signedSeconds(ms: Long): String {
    val sign = if (ms >= 0) "+" else "-"
    val a = kotlin.math.abs(ms)
    return String.format(java.util.Locale.US, "%s%d.%d", sign, a / 1000L, (a % 1000L) / 100L)
}

@Composable
fun NowPlayingSheet(onClose: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { prefsOf(context) }
    val scope = rememberCoroutineScope()
    val track = PlayerHub.current
    val duration = PlayerHub.durationMs.coerceAtLeast(1L)
    val pos = PlayerHub.positionMs.coerceIn(0L, duration)
    var dragging by remember { mutableStateOf(false) }
    var dragPos by remember { mutableStateOf(0L) }
    var scrubWidth by remember { mutableStateOf(1) }
    var showLyrics by remember { mutableStateOf(false) }
    var lyrics by remember { mutableStateOf<String?>(null) }
    var lyricsSynced by remember { mutableStateOf(false) }
    var lyricHitOffset by remember { mutableStateOf(0L) }
    var lyricOffset by remember(track?.url) { mutableStateOf(lyricOffsetFor(prefs, track?.url)) }
    var lyricsLoading by remember { mutableStateOf(false) }
    var lyricsError by remember { mutableStateOf<String?>(null) }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    val listState = rememberLazyListState()

    val displayed = if (dragging) dragPos else pos
    val progress = (displayed.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    val playMorph by animateFloatAsState(
        targetValue = if (PlayerHub.isPlaying) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 420f),
        label = "playPauseMorph"
    )
    val thumbScale by animateFloatAsState(
        targetValue = if (dragging) 1.4f else 1f,
        animationSpec = spring(dampingRatio = 0.42f, stiffness = 520f),
        label = "scrubberSpring"
    )
    val infinite = rememberInfiniteTransition(label = "nowPlayingMotion")
    val glow by infinite.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(tween(1500), RepeatMode.Reverse),
        label = "glow"
    )
    val wavePhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
        label = "wavePhase"
    )

    LaunchedEffect(PlayerHub.sleepEndMs) {
        while (PlayerHub.sleepEndMs > 0L) {
            nowMs = System.currentTimeMillis()
            delay(500)
        }
        nowMs = System.currentTimeMillis()
    }

    fun loadLyrics() {
        val t = track ?: return
        lyricsLoading = true
        lyricsError = null
        lyrics = null
        lyricsSynced = false
        lyricHitOffset = 0L
        scope.launch {
            try {
                val pair = lyricsArtistTitle(
                    SongResult(url = t.url, title = t.title, uploader = t.artist, duration = 0)
                )
                val hit = withContext(Dispatchers.IO) { fetchLyricsHit(pair.first, pair.second) }
                if (hit == null) {
                    lyricsError = "No lyrics found for this song"
                } else {
                    lyrics = hit.text
                    lyricsSynced = hit.synced
                    lyricHitOffset = hit.offsetMs
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lyricsError = describeErrorText(e)
            } finally {
                lyricsLoading = false
            }
        }
    }

    val accent = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val sleepLeft = if (PlayerHub.sleepEndMs > 0L) (PlayerHub.sleepEndMs - nowMs).coerceAtLeast(0L) else 0L

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        accent.copy(alpha = 0.18f),
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.background
                    )
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onClose) {
                    Text("Close")
                }
                Text(
                    "Now playing",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center
                )
                TextButton(onClick = { PlayerHub.addBookmark() }) {
                    Text("Add bookmark")
                }
            }

            Text(
                track?.title?.ifBlank { "Nothing playing" } ?: "Nothing playing",
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                track?.artist?.ifBlank { if (track?.local == true) "Saved file" else "Preview" } ?: "",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (PlayerHub.errorText != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    PlayerHub.errorText.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            // Pulsing glow behind the sonar rings and the live spectrum
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(232.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val base = size.minDimension * 0.40f
                    val pulse = 0.9f + 0.1f * glow
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                accent.copy(alpha = 0.35f * glow),
                                accent.copy(alpha = 0.10f * glow),
                                Color.Transparent
                            ),
                            center = Offset(cx, cy),
                            radius = base * 1.45f * pulse
                        ),
                        radius = base * 1.45f * pulse,
                        center = Offset(cx, cy)
                    )
                    val rings = 4
                    for (i in 0 until rings) {
                        val r = base * (0.34f + i * 0.17f) * pulse
                        drawCircle(
                            color = accent.copy(alpha = (0.75f - i * 0.16f) * (0.6f + 0.4f * glow)),
                            radius = r,
                            center = Offset(cx, cy),
                            style = Stroke(width = (3.5f - i * 0.4f).dp.toPx())
                        )
                    }
                    drawCircle(color = accent, radius = base * 0.11f, center = Offset(cx, cy))

                    // Live spectrum bars along the bottom of the art area
                    val bands = 16
                    val barGap = 5.dp.toPx()
                    val totalW = size.width * 0.82f
                    val barW = (totalW - barGap * (bands - 1)) / bands
                    val startX = (size.width - totalW) / 2f
                    val baseY = size.height - 6.dp.toPx()
                    val maxH = 54.dp.toPx()
                    val live = PlayerHub.spectrum
                    val anyLive = live.any { it > 0.03f }
                    for (i in 0 until bands) {
                        val band = if (anyLive) live.getOrElse(i) { 0f }
                        else {
                            val p = (wavePhase + i * 0.07f) % 1f
                            (0.18f + 0.55f * abs(sin(p * Math.PI * 2f)).toFloat()) *
                                (if (PlayerHub.isPlaying) 1f else 0.45f)
                        }
                        val h = (baseY - maxH) * 0f + (14.dp.toPx() + maxH * band.coerceIn(0f, 1f))
                        val left = startX + i * (barW + barGap)
                        drawRoundRect(
                            color = accent.copy(alpha = 0.85f),
                            topLeft = Offset(left, baseY - h),
                            size = Size(barW, h),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(barW / 2f)
                        )
                    }
                }
            }

            // Scrubber: waveform bars, A-B region, springy draggable thumb
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .onSizeChanged { scrubWidth = it.width.coerceAtLeast(1) }
                    .semantics { contentDescription = "Scrubber" }
                    .pointerInput(duration) {
                        detectTapGestures(
                            onTap = { offset ->
                                val target = ((offset.x / scrubWidth) * duration).toLong().coerceIn(0L, duration)
                                dragging = false
                                dragPos = target
                                PlayerHub.seekTo(target)
                            }
                        )
                    }
                    .pointerInput(duration) {
                        detectDragGestures(
                            onDragStart = { offset ->
                                dragging = true
                                dragPos = ((offset.x / scrubWidth) * duration).toLong().coerceIn(0L, duration)
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                dragPos = ((change.position.x / scrubWidth) * duration).toLong().coerceIn(0L, duration)
                            },
                            onDragEnd = {
                                dragging = false
                                PlayerHub.seekTo(dragPos)
                            },
                            onDragCancel = { dragging = false }
                        )
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val bars = 56
                    val cy = h / 2f
                    val seed = (track?.url ?: "sonar").hashCode()
                    val aFrac = if (PlayerHub.abStartMs >= 0) (PlayerHub.abStartMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f) else -1f
                    val bFrac = if (PlayerHub.abEndMs > PlayerHub.abStartMs && PlayerHub.abEndMs > 0) (PlayerHub.abEndMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f) else -1f
                    if (aFrac >= 0f && bFrac > aFrac) {
                        drawRect(
                            color = accent.copy(alpha = 0.18f),
                            topLeft = Offset(w * aFrac, 0f),
                            size = Size(w * (bFrac - aFrac), h)
                        )
                    }
                    val barW = w / bars
                    for (i in 0 until bars) {
                        val frac = (i + 0.5f) / bars
                        val wave = abs(sin((i * 0.61f + (seed % 17)) * 0.9f))
                        val wave2 = abs(sin((i * 0.23f + (seed % 7)) * 1.7f))
                        val bh = (h * (0.16f + 0.62f * (0.6f * wave + 0.4f * wave2)))
                        val played = frac <= progress
                        drawRoundRect(
                            color = if (played) accent else muted.copy(alpha = 0.35f),
                            topLeft = Offset(i * barW + barW * 0.18f, cy - bh / 2f),
                            size = Size(barW * 0.64f, bh),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(barW * 0.32f)
                        )
                    }
                    val thumbX = (w * progress).coerceIn(0f, w)
                    val radius = 8.dp.toPx() * thumbScale
                    drawCircle(color = accent.copy(alpha = 0.25f), radius = radius * 2.1f, center = Offset(thumbX, cy))
                    drawCircle(color = accent, radius = radius, center = Offset(thumbX, cy))
                    drawCircle(color = Color.Black, radius = radius * 0.42f, center = Offset(thumbX, cy))
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    formatMs(displayed),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.weight(1f))
                Text(
                    formatMs(if (duration > 1L) duration else 0L),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(8.dp))

            // Transport controls with the play/pause morph
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { PlayerHub.toggleShuffle() }) {
                    Text(if (PlayerHub.shuffle) "Shuffle on" else "Shuffle")
                }
                TextButton(onClick = { PlayerHub.previous() }) {
                    Text("Prev")
                }
                TextButton(onClick = { PlayerHub.skipBy(-10000L) }) {
                    Text("-10s")
                }
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .semantics { contentDescription = if (PlayerHub.isPlaying) "Pause" else "Play" }
                        .background(accent, RoundedCornerShape(50))
                        .clickable { PlayerHub.togglePause() },
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(44.dp)) {
                        val w = size.width
                        val h = size.height
                        val m = playMorph
                        fun lerp(a: Float, b: Float) = a + (b - a) * m
                        // Left shape: left half of the play triangle morphs to the left bar
                        val left = Path().apply {
                            moveTo(lerp(0.32f, 0.30f) * w, lerp(0.18f, 0.20f) * h)
                            lineTo(lerp(0.32f, 0.30f) * w, lerp(0.82f, 0.80f) * h)
                            lineTo(lerp(0.46f, 0.44f) * w, lerp(0.50f, 0.80f) * h)
                            lineTo(lerp(0.46f, 0.44f) * w, lerp(0.50f, 0.20f) * h)
                            close()
                        }
                        // Right shape: right tip of the triangle morphs to the right bar
                        val right = Path().apply {
                            moveTo(lerp(0.46f, 0.56f) * w, lerp(0.34f, 0.20f) * h)
                            lineTo(lerp(0.46f, 0.56f) * w, lerp(0.66f, 0.80f) * h)
                            lineTo(lerp(0.76f, 0.70f) * w, lerp(0.50f, 0.80f) * h)
                            lineTo(lerp(0.76f, 0.70f) * w, lerp(0.50f, 0.20f) * h)
                            close()
                        }
                        drawPath(left, color = Color.Black)
                        drawPath(right, color = Color.Black)
                    }
                }
                TextButton(onClick = { PlayerHub.skipBy(10000L) }) {
                    Text("+10s")
                }
                TextButton(onClick = { PlayerHub.next() }) {
                    Text("Next")
                }
                TextButton(onClick = { PlayerHub.cycleRepeat() }) {
                    Text(
                        when (PlayerHub.repeatMode) {
                            1 -> "Repeat all"
                            2 -> "Repeat one"
                            else -> "Repeat"
                        }
                    )
                }
            }

            // A-B repeat
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { PlayerHub.setA() }) {
                    Text("Set A")
                }
                TextButton(onClick = { PlayerHub.setB() }) {
                    Text("Set B")
                }
                if (PlayerHub.abStartMs >= 0) {
                    TextButton(onClick = { PlayerHub.clearAB() }) {
                        Text("Clear A-B")
                    }
                }
                Text(
                    buildString {
                        if (PlayerHub.abStartMs >= 0) append("A ").append(formatMs(PlayerHub.abStartMs))
                        if (PlayerHub.abEndMs > PlayerHub.abStartMs && PlayerHub.abEndMs > 0) {
                            append("  B ").append(formatMs(PlayerHub.abEndMs))
                            append("  looping")
                        } else if (PlayerHub.abStartMs >= 0) {
                            append("  tap Set B")
                        } else {
                            append("A-B repeat off")
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Speed (pitch preserved) and sleep timer with fade
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(onClick = {
                    val next = PlayerFx.nextSpeed()
                    PlayerFx.save(prefs)
                    PlayerHub.updateSpeed(next)
                }) {
                    Text("${PlayerFx.speed}x")
                }
                Spacer(Modifier.width(6.dp))
                OutlinedButton(onClick = { PlayerHub.togglePitchPreserved() }) {
                    Text(if (PlayerHub.pitchPreserved) "Pitch kept" else "Pitch shifts")
                }
                Spacer(Modifier.width(6.dp))
                OutlinedButton(onClick = { PlayerHub.setSleepMinutes(15) }) {
                    Text(if (sleepLeft > 0L) "Sleep ${formatMs(sleepLeft)}" else "Sleep 15m")
                }
                Spacer(Modifier.width(6.dp))
                OutlinedButton(onClick = { PlayerHub.setSleepMinutes(0) }) {
                    Text("Sleep off")
                }
                Spacer(Modifier.width(6.dp))
                OutlinedButton(onClick = { PlayerHub.toggleFadeOut() }) {
                    Text(if (PlayerHub.fadeOut) "Fade on" else "Fade off")
                }
            }

            // Bookmarks
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Bookmarks",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(6.dp))
                if (PlayerHub.bookmarks.isEmpty()) {
                    Text(
                        "none yet",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                for (ms in PlayerHub.bookmarks) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { PlayerHub.jumpBookmark(ms) }) {
                            Text(formatMs(ms))
                        }
                        TextButton(onClick = { PlayerHub.deleteBookmark(ms) }) {
                            Text("x")
                        }
                    }
                }
            }

            // Lyrics with synced highlight, auto-aligned to the track length
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = {
                    showLyrics = !showLyrics
                    if (showLyrics && lyrics == null && !lyricsLoading) loadLyrics()
                }) {
                    Text(if (showLyrics) "Hide lyrics" else "Lyrics")
                }
            }
            if (showLyrics) {
                // 2.9: manual lyric offset, +/- 0.5s at a time, saved per track
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(onClick = {
                        val next = (lyricOffset - 500L).coerceIn(-30000L, 30000L)
                        lyricOffset = next
                        saveLyricOffset(prefs, track?.url, next)
                    }) {
                        Text("Lyric -0.5s")
                    }
                    Spacer(Modifier.width(6.dp))
                    OutlinedButton(onClick = {
                        val next = (lyricOffset + 500L).coerceIn(-30000L, 30000L)
                        lyricOffset = next
                        saveLyricOffset(prefs, track?.url, next)
                    }) {
                        Text("Lyric +0.5s")
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Lyric offset ${signedSeconds(lyricOffset)}s",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (lyricOffset != 0L) {
                        Spacer(Modifier.width(6.dp))
                        TextButton(onClick = {
                            lyricOffset = 0L
                            saveLyricOffset(prefs, track?.url, 0L)
                        }) {
                            Text("Reset offset")
                        }
                    }
                }
                when {
                    lyricsLoading -> Text(
                        "Looking up lyrics…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    lyricsError != null -> Column {
                        Text(
                            lyricsError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        TextButton(onClick = { loadLyrics() }) {
                            Text("Try again")
                        }
                    }
                    lyrics != null -> {
                        val lines = remember(lyrics) {
                            parseTimedLyrics(lyrics.orEmpty())
                        }
                        val timedLyrics = lines.isNotEmpty() && lines.first().timeMs >= 0L
                        val autoShift = remember(lines, duration, lyricHitOffset) {
                            computeLyricShift(lines, duration, lyricHitOffset)
                        }
                        if (timedLyrics && autoShift != 0L) {
                            Text(
                                "Auto-aligned ${signedSeconds(autoShift)}s to the track",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        val totalShift = autoShift + lyricOffset
                        val shifted = remember(lines, totalShift) {
                            lines.map { if (it.timeMs >= 0L) it.copy(timeMs = (it.timeMs + totalShift).coerceAtLeast(0L)) else it }
                        }
                        val currentIndex = remember(shifted, pos, timedLyrics) {
                            if (!timedLyrics || shifted.isEmpty()) -1
                            else shifted.indexOfLast { it.timeMs <= pos }.coerceAtLeast(0)
                        }
                        LaunchedEffect(currentIndex, timedLyrics) {
                            if (timedLyrics && currentIndex >= 0) {
                                try {
                                    listState.animateScrollToItem((currentIndex - 2).coerceAtLeast(0))
                                } catch (_: Exception) {
                                }
                            }
                        }
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(210.dp)
                        ) {
                            itemsIndexed(shifted) { index, line ->
                                val activeLine = timedLyrics && index == currentIndex
                                Text(
                                    line.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (activeLine) FontWeight.Bold else FontWeight.Normal,
                                    color = if (activeLine) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 3.dp)
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
