package com.ace.songgrab

import android.os.Environment
import android.os.StatFs
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private fun dirSize(dir: java.io.File?): Long {
    if (dir == null || !dir.exists()) return 0L
    var total = 0L
    return try {
        dir.walkTopDown().forEach { f ->
            if (f.isFile) total += f.length()
        }
        total
    } catch (_: Exception) {
        total
    }
}

@Composable
fun StatsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { prefsOf(context) }
    var history by remember { mutableStateOf(loadHistoryList(prefs)) }
    var tick by remember { mutableStateOf(0) }
    val historyCount = history.size
    val totalSize = history.sumOf { it.size }
    val cacheSize = remember(tick) { dirSize(java.io.File(context.cacheDir, "dl")) + dirSize(context.cacheDir) }
    val storage = remember(tick) {
        try {
            val stat = StatFs(Environment.getExternalStorageDirectory().path)
            Pair(stat.availableBytes, stat.totalBytes)
        } catch (_: Exception) {
            Pair(0L, 0L)
        }
    }
    val bySource = remember(history) {
        history.groupBy { entrySource(it) }.mapValues { it.value.size }.toList()
            .sortedByDescending { it.second }
    }
    val byExt = remember(history) {
        history.groupBy { entryExt(it) }.mapValues { it.value.size }.toList()
            .sortedByDescending { it.second }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) {
                Text("Back")
            }
            Spacer(Modifier.padding(horizontal = 4.dp))
            Text("Stats & storage", style = MaterialTheme.typography.headlineSmall)
        }
        Spacer(Modifier.height(8.dp))
        Text("Saved files", style = MaterialTheme.typography.titleMedium)
        AnimatedCount(
            value = historyCount.toLong(),
            textStyle = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            format = { "$it files in history" }
        )
        AnimatedCount(
            value = totalSize,
            textStyle = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            format = { "${formatByteSize(it)} total size" }
        )
        Spacer(Modifier.height(10.dp))
        Text("Phone storage", style = MaterialTheme.typography.titleMedium)
        AnimatedCount(
            value = storage.first,
            textStyle = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            format = { "${formatByteSize(it)} free of ${formatByteSize(storage.second)}" }
        )
        Spacer(Modifier.height(10.dp))
        Text("Cache", style = MaterialTheme.typography.titleMedium)
        AnimatedCount(
            value = cacheSize,
            textStyle = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            format = { "${formatByteSize(it)} temp download / cache used" }
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val dl = java.io.File(context.cacheDir, "dl")
                try {
                    dl.listFiles()?.forEach { it.delete() }
                } catch (_: Exception) {
                }
                tick++
            }) {
                Text("Clear cache")
            }
            OutlinedButton(onClick = {
                prefs.edit().remove("history").apply()
                DownloadHub.history = emptyList()
                history = emptyList()
            }) {
                Text("Clear history")
            }
        }
        Spacer(Modifier.height(14.dp))
        if (bySource.isNotEmpty()) {
            Text("By source", style = MaterialTheme.typography.titleMedium)
            for ((source, count) in bySource) {
                Text("$source · $count", style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(10.dp))
        }
        if (byExt.isNotEmpty()) {
            Text("By type", style = MaterialTheme.typography.titleMedium)
            for ((ext, count) in byExt) {
                Text(".$ext · $count", style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(10.dp))
        }
        Spacer(Modifier.height(24.dp))
    }
}

private fun entryExt(entry: HistoryEntry): String {
    val name = entry.name().lowercase()
    val dot = name.lastIndexOf('.')
    return if (dot > 0) name.substring(dot + 1) else "file"
}

private fun HistoryEntry.name(): String {
    return path.substringAfterLast('/')
}
