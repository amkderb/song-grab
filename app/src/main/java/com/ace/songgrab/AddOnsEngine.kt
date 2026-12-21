package com.ace.songgrab

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Add-on sources that are not handled by NewPipe:
 *  - PeerTube: any server's public search API, pick the smallest file so it
 *    downloads quickly; the watch link is resolved to a direct file first.
 *  - Internet Archive: searches audio items on archive.org and downloads the
 *    best mp3/ogg file of an item.
 *  - Jamendo: Creative Commons music, needs a free client id from
 *    developer.jamendo.com (pasted in Settings > Add-ons).
 * Every call throws IOException with the real reason on failure.
 */
var addonContext: Context? = null
var addonPrefs: SharedPreferences? = null

object AddOnConfig {
    @Volatile
    var peertubeServer: String = "https://framatube.org"

    @Volatile
    var jamendoClientId: String = ""

    fun loadFrom(prefs: SharedPreferences) {
        peertubeServer = prefs.getString("peertube_server", "https://framatube.org") ?: "https://framatube.org"
        jamendoClientId = prefs.getString("jamendo_client_id", "") ?: ""
    }
}

private fun currentPeertubeServer(): String {
    val fromPrefs = addonPrefs?.getString("peertube_server", null)
    return fromPrefs ?: AddOnConfig.peertubeServer
}

private fun currentJamendoId(): String {
    val fromPrefs = addonPrefs?.getString("jamendo_client_id", null)
    return fromPrefs ?: AddOnConfig.jamendoClientId
}

data class DirectMedia(
    val url: String,
    val ext: String,
    val mime: String,
    val note: String? = null
)

private fun addonGetText(url: String): String {
    return addonGetTextWith(url, "application/json, */*")
}

private fun addonGetTextWith(
    url: String,
    accept: String,
    referer: String? = null,
    timeoutMs: Int = 20000,
    cookie: String? = null
): String {
    val conn = URL(url).openConnection() as HttpURLConnection
    conn.instanceFollowRedirects = true
    conn.connectTimeout = 15000
    conn.readTimeout = timeoutMs
    conn.setRequestProperty("User-Agent", NetDownloader.USER_AGENT)
    conn.setRequestProperty("Accept", accept)
    conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
    if (referer != null) conn.setRequestProperty("Referer", referer)
    if (cookie != null) conn.setRequestProperty("Cookie", cookie)
    try {
        val code = conn.responseCode
        if (code !in 200..299) throw IOException("HTTP $code")
        return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    } finally {
        conn.disconnect()
    }
}

private fun htmlUnescape(s: String): String {
    return s.replace("&quot;", "\"")
        .replace("&#34;", "\"")
        .replace("&#039;", "'")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&amp;", "&")
}

private fun firstHttp(vararg urls: String): String {
    for (u in urls) {
        val t = u.trim()
        if (t.startsWith("http://") || t.startsWith("https://")) return t
    }
    return ""
}

private fun parseClockSeconds(v: String): Long {
    val parts = v.trim().split(":").mapNotNull { it.trim().toLongOrNull() }
    return when (parts.size) {
        1 -> parts[0]
        2 -> parts[0] * 60 + parts[1]
        3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
        else -> 0L
    }
}

private fun titleFromSlug(slug: String): String {
    val words = slug.split('-', '_', '.').filter { it.isNotBlank() }
    if (words.isEmpty()) return ""
    return words.joinToString(" ") { w ->
        if (w.isEmpty()) w else w.substring(0, 1).uppercase() + w.substring(1)
    }
}

private fun normalizeServer(raw: String): String {
    val t = raw.trim().trimEnd('/')
    if (t.isEmpty()) return "https://framatube.org"
    return if (t.startsWith("http://") || t.startsWith("https://")) t else "https://$t"
}

private fun jsonAnyText(v: Any?): String {
    return when (v) {
        null -> ""
        is JSONArray -> if (v.length() > 0) v.optString(0) else ""
        else -> v.toString()
    }
}

private fun encodePathSegment(name: String): String {
    return URLEncoder.encode(name, "UTF-8").replace("+", "%20")
}

fun peertubeSearch(query: String, limit: Int): List<SongResult> {
    val server = normalizeServer(currentPeertubeServer())
    val url = "$server/api/v1/search/videos?search=" + URLEncoder.encode(query, "UTF-8") +
        "&count=$limit&sort=-match"
    val root = JSONObject(addonGetText(url))
    val data = root.optJSONArray("data") ?: return emptyList()
    val out = ArrayList<SongResult>()
    for (i in 0 until data.length()) {
        val o = data.optJSONObject(i) ?: continue
        val uuid = o.optString("uuid")
        val short = o.optString("shortUUID")
        val watch = o.optString("url").ifBlank {
            when {
                short.isNotBlank() -> "$server/w/$short"
                uuid.isNotBlank() -> "$server/videos/watch/$uuid"
                else -> ""
            }
        }
        if (watch.isBlank()) continue
        val channel = o.optJSONObject("channel")?.optString("name").orEmpty()
        out.add(
            SongResult(
                url = watch,
                title = o.optString("name").ifBlank { "Untitled" },
                uploader = channel,
                duration = o.optLong("duration", 0L),
                kind = "video",
                source = "PeerTube"
            )
        )
        if (out.size >= limit) break
    }
    return out
}

fun peertubeDirect(watchUrl: String): DirectMedia {
    val server = normalizeServer(currentPeertubeServer())
    val id = when {
        watchUrl.contains("/w/") -> watchUrl.substringAfter("/w/").substringBefore("/").substringBefore("?")
        watchUrl.contains("/videos/watch/") ->
            watchUrl.substringAfter("/videos/watch/").substringBefore("/").substringBefore("?")
        else -> watchUrl.trim().trimEnd('/').substringAfterLast('/').substringBefore("?")
    }
    if (id.isBlank()) throw IOException("Could not read the PeerTube video id from that link")
    val root = JSONObject(addonGetText("$server/api/v1/videos/$id"))
    val files = root.optJSONArray("files")
    var bestUrl: String? = null
    var bestHeight = Int.MAX_VALUE
    var anyHeight = 0
    if (files != null) {
        for (i in 0 until files.length()) {
            val f = files.optJSONObject(i) ?: continue
            val fileUrl = f.optString("fileUrl")
            if (fileUrl.isBlank()) continue
            val label = f.optJSONObject("resolution")?.optString("label") ?: ""
            val h = Regex("(\\d{3,4})").find(label)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            if (bestUrl == null) {
                bestUrl = fileUrl
                bestHeight = if (h > 0) h else Int.MAX_VALUE
                anyHeight = h
            } else if (h in 1 until bestHeight) {
                bestUrl = fileUrl
                bestHeight = h
                anyHeight = h
            }
        }
    }
    val chosen = bestUrl ?: throw IOException("This PeerTube video has no direct file on $server")
    val absolute = if (chosen.startsWith("http://") || chosen.startsWith("https://")) {
        chosen
    } else {
        server + "/" + chosen.trimStart('/')
    }
    val ext = extFromUrl(absolute) ?: "mp4"
    val note = if (anyHeight > 720) "PeerTube file is ${anyHeight}p" else null
    return DirectMedia(absolute, ext, mimeForExt(ext), note)
}

fun archiveSearch(query: String, limit: Int): List<SongResult> {
    val q = URLEncoder.encode("($query) AND mediatype:(audio)", "UTF-8")
    val url = "https://archive.org/advancedsearch.php?q=$q" +
        "&fl[]=identifier&fl[]=title&fl[]=creator&fl[]=year" +
        "&rows=$limit&page=1&output=json"
    val root = JSONObject(addonGetText(url))
    val docs = root.optJSONObject("response")?.optJSONArray("docs") ?: return emptyList()
    val out = ArrayList<SongResult>()
    for (i in 0 until docs.length()) {
        val o = docs.optJSONObject(i) ?: continue
        val id = o.optString("identifier")
        if (id.isBlank()) continue
        val title = jsonAnyText(o.opt("title")).ifBlank { id }
        val creator = jsonAnyText(o.opt("creator"))
        out.add(
            SongResult(
                url = "https://archive.org/details/$id",
                title = title,
                uploader = creator,
                duration = 0L,
                kind = "archive",
                source = "Internet Archive"
            )
        )
        if (out.size >= limit) break
    }
    return out
}

fun archiveDirect(detailsUrl: String): DirectMedia {
    val id = if (detailsUrl.contains("/details/")) {
        detailsUrl.substringAfter("/details/").substringBefore("/").substringBefore("?")
    } else {
        detailsUrl.trim().trimEnd('/').substringAfterLast('/')
    }
    if (id.isBlank()) throw IOException("Could not read the archive.org item id from that link")
    val root = JSONObject(addonGetText("https://archive.org/metadata/$id"))
    val files = root.optJSONArray("files") ?: throw IOException("This archive.org item has no files")
    var bestName: String? = null
    var bestExt = "mp3"
    var bestRank = 99
    for (i in 0 until files.length()) {
        val f = files.optJSONObject(i) ?: continue
        val name = f.optString("name")
        if (name.isBlank()) continue
        val lower = name.lowercase()
        val ext = when {
            lower.endsWith(".mp3") -> "mp3"
            lower.endsWith(".ogg") -> "ogg"
            lower.endsWith(".m4a") -> "m4a"
            lower.endsWith(".wav") -> "wav"
            else -> ""
        }
        if (ext.isEmpty()) continue
        val format = f.optString("format")
        val rank = when {
            format.contains("VBR MP3", ignoreCase = true) -> 0
            ext == "mp3" -> 1
            ext == "ogg" -> 2
            ext == "m4a" -> 3
            else -> 4
        }
        if (rank < bestRank) {
            bestRank = rank
            bestName = name
            bestExt = ext
        }
    }
    val name = bestName ?: throw IOException("No mp3, ogg, m4a or wav file inside this archive.org item")
    val encoded = name.split("/").joinToString("/") { encodePathSegment(it) }
    val mediaUrl = "https://archive.org/download/$id/$encoded"
    return DirectMedia(mediaUrl, bestExt, mimeForExt(bestExt), null)
}

fun jamendoSearch(query: String, clientId: String, limit: Int): List<SongResult> {
    val id = clientId.ifBlank { currentJamendoId() }
    if (id.isBlank()) {
        throw IOException("Jamendo needs a free client id. Add it in Settings > Add-ons > Jamendo.")
    }
    val url = "https://api.jamendo.com/v3.0/tracks/?client_id=" +
        URLEncoder.encode(id.trim(), "UTF-8") +
        "&format=json&limit=$limit&audioformat=mp32&search=" +
        URLEncoder.encode(query, "UTF-8")
    val root = JSONObject(addonGetText(url))
    val results = root.optJSONArray("results") ?: return emptyList()
    val out = ArrayList<SongResult>()
    for (i in 0 until results.length()) {
        val o = results.optJSONObject(i) ?: continue
        val stream = o.optString("audiodownload").ifBlank { o.optString("audio") }
        if (stream.isBlank()) continue
        val clean = stream.substringBefore('?').lowercase()
        val ext = if (clean.endsWith(".ogg")) "ogg" else "mp3"
        val mime = if (ext == "ogg") "audio/ogg" else "audio/mpeg"
        out.add(
            SongResult(
                url = stream,
                title = o.optString("name").ifBlank { "Untitled" },
                uploader = o.optString("artist_name"),
                duration = o.optLong("duration", 0L),
                direct = true,
                ext = ext,
                mime = mime,
                kind = "audio",
                source = "Jamendo"
            )
        )
        if (out.size >= limit) break
    }
    return out
}

fun hasJamendoClientId(): Boolean = currentJamendoId().isNotBlank()

/* --------------------------- SoundCloud (public api-v2) --------------------------- */

private object SoundCloudApi {
    @Volatile
    var clientId: String = ""

    @Volatile
    var clientAt: Long = 0L
}

private fun soundcloudClientId(force: Boolean = false): String {
    val now = System.currentTimeMillis()
    val cached = SoundCloudApi.clientId
    if (!force && cached.isNotBlank() && now - SoundCloudApi.clientAt < 6L * 3600_000L) return cached
    val html = addonGetTextWith("https://soundcloud.com/", "text/html,application/xhtml+xml")
    val scripts = Regex("src=\"(https://a-v2\\.sndcdn\\.com/assets/[^\"]+\\.js)\"")
        .findAll(html)
        .map { it.groupValues[1] }
        .distinct()
        .toList()
    for (s in scripts.take(10)) {
        var js = ""
        try {
            js = addonGetTextWith(s, "*/*")
        } catch (_: Exception) {
            js = ""
        }
        if (js.isEmpty()) continue
        val m = Regex("client_id\\s*[:=]\\s*\"([A-Za-z0-9]{32})\"").find(js)
            ?: Regex("client_id=([A-Za-z0-9]{32})").find(js)
        if (m != null) {
            SoundCloudApi.clientId = m.groupValues[1]
            SoundCloudApi.clientAt = now
            return SoundCloudApi.clientId
        }
    }
    throw IOException("Could not read SoundCloud's public client id from soundcloud.com")
}

fun soundcloudSearch(query: String, limit: Int): List<SongResult> {
    val id = soundcloudClientId()
    val url = "https://api-v2.soundcloud.com/search/tracks?q=" + URLEncoder.encode(query, "UTF-8") +
        "&client_id=" + URLEncoder.encode(id, "UTF-8") +
        "&limit=$limit&app_locale=en&linked_partitioning=false"
    val root = JSONObject(addonGetText(url))
    val arr = root.optJSONArray("collection") ?: return emptyList()
    val out = ArrayList<SongResult>()
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val permalink = o.optString("permalink_url")
        if (permalink.isBlank()) continue
        if (!o.optBoolean("streamable", true)) continue
        val user = o.optJSONObject("user")?.optString("username").orEmpty()
        out.add(
            SongResult(
                url = permalink,
                title = o.optString("title").ifBlank { "Untitled" },
                uploader = user,
                duration = o.optLong("duration", 0L) / 1000L,
                kind = "audio",
                source = "SoundCloud"
            )
        )
        if (out.size >= limit) break
    }
    return out
}

private fun soundcloudResolveJson(trackUrl: String): JSONObject {
    val id = soundcloudClientId()
    if (trackUrl.startsWith("scid:")) {
        val trackId = trackUrl.removePrefix("scid:").trim()
        if (trackId.isEmpty() || !trackId.all { it.isDigit() }) throw IOException("Bad SoundCloud track id")
        return JSONObject(
            addonGetText("https://api-v2.soundcloud.com/tracks/$trackId?client_id=" + URLEncoder.encode(id, "UTF-8"))
        )
    }
    val resolve = "https://api-v2.soundcloud.com/resolve?url=" +
        URLEncoder.encode(trackUrl, "UTF-8") + "&client_id=" + URLEncoder.encode(id, "UTF-8")
    return JSONObject(addonGetText(resolve))
}

fun soundcloudLinkResult(trackUrl: String): SongResult {
    val track = soundcloudResolveJson(trackUrl)
    if (track.optString("kind") != "track") throw IOException("That SoundCloud link is not a single track")
    val user = track.optJSONObject("user")?.optString("username").orEmpty()
    return SongResult(
        url = track.optString("permalink_url").ifBlank { trackUrl },
        title = track.optString("title").ifBlank { "Untitled" },
        uploader = user,
        duration = track.optLong("duration", 0L) / 1000L,
        kind = "audio",
        source = "SoundCloud"
    )
}

fun soundcloudSetResults(setUrl: String): List<SongResult> {
    val playlist = soundcloudResolveJson(setUrl)
    if (playlist.optString("kind") != "playlist") throw IOException("That SoundCloud link is not a playlist")
    val arr = playlist.optJSONArray("tracks") ?: return emptyList()
    val out = ArrayList<SongResult>()
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        if (!o.optBoolean("streamable", true)) continue
        val permalink = o.optString("permalink_url").ifBlank {
            val tid = o.optLong("id", 0L)
            if (tid > 0L) "scid:$tid" else ""
        }
        if (permalink.isBlank()) continue
        val user = o.optJSONObject("user")?.optString("username").orEmpty()
        out.add(
            SongResult(
                url = permalink,
                title = o.optString("title").ifBlank { "Untitled" },
                uploader = user,
                duration = o.optLong("duration", 0L) / 1000L,
                kind = "audio",
                source = "SoundCloud"
            )
        )
        if (out.size >= 100) break
    }
    return out
}

fun soundcloudDirect(trackUrl: String): DirectMedia {
    if (trackUrl.lowercase().contains("/sets/")) {
        throw IOException("That is a SoundCloud playlist, not a single track")
    }
    val track = soundcloudResolveJson(trackUrl)
    val id = soundcloudClientId()
    val transcodings = track.optJSONObject("media")?.optJSONArray("transcodings")
        ?: throw IOException("SoundCloud has no stream for this track")
    var progressive: JSONObject? = null
    var hls: JSONObject? = null
    for (i in 0 until transcodings.length()) {
        val t = transcodings.optJSONObject(i) ?: continue
        val fmt = t.optJSONObject("format") ?: continue
        val protocol = fmt.optString("protocol")
        val isAudio = fmt.optString("mime_type").startsWith("audio")
        if (protocol == "progressive" && isAudio && progressive == null) progressive = t
        if (protocol == "hls" && isAudio && hls == null) hls = t
    }
    val pick = progressive ?: hls
        ?: throw IOException("SoundCloud has no free stream for this track (artist-only or Go+ track)")
    val base = pick.optString("url")
    if (base.isBlank()) throw IOException("SoundCloud did not return a stream link")
    val sep = if (base.contains("?")) "&" else "?"
    val streamUrl = base + sep + "client_id=" + URLEncoder.encode(id, "UTF-8")
    val json = JSONObject(addonGetText(streamUrl))
    val direct = json.optString("url")
    if (direct.isBlank()) throw IOException("SoundCloud did not return a playable link")
    val protocol = pick.optJSONObject("format")?.optString("protocol")
    val isHls = protocol == "hls" || direct.lowercase().contains(".m3u8")
    val ext = if (isHls) "m3u8" else "mp3"
    val mime = if (isHls) "application/vnd.apple.mpegurl" else "audio/mpeg"
    return DirectMedia(direct, ext, mime, null)
}

/* ------------------------------- Audius ---------------------------------- */

fun audiusSearch(query: String, limit: Int): List<SongResult> {
    val url = "https://api.audius.co/v1/tracks/search?query=" + URLEncoder.encode(query, "UTF-8") +
        "&limit=$limit&app_name=Sonar"
    val root = JSONObject(addonGetText(url))
    val data = root.optJSONArray("data") ?: return emptyList()
    val out = ArrayList<SongResult>()
    for (i in 0 until data.length()) {
        val o = data.optJSONObject(i) ?: continue
        val id = o.optString("id")
        if (id.isBlank()) continue
        if (!o.optBoolean("is_streamable", true)) continue
        val user = o.optJSONObject("user")
        var artist = ""
        if (user != null) {
            artist = user.optString("name").ifBlank { user.optString("handle") }
        }
        out.add(
            SongResult(
                url = "https://api.audius.co/v1/tracks/$id",
                title = o.optString("title").ifBlank { "Untitled" },
                uploader = artist,
                duration = o.optLong("duration", 0L),
                kind = "audio",
                source = "Audius"
            )
        )
        if (out.size >= limit) break
    }
    return out
}

fun audiusLinkResult(pageUrl: String): SongResult {
    val resolve = "https://api.audius.co/v1/resolve?url=" + URLEncoder.encode(pageUrl, "UTF-8") +
        "&app_name=Sonar"
    val data = JSONObject(addonGetText(resolve)).optJSONObject("data")
        ?: throw IOException("Audius did not recognize that link")
    val id = data.optString("id")
    if (id.isBlank()) throw IOException("Audius did not return a track id")
    val user = data.optJSONObject("user")
    var artist = ""
    if (user != null) {
        artist = user.optString("name").ifBlank { user.optString("handle") }
    }
    return SongResult(
        url = "https://api.audius.co/v1/tracks/$id",
        title = data.optString("title").ifBlank { "Untitled" },
        uploader = artist,
        duration = data.optLong("duration", 0L),
        kind = "audio",
        source = "Audius"
    )
}

fun audiusDirect(url: String): DirectMedia {
    val id = url.substringBefore('#').substringBefore('?').trimEnd('/').substringAfterLast('/')
    if (id.isBlank()) throw IOException("Could not read the Audius track id")
    return DirectMedia(
        "https://api.audius.co/v1/tracks/$id/stream?app_name=Sonar",
        "mp3",
        "audio/mpeg",
        null
    )
}

/* ------------------------------ Dailymotion ------------------------------- */

fun dailymotionSearch(query: String, limit: Int): List<SongResult> {
    val url = "https://api.dailymotion.com/videos?search=" + URLEncoder.encode(query, "UTF-8") +
        "&fields=id,title,owner.screenname,duration,url&limit=$limit&sort=relevance"
    val root = JSONObject(addonGetText(url))
    val list = root.optJSONArray("list") ?: return emptyList()
    val out = ArrayList<SongResult>()
    for (i in 0 until list.length()) {
        val o = list.optJSONObject(i) ?: continue
        val id = o.optString("id")
        val link = o.optString("url").ifBlank {
            if (id.isNotBlank()) "https://www.dailymotion.com/video/$id" else ""
        }
        if (link.isBlank()) continue
        out.add(
            SongResult(
                url = link,
                title = o.optString("title").ifBlank { "Untitled" },
                uploader = o.optString("owner.screenname"),
                duration = o.optLong("duration", 0L),
                kind = "video",
                source = "Dailymotion"
            )
        )
        if (out.size >= limit) break
    }
    return out
}

private fun dailymotionId(videoUrl: String): String {
    val id = when {
        videoUrl.contains("/video/") -> videoUrl.substringAfter("/video/")
            .substringBefore("/").substringBefore("?").substringBefore("_")
        videoUrl.contains("dai.ly/") -> videoUrl.substringAfter("dai.ly/")
            .substringBefore("/").substringBefore("?")
        else -> videoUrl.trim().trimEnd('/').substringAfterLast('/').substringBefore("?")
    }
    if (id.isBlank()) throw IOException("Could not read the Dailymotion video id")
    return id
}

private fun dailymotionMetadata(videoUrl: String): JSONObject {
    val id = dailymotionId(videoUrl)
    return JSONObject(addonGetText("https://www.dailymotion.com/player/metadata/video/$id"))
}

fun dailymotionLinkResult(videoUrl: String): SongResult {
    val id = dailymotionId(videoUrl)
    val root = dailymotionMetadata(videoUrl)
    val owner = root.optJSONObject("owner")?.optString("screenname").orEmpty()
    return SongResult(
        url = "https://www.dailymotion.com/video/$id",
        title = root.optString("title").ifBlank { "Untitled" },
        uploader = owner,
        duration = root.optLong("duration", 0L),
        kind = "video",
        source = "Dailymotion"
    )
}

fun dailymotionDirect(videoUrl: String): DirectMedia {
    val root = dailymotionMetadata(videoUrl)
    val qualities = root.optJSONObject("qualities")
    var bestMp4: String? = null
    var bestH = Int.MAX_VALUE
    var hls: String? = null
    if (qualities != null) {
        val keys = qualities.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val arr = qualities.optJSONArray(key) ?: continue
            for (j in 0 until arr.length()) {
                val q = arr.optJSONObject(j) ?: continue
                val type = q.optString("type").lowercase()
                val qurl = q.optString("url")
                if (qurl.isBlank()) continue
                if (type.contains("mpegurl") || qurl.lowercase().substringBefore('?').endsWith(".m3u8")) {
                    if (hls == null) hls = qurl
                } else if (type.contains("mp4") || qurl.lowercase().substringBefore('?').endsWith(".mp4")) {
                    val h = key.toIntOrNull() ?: 0
                    if (bestMp4 == null || (h in 1 until bestH)) {
                        bestMp4 = qurl
                        bestH = if (h > 0) h else Int.MAX_VALUE
                    }
                }
            }
        }
    }
    if (bestMp4 != null) {
        val note = if (bestH != Int.MAX_VALUE && bestH > 720) "Dailymotion file is ${bestH}p" else null
        return DirectMedia(bestMp4, "mp4", "video/mp4", note)
    }
    if (hls != null) {
        return DirectMedia(hls, "m3u8", "application/vnd.apple.mpegurl", null)
    }
    throw IOException("Dailymotion returned no playable stream for that video")
}

/* ------------------------------- ccMixter --------------------------------- */

fun ccmixterSearch(query: String, limit: Int): List<SongResult> {
    val url = "https://ccmixter.org/api/query?f=json&search=" +
        URLEncoder.encode(query, "UTF-8") + "&limit=$limit"
    val text = addonGetText(url).trim()
    if (!text.startsWith("[")) return emptyList()
    val arr = JSONArray(text)
    val out = ArrayList<SongResult>()
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val files = o.optJSONArray("files") ?: continue
        var bestUrl: String? = null
        var durSec = 0L
        for (j in 0 until files.length()) {
            val f = files.optJSONObject(j) ?: continue
            val info = f.optJSONObject("file_format_info")
            val mime = info?.optString("mime_type").orEmpty()
            val dl = f.optString("download_url")
            if (dl.isBlank()) continue
            val lower = dl.lowercase().substringBefore('?')
            val isMp3 = lower.endsWith(".mp3") || mime == "audio/mpeg" ||
                f.optString("file_nicname").lowercase() == "mp3"
            if (!isMp3) continue
            bestUrl = dl
            durSec = parseClockSeconds(info?.optString("ps").orEmpty())
            break
        }
        val media = bestUrl ?: continue
        out.add(
            SongResult(
                url = media,
                title = o.optString("upload_name").ifBlank { "Untitled" },
                uploader = o.optString("user_real_name").ifBlank { o.optString("user_name") },
                duration = durSec,
                direct = true,
                ext = "mp3",
                mime = "audio/mpeg",
                kind = "audio",
                source = "ccMixter"
            )
        )
        if (out.size >= limit) break
    }
    return out
}

/* --------------------------- Free Music Archive --------------------------- */

private fun fmaItemsFromHtml(html: String, limit: Int): List<SongResult> {
    val out = ArrayList<SongResult>()
    val seen = HashSet<String>()
    val re = Regex("data-track-info=\"([^\"]+)\"")
    for (m in re.findAll(html)) {
        val o = try {
            JSONObject(htmlUnescape(m.groupValues[1]))
        } catch (_: Exception) {
            continue
        }
        val title = o.optString("track_title").ifBlank { o.optString("title") }.ifBlank { "Untitled" }
        val artist = o.optString("artist_name").ifBlank { o.optString("artist") }
        val media = firstHttp(
            o.optString("fileUrl"), o.optString("playbackUrl"), o.optString("downloadUrl")
        )
        val page = firstHttp(
            o.optString("track_url"), o.optString("trackUrl"), o.optString("url"), o.optString("link")
        )
        val durRaw = o.opt("track_duration")
        val dur = when (durRaw) {
            is Number -> durRaw.toLong()
            is String -> parseClockSeconds(durRaw)
            else -> 0L
        }
        val key = if (media.isNotBlank()) media else page
        if (key.isBlank() || !seen.add(key)) continue
        if (media.isNotBlank()) {
            val ext = extFromUrl(media) ?: "mp3"
            out.add(
                SongResult(
                    url = media,
                    title = title,
                    uploader = artist,
                    duration = dur,
                    direct = true,
                    ext = ext,
                    mime = mimeForExt(ext),
                    kind = "audio",
                    source = "Free Music Archive"
                )
            )
        } else {
            out.add(
                SongResult(
                    url = page,
                    title = title,
                    uploader = artist,
                    duration = dur,
                    kind = "audio",
                    source = "Free Music Archive"
                )
            )
        }
        if (out.size >= limit) break
    }
    return out
}

fun fmaSearch(query: String, limit: Int): List<SongResult> {
    val html = addonGetTextWith(
        "https://freemusicarchive.org/search?quicksearch=" + URLEncoder.encode(query, "UTF-8"),
        "text/html,application/xhtml+xml"
    )
    return fmaItemsFromHtml(html, limit)
}

fun fmaDirect(pageUrl: String): DirectMedia {
    val html = addonGetTextWith(pageUrl, "text/html,application/xhtml+xml")
    val items = fmaItemsFromHtml(html, 1)
    for (item in items) {
        if (item.direct) {
            val ext = item.ext ?: "mp3"
            return DirectMedia(item.url, ext, item.mime ?: mimeForExt(ext), null)
        }
    }
    val unesc = html.replace("\\/", "/")
    val fallback = Regex("https://files\\.freemusicarchive\\.org/[^\"'\\s<>]+?\\.mp3").find(unesc)?.value
    if (fallback != null) return DirectMedia(fallback, "mp3", "audio/mpeg", null)
    throw IOException("No mp3 link found on that Free Music Archive track page")
}

/* -------------------------------- Pixabay --------------------------------- */

fun pixabaySearch(query: String, limit: Int): List<SongResult> {
    val q = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
    val html = addonGetTextWith("https://pixabay.com/music/search/$q/", "text/html,application/xhtml+xml")
    val out = ArrayList<SongResult>()
    val seen = HashSet<String>()
    val re = Regex("href=\"/music/([a-z0-9-]+-\\d+)/\"")
    for (m in re.findAll(html)) {
        val slug = m.groupValues[1]
        if (!seen.add(slug)) continue
        val base = slug.substringBeforeLast('-')
        val title = titleFromSlug(base).ifBlank { "Pixabay track" }
        out.add(
            SongResult(
                url = "https://pixabay.com/music/$slug/",
                title = title,
                uploader = "",
                duration = 0L,
                kind = "audio",
                source = "Pixabay Music"
            )
        )
        if (out.size >= limit) break
    }
    return out
}

fun pixabayDirect(trackUrl: String): DirectMedia {
    val html = addonGetTextWith(trackUrl, "text/html,application/xhtml+xml")
    val unesc = html.replace("\\/", "/")
    val m = Regex("https://cdn\\.pixabay\\.com/[^\"'\\s<>]+?\\.mp3(?:\\?[^\"'\\s<>]*)?")
        .find(unesc)
    val media = m?.value ?: throw IOException("No mp3 link found on that Pixabay track page")
    return DirectMedia(media, "mp3", "audio/mpeg", null)
}

/* --------------------------------- Vimeo ---------------------------------- */

/** Reads a Vimeo video id and the unlisted hash when the link carries one. */
internal fun vimeoIdAndHash(videoUrl: String): Pair<String, String>? {
    val trimmed = videoUrl.trim()
    val idMatch = Regex("(?:player\\.)?vimeo\\.com/(?:[^?#]*/)?(\\d{4,})").find(trimmed) ?: return null
    val id = idMatch.groupValues[1]
    val afterId = trimmed.substring((idMatch.range.last + 1).coerceAtMost(trimmed.length)).substringBefore('?').substringBefore('#')
    var hash = afterId.trim('/').substringBefore('/')
    if (!hash.matches(Regex("[0-9a-fA-F]{6,}"))) hash = ""
    if (hash.isEmpty()) {
        val q = trimmed.substringAfter('?', "").substringBefore('#')
        val hParam = Regex("(?:^|&)h=([0-9a-fA-F]{6,})").find(q)?.groupValues?.get(1)
        if (hParam != null) hash = hParam
    }
    return Pair(id, hash)
}

fun vimeoSearch(query: String, limit: Int): List<SongResult> {
    val html = addonGetTextWith(
        "https://vimeo.com/search?q=" + URLEncoder.encode(query, "UTF-8") + "&type=videos",
        "text/html,application/xhtml+xml"
    )
    val out = ArrayList<SongResult>()
    val seen = HashSet<String>()
    val re = Regex("href=\"https://vimeo\\.com/(\\d+)\\?[^\"]*\"[^>]*>([^<]{1,160})<")
    for (m in re.findAll(html)) {
        val id = m.groupValues[1]
        if (!seen.add(id)) continue
        val title = htmlUnescape(m.groupValues[2]).trim()
        out.add(
            SongResult(
                url = "https://vimeo.com/$id",
                title = title.ifBlank { "Vimeo video $id" },
                uploader = "",
                duration = 0L,
                kind = "video",
                source = "Vimeo"
            )
        )
        if (out.size >= limit) break
    }
    if (out.isEmpty()) {
        val re2 = Regex("https://vimeo\\.com/(\\d+)\\?")
        for (m in re2.findAll(html)) {
            val id = m.groupValues[1]
            if (!seen.add(id)) continue
            out.add(
                SongResult(
                    url = "https://vimeo.com/$id",
                    title = "Vimeo video $id",
                    uploader = "",
                    duration = 0L,
                    kind = "video",
                    source = "Vimeo"
                )
            )
            if (out.size >= limit) break
        }
    }
    if (out.isEmpty()) {
        val re3 = Regex("vimeo\\.com/(\\d{5,})(?:[/?#\"]|$)")
        for (m in re3.findAll(html)) {
            val id = m.groupValues[1]
            if (!seen.add(id)) continue
            out.add(
                SongResult(
                    url = "https://vimeo.com/$id",
                    title = "Vimeo video $id",
                    uploader = "",
                    duration = 0L,
                    kind = "video",
                    source = "Vimeo"
                )
            )
            if (out.size >= limit) break
        }
    }
    return out
}

fun vimeoLinkResult(videoUrl: String): SongResult {
    val parsed = vimeoIdAndHash(videoUrl)
        ?: throw IOException("Could not read the Vimeo video id from that link")
    val id = parsed.first
    val hash = parsed.second
    val canonical = "https://vimeo.com/$id" + (if (hash.isNotBlank()) "/$hash" else "")
    val oembed = try {
        JSONObject(
            addonGetText(
                "https://vimeo.com/api/oembed.json?url=" + URLEncoder.encode(canonical, "UTF-8")
            )
        )
    } catch (_: Exception) {
        null
    }
    val oTitle = oembed?.optString("title").orEmpty()
    return SongResult(
        url = canonical,
        title = if (oTitle.isNotBlank()) oTitle else "Vimeo video $id",
        uploader = oembed?.optString("author_name").orEmpty(),
        duration = oembed?.optLong("duration", 0L) ?: 0L,
        kind = "video",
        source = "Vimeo"
    )
}

fun vimeoDirect(videoUrl: String): DirectMedia {
    val parsed = vimeoIdAndHash(videoUrl)
        ?: throw IOException("Could not read the Vimeo video id from that link")
    val id = parsed.first
    val hash = parsed.second
    val configUrl = "https://player.vimeo.com/video/$id/config" + (if (hash.isNotBlank()) "?h=$hash" else "")
    val cfg = try {
        addonGetTextWith(
            configUrl,
            "application/json, */*",
            referer = "https://vimeo.com/"
        )
    } catch (e: Exception) {
        throw IOException("Vimeo refused this video (${e.message ?: "no answer"}). It may be private, removed or have embedding turned off")
    }
    val root = try {
        JSONObject(cfg)
    } catch (_: Exception) {
        throw IOException("Vimeo sent a page that isn't a video config (the video may be private or removed)")
    }
    val files = root.optJSONObject("request")?.optJSONObject("files")
    val progressive = files?.optJSONArray("progressive")
    var bestUrl: String? = null
    var bestH = Int.MAX_VALUE
    if (progressive != null) {
        for (i in 0 until progressive.length()) {
            val f = progressive.optJSONObject(i) ?: continue
            val u = f.optString("url")
            if (u.isBlank()) continue
            val h = f.optInt("height", 0)
            if (bestUrl == null || (h in 1 until bestH)) {
                bestUrl = u
                bestH = if (h > 0) h else Int.MAX_VALUE
            }
        }
    }
    if (bestUrl != null) return DirectMedia(bestUrl, "mp4", "video/mp4", null)
    val hlsCdns = files?.optJSONObject("hls")?.optJSONObject("cdns")
    if (hlsCdns != null) {
        val keys = hlsCdns.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val u = hlsCdns.optJSONObject(k)?.optString("url").orEmpty()
            if (u.startsWith("http")) return DirectMedia(u, "m3u8", "application/vnd.apple.mpegurl", null)
        }
    }
    throw IOException("Vimeo returned no downloadable file for that video")
}

/* ------------------------- Jamendo public search page ---------------------- */

fun jamendoPublicSearch(query: String, limit: Int): List<SongResult> {
    val html = addonGetTextWith(
        "https://www.jamendo.com/search/tracks?q=" + URLEncoder.encode(query, "UTF-8"),
        "text/html,application/xhtml+xml"
    )
    val out = ArrayList<SongResult>()
    val seen = HashSet<String>()
    val patterns = listOf(
        Regex("(?:jamendo\\.com)?/track/(\\d+)(?:/([a-z0-9-]+))?"),
        Regex("[Tt]rack[Ii]d[^0-9]{1,5}(\\d+)")
    )
    for (re in patterns) {
        for (m in re.findAll(html)) {
            val id = m.groupValues[1]
            if (!seen.add(id)) continue
            val slug = m.groupValues.getOrNull(2).orEmpty()
            val title = titleFromSlug(slug).ifBlank { "Jamendo track $id" }
            out.add(
                SongResult(
                    url = "https://www.jamendo.com/track/$id" + (if (slug.isNotBlank()) "/$slug" else ""),
                    title = title,
                    uploader = "",
                    duration = 0L,
                    kind = "audio",
                    source = "Jamendo"
                )
            )
            if (out.size >= limit) break
        }
        if (out.isNotEmpty()) break
    }
    return out
}

fun jamendoDirect(trackUrl: String): DirectMedia {
    val id = Regex("/track/(\\d+)").find(trackUrl)?.groupValues?.get(1)
        ?: Regex("[?&]trackid=(\\d+)").find(trackUrl)?.groupValues?.get(1)
        ?: throw IOException("Could not read the Jamendo track id")
    return DirectMedia(
        "https://prod-1.storage.jamendo.com/?trackid=$id&format=mp31&from=app-devsite",
        "mp3",
        "audio/mpeg",
        null
    )
}

/* -------------------------------- Bandcamp -------------------------------- */

/**
 * Bandcamp's HTML search page refuses plain clients with a browser check until
 * the request carries the "identity" cookie (the fix NewPipe made in 2026), so
 * search is done here with that cookie and the same result markup parsed out.
 */
fun bandcampSearch(query: String, limit: Int): List<SongResult> {
    val q = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
    val html = addonGetTextWith(
        "https://bandcamp.com/search?q=$q&page=1",
        "text/html,application/xhtml+xml",
        cookie = "identity"
    )
    if (!html.contains("searchresult", ignoreCase = true) &&
        html.contains("verifying your browser", ignoreCase = true)
    ) {
        throw IOException("Bandcamp showed a browser check instead of results")
    }
    val out = ArrayList<SongResult>()
    val seen = HashSet<String>()
    val chunks = html.split("class=\"searchresult").drop(1)
    for (chunk in chunks) {
        val type = Regex("<div class=\"itemtype\">\\s*([^<]+?)\\s*</div>")
            .find(chunk)?.groupValues?.get(1)?.trim()?.uppercase().orEmpty()
        if (type != "TRACK" && type != "ALBUM") continue
        val headingRaw = Regex("<div class=\"heading\">(.*?)</div>", RegexOption.DOT_MATCHES_ALL)
            .find(chunk)?.groupValues?.get(1).orEmpty()
        val title = htmlUnescape(headingRaw.replace(Regex("<[^>]+>"), " "))
            .replace(Regex("\\s+"), " ").trim()
        val subRaw = Regex("<div class=\"subhead\">(.*?)</div>", RegexOption.DOT_MATCHES_ALL)
            .find(chunk)?.groupValues?.get(1).orEmpty()
        var artist = htmlUnescape(subRaw.replace(Regex("<[^>]+>"), " "))
            .replace(Regex("\\s+"), " ").trim()
        if (artist.startsWith("by ")) artist = artist.substring(3).trim()
        val urlRaw = Regex("<div class=\"itemurl\">(.*?)</div>", RegexOption.DOT_MATCHES_ALL)
            .find(chunk)?.groupValues?.get(1).orEmpty()
        val href = Regex("href=\"([^\"]+)\"").find(urlRaw)?.groupValues?.get(1).orEmpty()
        val anchorText = htmlUnescape(urlRaw.replace(Regex("<[^>]+>"), " ")).trim()
        var hrefClean = htmlUnescape(href)
        val qIdx = hrefClean.indexOf("?from=")
        if (qIdx > 0) hrefClean = hrefClean.substring(0, qIdx)
        val url = firstHttp(anchorText, hrefClean)
        if (url.isBlank() || !url.contains(".bandcamp.com")) continue
        if (!seen.add(url)) continue
        out.add(
            SongResult(
                url = url,
                title = title.ifBlank { "Untitled" },
                uploader = artist,
                duration = 0L,
                kind = if (type == "ALBUM") "playlist" else "audio",
                source = "Bandcamp"
            )
        )
        if (out.size >= limit) break
    }
    return out
}

/* ------------------------- Add-on URL dispatch ---------------------------- */

fun addonResolverFor(url: String): String? {
    val lower = url.lowercase()
    return when {
        lower.startsWith("scid:") -> "soundcloud"
        lower.contains("api.audius.co/v1/tracks/") || lower.contains("audius.co/") -> "audius"
        lower.contains("dailymotion.com/video/") || lower.contains("dai.ly/") -> "dailymotion"
        vimeoIdAndHash(url) != null -> "vimeo"
        lower.contains("jamendo.com/") && lower.contains("/track/") -> "jamendo"
        lower.contains("freemusicarchive.org/music/") -> "fma"
        lower.contains("pixabay.com/music/") && !lower.contains("/search") -> "pixabay"
        lower.contains("soundcloud.com/") -> "soundcloud"
        else -> null
    }
}

/** Resolves an add-on item to a direct media URL, or null when NewPipe owns it. */
fun resolveAddonMedia(item: SongResult): DirectMedia? {
    if (item.direct) return null
    if (item.kind == "peertube") return peertubeDirect(item.url)
    if (item.kind == "archive") return archiveDirect(item.url)
    return when (addonResolverFor(item.url)) {
        "audius" -> audiusDirect(item.url)
        "dailymotion" -> dailymotionDirect(item.url)
        "vimeo" -> vimeoDirect(item.url)
        "jamendo" -> jamendoDirect(item.url)
        "fma" -> fmaDirect(item.url)
        "pixabay" -> pixabayDirect(item.url)
        "soundcloud" -> soundcloudDirect(item.url)
        else -> null
    }
}

/** Resolves any non-NewPipe / direct item to a playable or downloadable URL. */
fun resolveDirectOrAddon(item: SongResult): String {
    if (item.direct) return item.url
    val media = resolveAddonMedia(item)
    if (media != null) return media.url
    throw IOException("This item has no direct stream")
}
