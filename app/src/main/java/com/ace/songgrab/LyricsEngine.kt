package com.ace.songgrab

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale

/**
 * 2.8 lyrics engine.
 *
 * Lookup is careful about what the free services expect and how they fail:
 *  - the query is cleaned hard before it is sent: brackets, emojis and
 *    symbols, Arabic diacritics and tatweel, "Official", feat, "Prod. by",
 *    extra words and punctuation are stripped, and shorter or transliterated
 *    variants are tried;
 *  - every request carries a proper Sonar User-Agent (LRCLIB asks for one and
 *    answers 400 when a query is invalid, e.g. an empty or odd track name);
 *  - a 400 is retried once with a shorter query, then the next free source is
 *    tried: LRCLIB exact, LRCLIB search, LRCLIB structured search, lyrics.ovh,
 *    lyrist, lyrics.ovh suggest;
 *  - every failure is swallowed so screens only ever show a friendly
 *    "No lyrics found for this song", never a raw HTTP 400;
 *  - successful lookups are kept in a small memory and on-disk cache so the
 *    same song is not requested again.
 */
data class LyricsHit(
    val text: String,
    val synced: Boolean,
    val source: String,
    val offsetMs: Long = 0L
)

internal const val LYRICS_USER_AGENT = "Sonar/2.9 (Android; https://github.com/amkderb/song-grab)"

internal fun lyricsUrlEncode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

private data class LyricsHttpResult(val code: Int, val body: String?)

private fun lyricsHttpGetFull(url: String, timeoutMs: Int): LyricsHttpResult {
    return try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.instanceFollowRedirects = true
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", LYRICS_USER_AGENT)
        conn.setRequestProperty("X-User-Agent", LYRICS_USER_AGENT)
        conn.setRequestProperty("Lrclib-Client", LYRICS_USER_AGENT)
        conn.setRequestProperty("Accept", "application/json,text/plain,*/*")
        conn.setRequestProperty("Accept-Language", "en,ar;q=0.8")
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = try {
                stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            } catch (_: Exception) {
                null
            }
            LyricsHttpResult(code, body)
        } finally {
            conn.disconnect()
        }
    } catch (_: Exception) {
        LyricsHttpResult(0, null)
    }
}

private fun lyricsHttpGet(url: String, timeoutMs: Int): String? {
    val res = lyricsHttpGetFull(url, timeoutMs)
    return if (res.code in 200..299) res.body else null
}

private fun politePause() {
    try {
        Thread.sleep(180)
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
    }
}

private val ARABIC_DIACRITICS = Regex("[\\u064B-\\u065F\\u0670\\u06D6-\\u06ED\\u0640]")
private val INVISIBLE_CHARS = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060\\uFEFF]")

fun stripLyricsNoise(raw: String): String {
    var s = raw.replace(INVISIBLE_CHARS, " ")
    s = s.replace(ARABIC_DIACRITICS, "")
    return s
}

fun normalizeArabicLetters(raw: String): String {
    return raw
        .replace('أ', 'ا')
        .replace('إ', 'ا')
        .replace('آ', 'ا')
        .replace('ٱ', 'ا')
        .replace('ة', 'ه')
        .replace('ى', 'ي')
        .replace('ئ', 'ي')
        .replace('ؤ', 'و')
}

/** Removes " - Topic", "VEVO", "Official" and similar channel suffixes. */
fun cleanArtistName(raw: String): String {
    var s = stripLyricsNoise(raw).trim()
    if (s.isEmpty()) return ""
    s = s.replace(Regex("(?i)\\s*-\\s*topic$"), "").trim()
    val stripped = s
        .replace(Regex("(?i)\\s+(vevo|official|official\\s+channel|official\\s+music|official\\s+audio|music|tv|records|label|channel)$"), "")
        .trim()
    return stripped.ifBlank { s }
}

fun isGenericUploader(name: String): Boolean {
    val n = name.trim().lowercase(Locale.ROOT)
    if (n.isEmpty()) return true
    if (n == "unknown" || n == "unknown artist" || n == "various artists") return true
    if (n == "youtube" || n == "topic" || n.contains(" - topic")) return true
    if (n.contains("auto-generated") || n.contains("provided to youtube")) return true
    if (n.contains("various")) return true
    return false
}

/**
 * Cleans a song title: drops file extensions, track numbers, bracketed tags
 * ("(Official Video)", "[Lyrics]"), emojis and symbols, common English and
 * Arabic filler words, Arabic diacritics, and any credit tail after " | ".
 */
fun cleanSongTitle(raw: String): String {
    var t = stripLyricsNoise(raw).trim()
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
    t = t.replace(Regex("(?i)\\s+lyrics\\s*$"), " ")
    t = t.replace(Regex("[^\\p{L}\\p{N}\\s\\-'’&.]"), " ")
    t = t.replace(Regex("\\s+"), " ").trim()
    t = t.trim('-', '|', '–', '—', ':', '.', '\'', '’', '&').trim()
    if (t.length > 90) t = t.take(90).trim()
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
        val up = rawUploader.lowercase(Locale.ROOT)
        val leftLower = left.lowercase(Locale.ROOT)
        val rightLower = right.lowercase(Locale.ROOT)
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

/**
 * Extra title guesses from the row metadata: the raw title, both sides of
 * "Artist - Title", and any English/transliterated name left in brackets.
 */
fun lyricsAlternateTitles(item: SongResult): List<String> {
    val out = LinkedHashSet<String>()
    val raw = stripLyricsNoise(item.title).trim()
    if (raw.isNotBlank()) out.add(raw)
    val cleaned = cleanSongTitle(item.title)
    if (cleaned.isNotBlank()) out.add(cleaned)
    val split = splitArtistTitle(raw)
    if (split != null) {
        out.add(cleanSongTitle(split.first))
        out.add(cleanSongTitle(split.second))
    }
    Regex("\\(([^)]{2,80})\\)|\\[([^\\]]{2,80})]").findAll(raw).forEach { m ->
        val inside = (m.groupValues[1].ifBlank { m.groupValues[2] }).trim()
        val low = inside.lowercase(Locale.ROOT)
        if (inside.isNotBlank() && !low.contains("official") && !low.contains("video") &&
            !low.contains("audio") && !low.contains("lyric") && !low.contains("clip")
        ) {
            out.add(cleanSongTitle(inside))
        }
    }
    return out.filter { it.isNotBlank() && it.length >= 2 }.distinct()
}

/** Parses a batch line ("Artist - Title" or just a song name) for lyrics. */
fun cleanSongLineForLyrics(line: String): Pair<String, String> {
    val cleaned = cleanSongTitle(line)
    val split = splitArtistTitle(cleaned)
    return if (split != null) Pair(cleanArtistName(split.first), split.second)
    else Pair("", cleaned)
}

private fun shortenTitle(t: String): String {
    val words = t.split(' ').filter { it.isNotBlank() }
    if (words.size <= 4) return t
    return words.take(4).joinToString(" ")
}

private fun queryVariants(
    artist: String,
    title: String,
    extraTitles: List<String> = emptyList()
): List<Pair<String, String>> {
    val out = LinkedHashSet<Pair<String, String>>()
    val baseArtist = cleanArtistName(artist)
    val hasArtist = baseArtist.isNotBlank() && !baseArtist.equals("Unknown", true)
    val titlePool = ArrayList<String>()
    titlePool.add(cleanSongTitle(title))
    for (extra in extraTitles) titlePool.add(cleanSongTitle(extra))
    val expanded = LinkedHashSet<String>()
    for (t in titlePool) {
        if (t.isBlank()) continue
        expanded.add(t)
        val norm = cleanSongTitle(normalizeArabicLetters(t))
        if (norm.isNotBlank() && !norm.equals(t, true)) expanded.add(norm)
        val short = shortenTitle(t)
        if (short.isNotBlank() && !short.equals(t, true)) expanded.add(short)
    }
    val artists = ArrayList<String>()
    if (hasArtist) {
        artists.add(baseArtist)
        val normA = cleanArtistName(normalizeArabicLetters(baseArtist))
        if (normA.isNotBlank() && !normA.equals(baseArtist, true)) artists.add(normA)
    }
    for (t in expanded) {
        for (a in artists) out.add(a to t)
        out.add("" to t)
    }
    return out.toList()
}

private fun lrclibFromObject(body: String): LyricsHit? {
    return try {
        val o = JSONObject(body)
        if (o.optBoolean("instrumental", false)) return null
        val synced = o.optString("syncedLyrics").takeIf { it.isNotBlank() }
        val plain = o.optString("plainLyrics").takeIf { it.isNotBlank() }
        val offset = o.optLong("offset", 0L)
        when {
            synced != null -> LyricsHit(synced, true, "LRCLIB", offset)
            plain != null -> LyricsHit(plain, false, "LRCLIB", offset)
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
        val q = query.lowercase(Locale.ROOT)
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
            if (tn.isNotBlank() && q.contains(tn.lowercase(Locale.ROOT))) score += 1
            if (an.isNotBlank() && q.contains(an.lowercase(Locale.ROOT))) score += 2
            // 2.9: prefer synced lyrics over plain when the match is close.
            if (synced != null) score += 1
            val offset = o.optLong("offset", 0L)
            val hit = if (synced != null) LyricsHit(synced, true, "LRCLIB", offset)
            else LyricsHit(plain!!, false, "LRCLIB", offset)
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

private fun lrclibGet(artist: String, title: String): LyricsHit? {
    if (artist.isBlank() || title.isBlank()) return null
    val url = "https://lrclib.net/api/get?artist_name=" + lyricsUrlEncode(artist) +
        "&track_name=" + lyricsUrlEncode(title)
    var res = lyricsHttpGetFull(url, 6500)
    if (res.code == 400) {
        val short = shortenTitle(title)
        if (short != title && short.isNotBlank()) {
            val retry = "https://lrclib.net/api/get?artist_name=" + lyricsUrlEncode(artist) +
                "&track_name=" + lyricsUrlEncode(short)
            res = lyricsHttpGetFull(retry, 6500)
        }
    }
    val body = res.body
    if (res.code !in 200..299 || body == null) return null
    return lrclibPick(body, "$artist $title")
}

private fun lrclibSearch(query: String): LyricsHit? {
    if (query.isBlank()) return null
    var res = lyricsHttpGetFull("https://lrclib.net/api/search?q=" + lyricsUrlEncode(query), 6500)
    if (res.code == 400) {
        val short = shortenTitle(query)
        if (short != query && short.isNotBlank()) {
            res = lyricsHttpGetFull("https://lrclib.net/api/search?q=" + lyricsUrlEncode(short), 6500)
        }
    }
    val body = res.body
    if (res.code !in 200..299 || body == null) return null
    return lrclibPick(body, query)
}

private fun lrclibStructured(artist: String, title: String): LyricsHit? {
    if (artist.isBlank() || title.isBlank()) return null
    var res = lyricsHttpGetFull(
        "https://lrclib.net/api/search?track_name=" + lyricsUrlEncode(title) +
            "&artist_name=" + lyricsUrlEncode(artist),
        6500
    )
    if (res.code == 400) {
        val short = shortenTitle(title)
        if (short != title && short.isNotBlank()) {
            res = lyricsHttpGetFull(
                "https://lrclib.net/api/search?track_name=" + lyricsUrlEncode(short) +
                    "&artist_name=" + lyricsUrlEncode(artist),
                6500
            )
        }
    }
    val body = res.body
    if (res.code !in 200..299 || body == null) return null
    return lrclibPick(body, "$artist $title")
}

private fun lyricsOvh(artist: String, title: String): LyricsHit? {
    if (title.isBlank()) return null
    val a = artist.trim().ifBlank { "Unknown" }
    var res = lyricsHttpGetFull(
        "https://api.lyrics.ovh/v1/" + lyricsUrlEncode(a) + "/" + lyricsUrlEncode(title),
        6500
    )
    if (res.code == 400) {
        val short = shortenTitle(title)
        if (short != title && short.isNotBlank()) {
            res = lyricsHttpGetFull(
                "https://api.lyrics.ovh/v1/" + lyricsUrlEncode(a) + "/" + lyricsUrlEncode(short),
                6500
            )
        }
    }
    val body = res.body
    if (res.code !in 200..299 || body == null) return null
    val lyrics = try {
        JSONObject(body).optString("lyrics")
    } catch (_: Exception) {
        ""
    }
    if (lyrics.isBlank()) return null
    return LyricsHit(lyrics.replace(Regex("\\r\\n?"), "\n").trim(), false, "lyrics.ovh")
}

private fun lyricsOvhSuggest(query: String): LyricsHit? {
    if (query.isBlank()) return null
    val res = lyricsHttpGetFull(
        "https://api.lyrics.ovh/suggest/" + lyricsUrlEncode(shortenTitle(query)),
        6500
    )
    val body = res.body
    if (res.code !in 200..299 || body == null) return null
    val data = try {
        JSONObject(body).optJSONArray("data")
    } catch (_: Exception) {
        null
    } ?: return null
    for (i in 0 until minOf(data.length(), 3)) {
        val o = data.optJSONObject(i) ?: continue
        val t = o.optString("title")
        val a = o.optJSONObject("artist")?.optString("name") ?: ""
        if (t.isBlank()) continue
        lyricsOvh(a, t)?.let { return it }
    }
    return null
}

private fun lyristLookup(song: String, artist: String): LyricsHit? {
    if (song.isBlank()) return null
    val a = artist.trim().ifBlank { "unknown" }
    val res = lyricsHttpGetFull(
        "https://lyrist.vercel.app/api/" + lyricsUrlEncode(song) + "/" + lyricsUrlEncode(a),
        6500
    )
    val body = res.body
    if (res.code !in 200..299 || body == null) return null
    val lyrics = try {
        JSONObject(body).optString("lyrics")
    } catch (_: Exception) {
        ""
    }
    if (lyrics.isBlank() || lyrics.contains("No lyrics found", true)) return null
    return LyricsHit(lyrics.replace(Regex("\\r\\n?"), "\n").trim(), false, "lyrist")
}

/** Tries every free source with only the clean artist and title. Blocking: call on IO. */
fun lookupLyrics(artist: String, title: String, extraTitles: List<String> = emptyList()): LyricsHit? {
    return try {
        lookupLyricsInternal(artist, title, extraTitles)
    } catch (_: Exception) {
        null
    }
}

private fun lookupLyricsInternal(artist: String, title: String, extraTitles: List<String>): LyricsHit? {
    val variants = queryVariants(artist, title, extraTitles)
    if (variants.isEmpty()) return null
    val withArtist = variants.filter { it.first.isNotBlank() }
    val primary = variants.first()

    // 1. LRCLIB exact match (artist + track name)
    for ((a, t) in withArtist.take(2)) {
        lrclibGet(a, t)?.let { return it }
        politePause()
    }
    // 2. LRCLIB keyword search
    val queries = LinkedHashSet<String>()
    queries.add(listOf(primary.first, primary.second).filter { it.isNotBlank() }.joinToString(" "))
    if (primary.second.isNotBlank()) queries.add(primary.second)
    for (extra in extraTitles) {
        val c = cleanSongTitle(extra)
        if (c.isNotBlank()) queries.add(c)
    }
    for (q in queries.toList().take(4)) {
        if (q.isBlank()) continue
        lrclibSearch(q)?.let { return it }
        politePause()
    }
    // 3. LRCLIB structured search (track_name + artist_name)
    for ((a, t) in withArtist.take(2)) {
        lrclibStructured(a, t)?.let { return it }
        politePause()
    }
    // 4. lyrics.ovh
    for ((a, t) in withArtist.take(2)) {
        lyricsOvh(a, t)?.let { return it }
        politePause()
    }
    // 5. lyrist (song / artist)
    for ((a, t) in variants.take(3)) {
        lyristLookup(t, a)?.let { return it }
        politePause()
    }
    // 6. lyrics.ovh suggestions -> fetch the first plausible match
    if (withArtist.isNotEmpty()) {
        val a = withArtist.first().first
        val t = withArtist.first().second
        lyricsOvhSuggest("$a $t")?.let { return it }
        politePause()
    }
    // 7. title-only fall backs
    for (t in variants.map { it.second }.distinct().take(3)) {
        lyricsOvh("", t)?.let { return it }
        politePause()
        lrclibSearch(t)?.let { return it }
        politePause()
    }
    return null
}

/** Small LRU memory cache + on-disk cache (cacheDir/lyrics) for found lyrics. */
object LyricsCache {
    private const val MAX_MEM = 80
    private const val MAX_DISK_FILES = 200
    private const val EXPIRE_MS = 30L * 24L * 3600L * 1000L
    private val mem = object : LinkedHashMap<String, LyricsHit>(MAX_MEM, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LyricsHit>?): Boolean = size > MAX_MEM
    }
    @Volatile
    private var appContext: Context? = null
    private val lock = Any()

    fun bind(context: Context) {
        appContext = context.applicationContext
    }

    fun key(artist: String, title: String): String =
        (cleanArtistName(artist) + "|" + cleanSongTitle(title)).lowercase(Locale.ROOT)

    fun get(key: String): LyricsHit? {
        synchronized(lock) {
            mem[key]?.let { return it }
        }
        val ctx = appContext ?: return null
        return try {
            val dir = File(ctx.cacheDir, "lyrics")
            val f = cacheFile(dir, key)
            if (!f.exists()) return null
            if (System.currentTimeMillis() - f.lastModified() > EXPIRE_MS) {
                f.delete()
                return null
            }
            val o = JSONObject(f.readText())
            val text = o.optString("text")
            if (text.isBlank()) return null
            val hit = LyricsHit(text, o.optBoolean("synced", false), o.optString("source", "cache"), o.optLong("offset", 0L))
            synchronized(lock) { mem[key] = hit }
            hit
        } catch (_: Exception) {
            null
        }
    }

    fun put(key: String, hit: LyricsHit) {
        synchronized(lock) { mem[key] = hit }
        val ctx = appContext ?: return
        try {
            val dir = File(ctx.cacheDir, "lyrics")
            if (!dir.exists()) dir.mkdirs()
            val f = cacheFile(dir, key)
            f.writeText(
                JSONObject().apply {
                    put("text", hit.text)
                    put("synced", hit.synced)
                    put("source", hit.source)
                    put("offset", hit.offsetMs)
                    put("ts", System.currentTimeMillis())
                }.toString()
            )
            val files = dir.listFiles()
            if (files != null && files.size > MAX_DISK_FILES) {
                files.sortedBy { it.lastModified() }
                    .take(files.size - MAX_DISK_FILES + 40)
                    .forEach { it.delete() }
            }
        } catch (_: Exception) {
        }
    }

    private fun cacheFile(dir: File, key: String): File {
        val digest = MessageDigest.getInstance("SHA-1").digest(key.toByteArray(Charsets.UTF_8))
        val name = digest.joinToString("") { "%02x".format(it) } + ".json"
        return File(dir, name)
    }
}

fun lookupLyricsCached(
    artist: String,
    title: String,
    extraTitles: List<String> = emptyList()
): LyricsHit? {
    val key = LyricsCache.key(artist, title)
    LyricsCache.get(key)?.let { return it }
    val hit = lookupLyrics(artist, title, extraTitles) ?: return null
    LyricsCache.put(key, hit)
    return hit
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
fun fetchLyricsSmart(
    artist: String,
    title: String,
    extraTitles: List<String> = emptyList()
): String {
    val hit = lookupLyricsCached(artist, title, extraTitles)
        ?: throw IOException("No lyrics found for this song")
    return if (hit.synced) stripLrcTimestamps(hit.text) else hit.text
}


/** 2.9: raw hit for the synced Now Playing lyrics panel (keeps LRC timestamps and the LRCLIB offset). */
fun fetchLyricsHit(artist: String, title: String): LyricsHit? {
    return lookupLyricsCached(artist, title)
}
