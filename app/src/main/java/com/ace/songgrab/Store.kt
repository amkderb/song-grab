package com.ace.songgrab

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Small storage helpers shared by the screens: recent searches, preview
 * history, favorites (things grabbed more than once), and network state.
 * Everything lives in the same "songgrab" SharedPreferences file.
 */

fun prefsOf(context: Context): SharedPreferences =
    context.getSharedPreferences("songgrab", Context.MODE_PRIVATE)

fun isOnline(context: Context): Boolean {
    return try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (_: Exception) {
        false
    }
}

fun songToJson(s: SongResult): JSONObject = JSONObject().apply {
    put("url", s.url)
    put("title", s.title)
    put("uploader", s.uploader)
    put("duration", s.duration)
    put("direct", s.direct)
    s.ext?.let { put("ext", it) }
    s.mime?.let { put("mime", it) }
    put("kind", s.kind)
    put("source", s.source)
}

fun songFromJson(o: JSONObject): SongResult = SongResult(
    url = o.optString("url"),
    title = o.optString("title"),
    uploader = o.optString("uploader"),
    duration = o.optLong("duration"),
    direct = o.optBoolean("direct", false),
    ext = o.optString("ext").takeIf { it.isNotBlank() },
    mime = o.optString("mime").takeIf { it.isNotBlank() },
    kind = o.optString("kind").ifBlank { "audio" },
    source = o.optString("source")
)

fun loadRecentSearches(prefs: SharedPreferences): List<String> {
    val raw = prefs.getString("recent_searches", null) ?: return emptyList()
    return try {
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            arr.optString(i).takeIf { it.isNotBlank() }
        }
    } catch (_: Exception) {
        emptyList()
    }
}

fun addRecentSearch(prefs: SharedPreferences, query: String): List<String> {
    val q = query.trim()
    if (q.isEmpty()) return loadRecentSearches(prefs)
    val old = loadRecentSearches(prefs).filter { !it.equals(q, ignoreCase = true) }
    val updated = (listOf(q) + old).take(12)
    val arr = JSONArray()
    for (item in updated) arr.put(item)
    prefs.edit().putString("recent_searches", arr.toString()).apply()
    return updated
}

fun clearRecentSearches(prefs: SharedPreferences) {
    prefs.edit().remove("recent_searches").apply()
}

fun loadPreviewHistory(prefs: SharedPreferences): List<SongResult> {
    val raw = prefs.getString("preview_history", null) ?: return emptyList()
    return try {
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val obj = arr.optJSONObject(i) ?: return@mapNotNull null
            val song = songFromJson(obj)
            if (song.url.isBlank()) null else song
        }
    } catch (_: Exception) {
        emptyList()
    }
}

fun recordPreviewHistory(prefs: SharedPreferences, item: SongResult): List<SongResult> {
    val old = loadPreviewHistory(prefs).filter { it.url != item.url }
    val updated = (listOf(item) + old).take(50)
    val arr = JSONArray()
    for (song in updated) arr.put(songToJson(song))
    prefs.edit().putString("preview_history", arr.toString()).apply()
    return updated
}

fun clearPreviewHistory(prefs: SharedPreferences) {
    prefs.edit().remove("preview_history").apply()
}

/** How many times each URL (or title, when url is missing) was saved. */
fun favoriteCounts(history: List<HistoryEntry>): Map<String, Int> {
    val counts = LinkedHashMap<String, Int>()
    for (entry in history) {
        val key = favoriteKey(entry)
        if (key.isBlank()) continue
        counts[key] = (counts[key] ?: 0) + 1
    }
    return counts
}

fun favoriteKey(entry: HistoryEntry): String {
    return if (entry.url.isNotBlank()) entry.url else entry.title.trim().lowercase()
}

/** Favorites: saved at least twice, newest download first. */
fun favoriteEntries(history: List<HistoryEntry>): List<HistoryEntry> {
    val counts = favoriteCounts(history)
    val seen = HashSet<String>()
    val out = ArrayList<HistoryEntry>()
    for (entry in history) {
        val key = favoriteKey(entry)
        if ((counts[key] ?: 0) >= 2 && seen.add(key)) {
            out.add(entry)
        }
    }
    return out
}

fun entrySource(entry: HistoryEntry): String {
    if (entry.source.isNotBlank()) return entry.source
    return sourceLabelForUrl(entry.url).ifBlank { "Other" }
}

fun formatDuration(seconds: Long): String {
    if (seconds <= 0) return ""
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%d:%02d", m, s)
    }
}

fun formatWhen(millis: Long): String {
    if (millis <= 0) return ""
    return SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(millis))
}

fun formatShortWhen(millis: Long): String {
    if (millis <= 0) return ""
    return SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(millis))
}

/** Accepts "90", "1:30", "01:02:03" and returns seconds (0 when empty/invalid). */
fun parseTimeInput(raw: String): Int {
    val text = raw.trim()
    if (text.isEmpty()) return 0
    val parts = text.split(":")
    return try {
        when (parts.size) {
            1 -> parts[0].toIntOrNull() ?: 0
            2 -> (parts[0].toIntOrNull() ?: 0) * 60 + (parts[1].toIntOrNull() ?: 0)
            3 -> (parts[0].toIntOrNull() ?: 0) * 3600 +
                (parts[1].toIntOrNull() ?: 0) * 60 + (parts[2].toIntOrNull() ?: 0)
            else -> 0
        }
    } catch (_: Exception) {
        0
    }.coerceAtLeast(0)
}

fun looksLikeLinkText(text: String): Boolean {
    val t = text.trim().lowercase()
    if (t.startsWith("http://") || t.startsWith("https://")) return true
    if (t.contains(" ")) return false
    val hosts = listOf(
        "youtube.com/", "www.youtube.com/", "m.youtube.com/", "music.youtube.com/", "youtu.be/",
        "soundcloud.com/", "www.soundcloud.com/", "m.soundcloud.com/", "on.soundcloud.com/",
        "bandcamp.com/", "www.bandcamp.com/", "media.ccc.de/",
        "archive.org/", "www.archive.org/", "jamendo.com/", "www.jamendo.com/"
    )
    return hosts.any { t.startsWith(it) }
}
