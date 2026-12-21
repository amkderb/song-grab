package com.ace.songgrab

import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.schabi.newpipe.extractor.Info
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

enum class SourceOption(
    val id: String,
    val label: String,
    val blurb: String,
    val serviceId: Int,
    val builtIn: Boolean
) {
    YOUTUBE("youtube", "YouTube", "Songs, videos, recitations, lectures and podcasts", 0, true),
    SOUNDCLOUD("soundcloud", "SoundCloud", "Tracks, remixes and mixes", 1, false),
    MEDIACCC("mediaccc", "MediaCCC", "Talks and recordings from media.ccc.de", 2, false),
    BANDCAMP("bandcamp", "Bandcamp", "Independent music and albums", 4, false),
    PEERTUBE("peertube", "PeerTube", "Videos and audio from the PeerTube server you pick", -1, false),
    ARCHIVE("archive", "Internet Archive", "Public domain and archive.org audio", -1, false),
    JAMENDO("jamendo", "Jamendo", "Creative Commons music (public search, client id optional)", -1, false),
    AUDIUS("audius", "Audius", "Artist-uploaded music on the Audius network", -1, false),
    DAILYMOTION("dailymotion", "Dailymotion", "Videos and music uploads on Dailymotion", -1, false),
    CCMIXTER("ccmixter", "ccMixter", "Creative Commons remixes and instrumentals", -1, false),
    FMA("fma", "Free Music Archive", "Curated Creative Commons music tracks", -1, false),
    PIXABAY("pixabay", "Pixabay Music", "Royalty-free music tracks from Pixabay", -1, false),
    VIMEO("vimeo", "Vimeo", "Videos on Vimeo", -1, false)
}

/** One source's result for a search: how many items it gave back, its error and how long it took. */
data class SourceReport(
    val id: String,
    val label: String,
    val count: Int,
    val error: String?,
    val ms: Long
)

private const val SOURCES_PREF = "enabled_sources"
private const val SOURCES_MIGRATED_PREF = "sources_2_2_on"
private val SOURCES_ADDED_2_2 = setOf("audius", "dailymotion", "ccmixter", "fma", "pixabay", "vimeo")

fun loadEnabledSources(prefs: SharedPreferences): Set<String> {
    val known = SourceOption.values().map { it.id }.toSet()
    val raw = prefs.getString(SOURCES_PREF, null)
    if (raw == null) return known
    val ids = raw
        .split(",")
        .map { it.trim() }
        .filter { it.isNotEmpty() && it in known }
        .toSet()
    val migrated = prefs.getBoolean(SOURCES_MIGRATED_PREF, false)
    val base = if (migrated) ids else ids + SOURCES_ADDED_2_2.filter { it in known }
    return base + SourceOption.YOUTUBE.id
}

fun saveEnabledSources(prefs: SharedPreferences, ids: Set<String>) {
    val known = SourceOption.values().map { it.id }.toSet()
    val clean = ids.filter { it in known }.toSet() + SourceOption.YOUTUBE.id
    prefs.edit()
        .putString(SOURCES_PREF, clean.joinToString(","))
        .putBoolean(SOURCES_MIGRATED_PREF, true)
        .apply()
}

fun sourceSummary(sources: Set<String>): String {
    val labels = SourceOption.values().filter { it.id in sources }.map { it.label }
    return if (labels.isEmpty()) SourceOption.YOUTUBE.label else labels.joinToString(", ")
}

fun sourceLabelForUrl(url: String): String {
    val lower = url.lowercase()
    return when {
        lower.contains("youtube.com") || lower.contains("youtu.be") -> "YouTube"
        lower.contains("soundcloud.com") -> "SoundCloud"
        lower.contains("media.ccc.de") -> "MediaCCC"
        lower.contains("bandcamp.com") -> "Bandcamp"
        lower.contains("archive.org") -> "Internet Archive"
        lower.contains("jamendo.com") -> "Jamendo"
        lower.contains("audius.co") -> "Audius"
        lower.contains("dailymotion.com") || lower.contains("dai.ly") -> "Dailymotion"
        lower.contains("ccmixter.org") -> "ccMixter"
        lower.contains("freemusicarchive.org") -> "Free Music Archive"
        lower.contains("pixabay.com") -> "Pixabay Music"
        lower.contains("vimeo.com") -> "Vimeo"
        else -> ""
    }
}

private fun serviceFor(option: SourceOption): StreamingService {
    return when (option) {
        SourceOption.YOUTUBE -> ServiceList.YouTube
        SourceOption.SOUNDCLOUD -> ServiceList.SoundCloud
        SourceOption.MEDIACCC -> ServiceList.MediaCCC
        SourceOption.BANDCAMP -> ServiceList.Bandcamp
        else -> ServiceList.YouTube
    }
}

private fun optionForServiceId(serviceId: Int): SourceOption {
    return SourceOption.values().firstOrNull { it.serviceId == serviceId } ?: SourceOption.YOUTUBE
}

private fun errorText(info: Info): String? {
    val err = info.errors.firstOrNull() ?: return null
    val msg = err.message
    return if (!msg.isNullOrBlank()) msg else err.javaClass.simpleName
}

private fun describeError(e: Exception): String {
    val msg = e.message
    val base = if (!msg.isNullOrBlank()) msg else e.javaClass.simpleName
    val cause = e.cause
    if (cause != null && cause !== e) {
        val cm = cause.message
        if (!cm.isNullOrBlank() && !base.contains(cm)) return "$base ($cm)"
    }
    return base
}

fun kindForDuration(durationSec: Long, audioOnlySource: Boolean): String {
    if (audioOnlySource) return "audio"
    if (durationSec >= 1800L) return "video"
    if (durationSec in 1..599L) return "audio"
    return "video"
}

private fun toSong(item: StreamInfoItem, option: SourceOption): SongResult {
    val dur = item.duration
    val audioOnly = option == SourceOption.SOUNDCLOUD || option == SourceOption.BANDCAMP
    return SongResult(
        url = item.url,
        title = item.name ?: "Untitled",
        uploader = item.uploaderName ?: "",
        duration = dur,
        kind = kindForDuration(dur, audioOnly),
        source = option.label
    )
}

private data class OneSource(
    val option: SourceOption,
    val items: List<SongResult>,
    val error: String?,
    val ms: Long = 0L
)

private fun searchOne(option: SourceOption, query: String, limit: Int): OneSource {
    return try {
        when (option) {
            SourceOption.PEERTUBE -> {
                val items = peertubeSearch(query, limit)
                return if (items.isEmpty()) OneSource(option, emptyList(), "No PeerTube results") else OneSource(option, items, null)
            }
            SourceOption.ARCHIVE -> {
                val items = archiveSearch(query, limit)
                return if (items.isEmpty()) OneSource(option, emptyList(), "No Internet Archive results") else OneSource(option, items, null)
            }
            SourceOption.JAMENDO -> {
                val items = if (hasJamendoClientId()) {
                    jamendoSearch(query, AddOnConfig.jamendoClientId, limit)
                } else {
                    jamendoPublicSearch(query, limit)
                }
                return if (items.isEmpty()) OneSource(option, emptyList(), "No Jamendo results") else OneSource(option, items, null)
            }
            SourceOption.BANDCAMP -> {
                val items = bandcampSearch(query, limit)
                return if (items.isEmpty()) OneSource(option, emptyList(), "No Bandcamp results") else OneSource(option, items, null)
            }
            SourceOption.SOUNDCLOUD -> {
                val custom = try {
                    soundcloudSearch(query, limit)
                } catch (_: Exception) {
                    emptyList()
                }
                if (custom.isNotEmpty()) return OneSource(option, custom, null)
            }
            SourceOption.AUDIUS -> {
                val items = audiusSearch(query, limit)
                return if (items.isEmpty()) OneSource(option, emptyList(), "No Audius results") else OneSource(option, items, null)
            }
            SourceOption.DAILYMOTION -> {
                val items = dailymotionSearch(query, limit)
                return if (items.isEmpty()) OneSource(option, emptyList(), "No Dailymotion results") else OneSource(option, items, null)
            }
            SourceOption.CCMIXTER -> {
                val items = ccmixterSearch(query, limit)
                return if (items.isEmpty()) OneSource(option, emptyList(), "No ccMixter results") else OneSource(option, items, null)
            }
            SourceOption.FMA -> {
                val items = fmaSearch(query, limit)
                return if (items.isEmpty()) OneSource(option, emptyList(), "No Free Music Archive results") else OneSource(option, items, null)
            }
            SourceOption.PIXABAY -> {
                val items = pixabaySearch(query, limit)
                return if (items.isEmpty()) OneSource(option, emptyList(), "No Pixabay results") else OneSource(option, items, null)
            }
            SourceOption.VIMEO -> {
                val items = vimeoSearch(query, limit)
                return if (items.isEmpty()) OneSource(option, emptyList(), "No Vimeo results") else OneSource(option, items, null)
            }
            else -> {}
        }
        val service = serviceFor(option)
        val extractor = service.getSearchExtractor(query)
        extractor.fetchPage()
        val info = SearchInfo.getInfo(extractor)
        val err = errorText(info)
        val items = info.relatedItems.orEmpty()
            .filterIsInstance<StreamInfoItem>()
            .take(limit)
            .map { toSong(it, option) }
        if (items.isEmpty()) {
            OneSource(option, emptyList(), err)
        } else {
            OneSource(option, items, null)
        }
    } catch (e: Exception) {
        OneSource(option, emptyList(), describeError(e))
    }
}

private suspend fun searchSources(
    query: String,
    enabled: Set<String>,
    perSource: Int
): List<OneSource> = coroutineScope {
    val chosen = SourceOption.values().filter { it.id in enabled }
    val options = if (chosen.isEmpty()) listOf(SourceOption.YOUTUBE) else chosen
    options.map { option ->
        async(Dispatchers.IO) {
            val started = System.currentTimeMillis()
            val res = withTimeoutOrNull(10000L) { searchOne(option, query, perSource) }
            val elapsed = System.currentTimeMillis() - started
            if (res == null) OneSource(option, emptyList(), "Timed out after 10 seconds", elapsed)
            else res.copy(ms = elapsed)
        }
    }.awaitAll()
}

private fun mergeInterleaved(results: List<OneSource>, total: Int): List<SongResult> {
    val lists = results.map { it.items }
    val merged = ArrayList<SongResult>()
    var index = 0
    while (merged.size < total) {
        var addedAny = false
        for (list in lists) {
            if (index < list.size) {
                if (merged.size >= total) break
                merged.add(list[index])
                addedAny = true
            }
        }
        if (!addedAny) break
        index++
    }
    return merged
}

private fun isSpotifyText(text: String): Boolean {
    val t = text.trim().lowercase()
    return t.startsWith("spotify:") || t.contains("spotify.com/")
}

private fun toSpotifyUrl(text: String): String {
    val t = text.trim()
    if (t.startsWith("spotify:", ignoreCase = true)) {
        val parts = t.split(":")
        if (parts.size >= 3) {
            return "https://open.spotify.com/${parts[1]}/${parts[2]}"
        }
    }
    return if (t.startsWith("http://") || t.startsWith("https://")) t else "https://$t"
}

private fun spotifyTrackTitle(trackUrl: String): String? {
    val endpoint = "https://open.spotify.com/oembed?url=" +
        URLEncoder.encode(trackUrl, "UTF-8")
    val conn = URL(endpoint).openConnection() as HttpURLConnection
    conn.connectTimeout = 15000
    conn.readTimeout = 15000
    conn.setRequestProperty("User-Agent", NetDownloader.USER_AGENT)
    try {
        if (conn.responseCode !in 200..299) return null
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        return JSONObject(body).optString("title").takeIf { it.isNotBlank() }
    } finally {
        conn.disconnect()
    }
}

internal fun looksLikeLink(text: String): Boolean {
    val t = text.trim().lowercase()
    if (t.startsWith("http://") || t.startsWith("https://")) return true
    if (t.contains(" ")) return false
    val hosts = listOf(
        "youtube.com/", "www.youtube.com/", "m.youtube.com/", "music.youtube.com/", "youtu.be/",
        "soundcloud.com/", "www.soundcloud.com/", "m.soundcloud.com/", "on.soundcloud.com/",
        "bandcamp.com/", "www.bandcamp.com/", "media.ccc.de/",
        "archive.org/", "www.archive.org/", "jamendo.com/", "www.jamendo.com/",
        "audius.co/", "www.audius.co/", "dailymotion.com/", "www.dailymotion.com/", "dai.ly/",
        "ccmixter.org/", "www.ccmixter.org/", "freemusicarchive.org/", "www.freemusicarchive.org/",
        "pixabay.com/music/", "www.pixabay.com/music/", "vimeo.com/", "www.vimeo.com/",
        "player.vimeo.com/", "snd.sc/", "vm.tiktok.com/"
    )
    return hosts.any { t.startsWith(it) }
}

private fun hostOf(url: String): String {
    return try {
        java.net.URI(url).host?.lowercase().orEmpty()
    } catch (_: Exception) {
        url.lowercase().substringAfter("://").substringBefore("/").substringBefore("?").substringBefore(":")
    }
}

private fun hostIs(url: String, vararg domains: String): Boolean {
    val host = hostOf(url)
    return domains.any { host == it || host.endsWith(".$it") }
}

internal fun isSoundCloudUrl(url: String): Boolean = hostIs(url, "soundcloud.com") || url.lowercase().startsWith("on.soundcloud.com/")

internal fun isAudiusUrl(url: String): Boolean =
    hostIs(url, "audius.co") || url.lowercase().contains("api.audius.co/v1/tracks/")

internal fun isDailymotionUrl(url: String): Boolean = hostIs(url, "dailymotion.com", "dai.ly")

internal fun isVimeoUrl(url: String): Boolean = hostIs(url, "vimeo.com") && vimeoIdAndHash(url) != null

private fun linkResults(text: String): SearchOutcome {
    val url = if (text.startsWith("http://", true) || text.startsWith("https://", true)) {
        text.trim()
    } else {
        "https://${text.trim()}"
    }
    if (url.contains("archive.org/details/")) {
        val id = url.substringAfter("/details/").substringBefore("/").substringBefore("?")
        return SearchOutcome(
            listOf(
                SongResult(
                    url = "https://archive.org/details/$id",
                    title = id,
                    uploader = "",
                    duration = 0L,
                    kind = "archive",
                    source = "Internet Archive"
                )
            ),
            "Internet Archive item: $id"
        )
    }
    if (url.contains("jamendo.com/") && url.contains("/track/")) {
        val rest = url.substringAfter("/track/").trim('/')
        val slug = rest.substringAfter("/", "")
        val title = slug.split('-', '_').filter { it.isNotBlank() }.joinToString(" ") { w ->
            w.substring(0, 1).uppercase() + w.substring(1)
        }
        return SearchOutcome(
            listOf(
                SongResult(
                    url = url,
                    title = title.ifBlank { "Jamendo track" },
                    uploader = "",
                    duration = 0L,
                    kind = "audio",
                    source = "Jamendo"
                )
            ),
            null
        )
    }
    if (url.contains("jamendo.com/") && url.contains("/album/")) {
        return SearchOutcome(
            emptyList(),
            "Jamendo albums are not open as a list yet. Paste a single track link or search the track name."
        )
    }
    if (isSoundCloudUrl(url)) {
        if (url.contains("/sets/") || url.contains("/playlists/")) {
            return try {
                val tracks = soundcloudSetResults(url)
                if (tracks.isEmpty()) SearchOutcome(emptyList(), "That SoundCloud playlist has no playable tracks")
                else SearchOutcome(tracks, "SoundCloud playlist · ${tracks.size} tracks", isCollection = true)
            } catch (e: Exception) {
                throw IOException("SoundCloud: ${describeError(e)}")
            }
        }
        return try {
            SearchOutcome(listOf(soundcloudLinkResult(url)), null)
        } catch (e: Exception) {
            throw IOException("SoundCloud: ${describeError(e)}")
        }
    }
    if (isAudiusUrl(url)) {
        return try {
            SearchOutcome(listOf(audiusLinkResult(url)), null)
        } catch (e: Exception) {
            throw IOException("Audius: ${describeError(e)}")
        }
    }
    if (isDailymotionUrl(url)) {
        return try {
            SearchOutcome(listOf(dailymotionLinkResult(url)), null)
        } catch (e: Exception) {
            throw IOException("Dailymotion: ${describeError(e)}")
        }
    }
    if (isVimeoUrl(url)) {
        return try {
            SearchOutcome(listOf(vimeoLinkResult(url)), null)
        } catch (e: Exception) {
            throw IOException("Vimeo: ${describeError(e)}")
        }
    }
    if (url.contains("freemusicarchive.org/music/")) {
        val parts = url.substringAfter("freemusicarchive.org/music/").trim('/').split("/")
        val titleRaw = parts.getOrNull(2)?.let { s ->
            s.replace('-', ' ').replace('_', ' ').trim()
        }.orEmpty()
        val title = if (titleRaw.isNotBlank()) titleRaw else "Free Music Archive track"
        val artist = parts.getOrNull(0)?.replace('-', ' ')?.trim().orEmpty()
        return SearchOutcome(
            listOf(
                SongResult(
                    url = url,
                    title = title,
                    uploader = artist,
                    duration = 0L,
                    kind = "audio",
                    source = "Free Music Archive"
                )
            ),
            null
        )
    }
    if (url.contains("pixabay.com/music/") && !url.contains("/search")) {
        val slug = url.substringAfter("pixabay.com/music/").trim('/').substringBefore("/")
        val base = slug.substringBeforeLast('-').replace('-', ' ').trim()
        return SearchOutcome(
            listOf(
                SongResult(
                    url = url,
                    title = base.ifBlank { "Pixabay track" },
                    uploader = "",
                    duration = 0L,
                    kind = "audio",
                    source = "Pixabay Music"
                )
            ),
            null
        )
    }
    val service = try {
        NewPipe.getServiceByUrl(url)
    } catch (e: Exception) {
        throw IOException(
            "Unsupported link. Paste or share a YouTube, SoundCloud, Bandcamp, MediaCCC, archive.org, Jamendo, Audius, Dailymotion, Vimeo, Free Music Archive, Pixabay or PeerTube link"
        )
    }
    val option = optionForServiceId(service.serviceId)
    val linkType = try {
        service.getLinkTypeByUrl(url)
    } catch (e: Exception) {
        StreamingService.LinkType.NONE
    }
    when (linkType) {
        StreamingService.LinkType.PLAYLIST -> {
            val info = PlaylistInfo.getInfo(service, url)
            val items = info.relatedItems.orEmpty()
                .filterIsInstance<StreamInfoItem>()
                .take(100)
                .map { toSong(it, option) }
            val err = errorText(info)
            return if (items.isEmpty()) {
                SearchOutcome(emptyList(), err ?: "No videos in that playlist")
            } else {
                val note = if (items.size >= 100) "First 100 items of that playlist" else null
                SearchOutcome(items, note, isCollection = true)
            }
        }
        StreamingService.LinkType.CHANNEL -> {
            val channel = ChannelInfo.getInfo(service, url)
            val tabs = channel.tabs
            val tab = tabs.firstOrNull { t ->
                t.contentFilters.any { it.contains("video", ignoreCase = true) }
            } ?: tabs.firstOrNull()
            if (tab == null) {
                return SearchOutcome(emptyList(), "No videos on that channel")
            }
            val tabInfo = ChannelTabInfo.getInfo(service, tab)
            val items = tabInfo.relatedItems.orEmpty()
                .filterIsInstance<StreamInfoItem>()
                .take(100)
                .map { toSong(it, option) }
            val err = errorText(tabInfo)
            return if (items.isEmpty()) {
                SearchOutcome(emptyList(), err ?: "No videos on that channel")
            } else {
                val note = if (items.size >= 100) "First 100 items of that channel" else null
                SearchOutcome(items, note, isCollection = true)
            }
        }
        else -> {
            val info = StreamInfo.getInfo(service, url)
            val item = SongResult(
                url = info.url,
                title = info.name ?: "Untitled",
                uploader = info.uploaderName ?: "",
                duration = info.duration,
                kind = kindForDuration(
                    info.duration,
                    option == SourceOption.SOUNDCLOUD || option == SourceOption.BANDCAMP
                ),
                source = option.label
            )
            return SearchOutcome(listOf(item), null)
        }
    }
}

suspend fun searchAll(text: String, enabled: Set<String>): SearchOutcome {
    ensureNewPipe()
    val query = text.trim()
    if (query.isEmpty()) return SearchOutcome(emptyList(), "Type a song name or paste a link")

    if (isSpotifyText(query)) {
        val url = toSpotifyUrl(query)
        val title = try {
            spotifyTrackTitle(url)
        } catch (e: Exception) {
            throw IOException("Could not read that Spotify link: ${describeError(e)}")
        } ?: throw IOException("Could not read that Spotify link")
        val one = searchOne(SourceOption.YOUTUBE, title, 20)
        if (one.items.isEmpty()) {
            val reason = one.error ?: "No results found"
            return SearchOutcome(
                emptyList(),
                "Spotify link gave \"$title\" but YouTube returned: $reason"
            )
        }
        return SearchOutcome(
            one.items,
            "Spotify link: searched YouTube for \"$title\" (Spotify audio can't be downloaded)"
        )
    }

    if (text.trim().let { looksLikeLink(it) }) {
        return linkResults(query)
    }

    val perSourceResults = searchSources(query, enabled, 20)
    val merged = mergeInterleaved(perSourceResults, 20)
    val reports = perSourceResults.map { r ->
        SourceReport(r.option.id, r.option.label, r.items.size, if (r.items.isEmpty()) r.error else null, r.ms)
    }
    val failures = perSourceResults.mapNotNull { r ->
        if (r.error != null) {
            if (perSourceResults.size == 1) r.error else "${r.option.label}: ${r.error}"
        } else {
            null
        }
    }
    val note = when {
        merged.isEmpty() && failures.isNotEmpty() -> failures.joinToString("\n")
        merged.isEmpty() -> "No results found"
        failures.isNotEmpty() -> "Some sources failed: ${failures.joinToString(" · ")}"
        else -> null
    }
    return SearchOutcome(merged, note, reports = reports)
}

/** Runs a tiny search against one source to check it is reachable right now. */
suspend fun testSource(option: SourceOption): SourceReport {
    ensureNewPipe()
    val started = System.currentTimeMillis()
    val res = withContext(Dispatchers.IO) {
        withTimeoutOrNull(12000L) {
            val first = searchOne(option, "music", 3)
            // Bandcamp's "music" search is all artist entries; retry with a
            // track query so the source gets a real health check.
            if (first.items.isEmpty() && option == SourceOption.BANDCAMP) {
                searchOne(option, "quran", 3)
            } else {
                first
            }
        }
    }
    val elapsed = System.currentTimeMillis() - started
    if (res == null) return SourceReport(option.id, option.label, 0, "Timed out after 12 seconds", elapsed)
    val err = if (res.items.isEmpty()) (res.error ?: "No results for the test query") else null
    return SourceReport(option.id, option.label, res.items.size, err, elapsed)
}

/**
 * Search playlists across the enabled NewPipe sources. YouTube accepts the
 * "playlists" content filter; other services ignore unknown filters or throw,
 * and their errors are collected into the note like a normal search.
 */
suspend fun searchPlaylists(text: String, enabled: Set<String>): SearchOutcome = coroutineScope {
    ensureNewPipe()
    val query = text.trim()
    if (query.isEmpty()) return@coroutineScope SearchOutcome(emptyList(), "Type something to search playlists")
    val chosen = SourceOption.values().filter { it.id in enabled && it.serviceId >= 0 }
    val options = if (chosen.isEmpty()) listOf(SourceOption.YOUTUBE) else chosen
    val parts = options.map { option ->
        async(Dispatchers.IO) {
            val started = System.currentTimeMillis()
            try {
                val service = serviceFor(option)
                val extractor = service.getSearchExtractor(query, listOf("playlists"), "")
                extractor.fetchPage()
                val info = SearchInfo.getInfo(extractor)
                val err = errorText(info)
                val lists = info.relatedItems.orEmpty()
                    .filterIsInstance<PlaylistInfoItem>()
                val mapped = lists.take(20).map { pl ->
                    SongResult(
                        url = pl.url,
                        title = pl.name ?: "Untitled playlist",
                        uploader = pl.uploaderName ?: "",
                        duration = 0,
                        kind = "playlist",
                        source = option.label
                    )
                }
                OneSource(option, mapped, if (mapped.isEmpty()) err else null, System.currentTimeMillis() - started)
            } catch (e: Exception) {
                OneSource(option, emptyList(), describeError(e), System.currentTimeMillis() - started)
            }
        }
    }.awaitAll()
    val merged = mergeInterleaved(parts, 20)
    val reports = parts.map { r ->
        SourceReport(r.option.id, r.option.label, r.items.size, if (r.items.isEmpty()) r.error else null, r.ms)
    }
    val failures = parts.mapNotNull { r ->
        if (r.error != null) {
            if (parts.size == 1) r.error else "${r.option.label}: ${r.error}"
        } else null
    }
    val note = when {
        merged.isEmpty() && failures.isNotEmpty() -> failures.joinToString("\n")
        merged.isEmpty() -> "No playlists found"
        failures.isNotEmpty() -> "Some sources failed: ${failures.joinToString(" · ")}"
        else -> null
    }
    SearchOutcome(merged, note, reports = reports)
}
