package com.ace.songgrab

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Improved lyrics lookup. The artist/title are cleaned from the file name or
 * the search result title first (extra words like "Official Video", "Lyrics",
 * "Prod. by ...", Arabic filler words and bracketed tags are stripped), then
 * several free public lyrics sources are tried (LRCLIB exact, LRCLIB search,
 * lyrics.ovh, LRCLIB by title only). Works for Arabic and English titles.
 */
data class LyricsHit(val text: String, val synced: Boolean, val source: String)

internal fun lyricsUrlEncode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

private fun lyricsHttpGet(url: String, timeoutMs: Int): String? {
    return try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "Sonar/2.6 (https://github.com/amkderb/song-grab)")
        conn.setRequestProperty("Accept", "application/json,text/plain,*/*")
        try {
            if (conn.responseCode !in 200..299) null
            else conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    } catch (_: Exception) {
        null
    }
}

/** Removes " - Topic", "VEVO", "Official" and similar channel suffixes. */
fun cleanArtistName(raw: String): String {
    var s = raw.trim()
    if (s.isEmpty()) return ""
    s = s.replace(Regex("(?i)\\s*-\\s*topic$"), "").trim()
    val stripped = s
        .replace(Regex("(?i)\\s+(vevo|official|official\\s+channel|official\\s+music|official\\s+audio|music|tv|records|label|channel)$"), "")
        .trim()
    return stripped.ifBlank { s }
}

fun isGenericUploader(name: String): Boolean {
    val n = name.trim().lowercase()
    if (n.isEmpty()) return true
    if (n == "unknown" || n == "unknown artist" || n == "various artists") return true
    if (n == "youtube" || n == "topic" || n.contains(" - topic")) return true
    if (n.contains("auto-generated") || n.contains("provided to youtube")) return true
    if (n.contains("various")) return true
    return false
}

/**
 * Cleans a song title: drops file extensions, track numbers, bracketed tags
 * ("(Official Video)", "[Lyrics]"), common English and Arabic filler words,
 * and any credit tail after " | ".
 */
fun cleanSongTitle(raw: String): String {
    var t = raw.trim()
    if (t.isEmpty()) return ""
    t = t.replace(Regex("\\.[A-Za-z0-9]{2,4}$"), "")
    t = t.replace(Regex("^\\s*\\d{1,3}[\\s._)-]+"), "")
    var prev = ""
    while (prev != t) {
        prev = t
        t = t.replace(Regex("\\([^)]*\\)|\\[[^\\]]*\\]|\\{[^}]*\\}"), " ")
    }
    if (t.contains(" | ")) t = t.substringBefore(" | ")
    t = t.replace(
        Regex(
            "(?i)\\b(official\\s*(music\\s*)?(video|audio|lyric(s)?(\\s*video)?)|music\\s*video|lyric\\s*video|visuali[sz]er|audio|video|hd|hq|4k|1080p|720p|explicit|clean|remaster(ed)?|clip\\s*officiel|full\\s*track|with\\s*lyrics)\\b"
        ),
        " "
    )
    t = t.replace(
        Regex("(كلمات|أغنية|اغنية|أغاني|اغاني|جديد|جديدة|حصريا|حصري|فيديو|كليب|فيديو كليب|توزيع|ميكس|رسمي|رسمية|بالكلمات)"),
        " "
    )
    t = t.replace(Regex("(?i)\\s*[-\\[(]?\\s*(feat\\.?|ft\\.?|featuring)\\s+.*$"), " ")
    t = t.replace(Regex("(?i)\\s+(prod\\.?|produced)\\s+by\\s+.*$"), " ")
    t = t.replace(Regex("\\s+"), " ").trim()
    t = t.trim('-', '|', '–', '—', ':', '.').trim()
    return t
}

/** Splits "Artist - Title", "Artist – Title" or "Artist — Title". */
fun splitArtistTitle(title: String): Pair<String, String>? {
    val m = Regex("\\s+[-–—]\\s+").find(title) ?: return null
    val left = title.substring(0, m.range.first).trim()
    val right = title.substring(m.range.last + 1).trim()
    if (left.isBlank() || right.isBlank()) return null
    return Pair(left, right)
}

/**
 * The clean (artist, title) pair for lyrics lookup. Only the song name is
 * sent, never the whole file name or extra words. The uploader is used as the
 * artist when it looks like a real artist name; otherwise the left side of
 * "Artist - Title" is used, and the right side is the song name.
 */
fun bestLyricsArtistTitle(item: SongResult): Pair<String, String> {
    val rawUploader = cleanArtistName(item.uploader)
    var artist = rawUploader
    var title = cleanSongTitle(item.title)
    val split = splitArtistTitle(title)
    if (split != null) {
        val left = split.first
        val right = split.second
        val up = rawUploader.lowercase()
        val leftLower = left.lowercase()
        val rightLower = right.lowercase()
        val leftIsArtist = up.isNotBlank() && (up == leftLower || up.contains(leftLower) || leftLower.contains(up))
        val rightIsArtist = up.isNotBlank() && (up == rightLower || up.contains(rightLower) || rightLower.contains(up))
        title = when {
            leftIsArtist && !rightIsArtist -> right
            rightIsArtist && !leftIsArtist -> {
                artist = right
                left
            }
            isGenericUploader(rawUploader) -> {
                artist = left
                right
            }
            else -> right
        }
    }
    if (isGenericUploader(artist)) artist = ""
    val finalTitle = title.ifBlank { cleanSongTitle(item.title) }
    return Pair(artist.ifBlank { "Unknown" }, finalTitle)
}

/** Parses a batch line ("Artist - Title" or just a song name) for lyrics. */
fun cleanSongLineForLyrics(line: String): Pair<String, String> {
    val cleaned = cleanSongTitle(line)
    val split = splitArtistTitle(cleaned)
    return if (split != null) Pair(cleanArtistName(split.first), split.second)
    else Pair("", cleaned)
}

private fun lrclibFromObject(body: String): LyricsHit? {
    return try {
        val o = JSONObject(body)
        if (o.optBoolean("instrumental", false)) return null
        val synced = o.optString("syncedLyrics").takeIf { it.isNotBlank() }
        val plain = o.optString("plainLyrics").takeIf { it.isNotBlank() }
        when {
            synced != null -> LyricsHit(synced, true, "LRCLIB")
            plain != null -> LyricsHit(plain, false, "LRCLIB")
            else -> null
        }
    } catch (_: Exception) {
        null
    }
}

private fun lrclibPick(body: String, query: String): LyricsHit? {
    return try {
        if (body.trim().startsWith("{")) return lrclibFromObject(body)
        val arr = JSONArray(body)
        val q = query.lowercase()
        var best: LyricsHit? = null
        var bestScore = -1
        for (i in 0 until minOf(arr.length(), 8)) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optBoolean("instrumental", false)) continue
            val synced = o.optString("syncedLyrics").takeIf { it.isNotBlank() }
            val plain = o.optString("plainLyrics").takeIf { it.isNotBlank() }
            if (synced == null && plain == null) continue
            val tn = o.optString("trackName")
            val an = o.optString("artistName")
            var score = 0
            if (tn.isNotBlank() && tn.equals(query, true)) score += 3
            if (tn.isNotBlank() && q.contains(tn.lowercase())) score += 1
            if (an.isNotBlank() && q.contains(an.lowercase())) score += 2
            val hit = if (synced != null) LyricsHit(synced, true, "LRCLIB") else LyricsHit(plain!!, false, "LRCLIB")
            if (score > bestScore) {
                bestScore = score
                best = hit
            }
        }
        best
    } catch (_: Exception) {
        null
    }
}

private fun lrclibSearch(query: String): LyricsHit? {
    if (query.isBlank()) return null
    val body = lyricsHttpGet("https://lrclib.net/api/search?q=" + lyricsUrlEncode(query), 6500) ?: return null
    return lrclibPick(body, query)
}

private fun lyricsOvh(artist: String, title: String): LyricsHit? {
    if (title.isBlank()) return null
    val a = artist.ifBlank { "Unknown" }
    val body = lyricsHttpGet(
        "https://api.lyrics.ovh/v1/" + lyricsUrlEncode(a) + "/" + lyricsUrlEncode(title),
        6500
    ) ?: return null
    val lyrics = try {
        JSONObject(body).optString("lyrics")
    } catch (_: Exception) {
        ""
    }
    if (lyrics.isBlank()) return null
    return LyricsHit(lyrics.replace(Regex("\\r\\n?"), "\n").trim(), false, "lyrics.ovh")
}

/** Tries every free source with only the clean artist and title. Blocking: call on IO. */
fun lookupLyrics(artist: String, title: String): LyricsHit? {
    val t = cleanSongTitle(title)
    val a = cleanArtistName(artist)
    if (t.isBlank()) return null
    val hasArtist = a.isNotBlank() && !a.equals("Unknown", true)
    if (hasArtist) {
        val exact = lyricsHttpGet(
            "https://lrclib.net/api/get?artist_name=" + lyricsUrlEncode(a) + "&track_name=" + lyricsUrlEncode(t),
            6000
        )
        if (exact != null) lrclibPick(exact, "$a $t")?.let { return it }
    }
    lrclibSearch("$a $t".trim())?.let { return it }
    if (hasArtist) {
        lyricsOvh(a, t)?.let { return it }
    }
    lrclibSearch(t)?.let { return it }
    if (hasArtist) {
        lrclibSearch("$a $t lyrics")?.let { return it }
    }
    lyricsOvh("", t)?.let { return it }
    return null
}

private fun stripLrcTimestamps(text: String): String {
    val lines = text.replace(Regex("\\r\\n?"), "\n").split('\n')
    val out = ArrayList<String>()
    for (raw in lines) {
        val cleaned = raw.replace(Regex("\\[\\d{1,2}:\\d{2}([.:]\\d{1,3})?]"), "").trim()
        out.add(cleaned)
    }
    return out.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
}

/** Display lyrics for the Lyrics dialog: clean artist/title, LRC timestamps stripped. */
fun fetchLyricsSmart(artist: String, title: String): String {
    val hit = lookupLyrics(artist, title)
        ?: throw IOException("No lyrics found for \"$title\"" + if (artist.isNotBlank() && !artist.equals("Unknown", true)) " by $artist" else "")
    return if (hit.synced) stripLrcTimestamps(hit.text) else hit.text
}
