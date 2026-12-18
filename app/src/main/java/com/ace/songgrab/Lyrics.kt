package com.ace.songgrab

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Lyrics come from lyrics.ovh, a free public lyrics API that needs no key.
 * Artist and title are taken from the result row; anything in brackets in the
 * title is dropped so "(Official Video)" does not break the lookup.
 */
fun lyricsArtistTitle(item: SongResult): Pair<String, String> {
    val artist = item.uploader
        .replace(Regex("(?i)\\s*-\\s*topic$"), "")
        .trim()
    var title = item.title
    title = title.replace(Regex("\\([^)]*\\)"), " ")
    title = title.replace(Regex("\\[[^]]*]"), " ")
    title = title.replace(Regex("(?i)\\s*(official\\s*)?(video|audio|lyrics?|visualizer|clip)\\s*$"), " ")
    if (title.contains(" - ")) {
        val parts = title.split(" - ", limit = 2)
        title = parts[1]
    }
    title = title.replace(Regex("\\s+"), " ").trim()
    return Pair(artist.ifBlank { "Unknown" }, title.ifBlank { item.title })
}

fun fetchLyrics(artist: String, title: String): String {
    val url = "https://api.lyrics.ovh/v1/" +
        URLEncoder.encode(artist, "UTF-8") + "/" + URLEncoder.encode(title, "UTF-8")
    val conn = URL(url).openConnection() as HttpURLConnection
    conn.connectTimeout = 15000
    conn.readTimeout = 15000
    conn.setRequestProperty("User-Agent", NetDownloader.USER_AGENT)
    try {
        if (conn.responseCode == 404) {
            throw IOException("No lyrics found for \"$title\" by $artist")
        }
        if (conn.responseCode !in 200..299) {
            throw IOException("Lyrics service returned HTTP ${conn.responseCode}")
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        val lyrics = JSONObject(body).optString("lyrics")
        if (lyrics.isBlank()) throw IOException("No lyrics found for \"$title\" by $artist")
        return lyrics.replace(Regex("\\r\\n?"), "\n").trim()
    } finally {
        conn.disconnect()
    }
}

@Composable
fun LyricsDialog(
    title: String,
    lyrics: String?,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, maxLines = 2) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                when {
                    loading -> Text("Looking up lyrics…", style = MaterialTheme.typography.bodyMedium)
                    error != null -> {
                        Text(error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(6.dp))
                        TextButton(onClick = onRetry) {
                            Text("Try again")
                        }
                    }
                    lyrics != null -> {
                        SelectionContainer {
                            Text(lyrics, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}
