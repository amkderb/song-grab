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
    val conn = URL(url).openConnection() as HttpURLConnection
    conn.instanceFollowRedirects = true
    conn.connectTimeout = 15000
    conn.readTimeout = 20000
    conn.setRequestProperty("User-Agent", NetDownloader.USER_AGENT)
    conn.setRequestProperty("Accept", "application/json, */*")
    try {
        val code = conn.responseCode
        if (code !in 200..299) throw IOException("HTTP $code")
        return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    } finally {
        conn.disconnect()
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

/** Resolves any non-NewPipe / direct item to a playable or downloadable URL. */
fun resolveDirectOrAddon(item: SongResult): String {
    return when {
        item.direct -> item.url
        item.kind == "peertube" -> peertubeDirect(item.url).url
        item.kind == "archive" -> archiveDirect(item.url).url
        else -> throw IOException("This item has no direct stream")
    }
}
