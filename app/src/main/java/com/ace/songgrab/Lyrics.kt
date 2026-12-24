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
import java.io.IOException

/**
 * 2.8: the old lyrics.ovh-only fetch (which showed "Lyrics service returned
 * HTTP 400" for Arabic or unusual titles) now goes through the same robust
 * multi-source lookup as the rest of Sonar, with the lyrics cache and a
 * friendly "No lyrics found for this song" on a miss.
 */
fun lyricsArtistTitle(item: SongResult): Pair<String, String> {
    return bestLyricsArtistTitle(item)
}

fun fetchLyrics(artist: String, title: String): String {
    return try {
        fetchLyricsSmart(artist, title)
    } catch (e: IOException) {
        throw IOException("No lyrics found for this song")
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
