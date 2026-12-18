package com.ace.songgrab

import android.os.Build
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
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp

@Composable
fun DebugScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val prefs = remember { prefsOf(context) }
    var crash by remember { mutableStateOf(readCrash(context)) }
    val prefsText = remember {
        buildString {
            val all = prefs.all.toSortedMap()
            for ((key, value) in all) {
                val text = value?.toString().orEmpty()
                val shown = if (text.length > 400) text.take(400) + "…" else text
                appendLine("$key = $shown")
            }
        }
    }
    val report = buildString {
        appendLine("Sonar debug")
        appendLine("version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine("build sha: ${BuildConfig.GIT_SHA}")
        appendLine("android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("device: ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("last error: ${prefs.getString("last_error", "none")}")
        appendLine()
        appendLine("prefs:")
        append(prefsText)
        if (crash != null) {
            appendLine()
            appendLine("crash:")
            append(crash)
        }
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
            Text("Debug info", style = MaterialTheme.typography.headlineSmall)
        }
        Spacer(Modifier.height(8.dp))
        Text("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.titleMedium)
        Text("Build sha ${BuildConfig.GIT_SHA}", style = MaterialTheme.typography.bodyMedium)
        Text(
            "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
        Text("Last error", style = MaterialTheme.typography.titleMedium)
        Text(
            prefs.getString("last_error", "none") ?: "none",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
        Text("Settings and saved values", style = MaterialTheme.typography.titleMedium)
        SelectionContainer {
            Text(
                prefsText.ifBlank { "empty" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(12.dp))
        Text("Last crash", style = MaterialTheme.typography.titleMedium)
        if (crash == null) {
            Text(
                "No crash report saved",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            SelectionContainer {
                Text(crash.orEmpty(), style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = {
                clearCrash(context)
                crash = null
            }) {
                Text("Clear crash report")
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { clipboard.setText(AnnotatedString(report)) }) {
                Text("Copy debug info")
            }
            OutlinedButton(onClick = {
                recordLastError(context, "manual mark from debug screen")
            }) {
                Text("Mark error time")
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
