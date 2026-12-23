package com.ezhou.rotblock.ui

import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.ezhou.rotblock.Rotblock
import com.ezhou.rotblock.data.buildExport
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A copy of every rule, setting and history row, written wherever the user chooses. */
@Composable
internal fun ExportControls() {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            withContext(Dispatchers.IO) {
                val json = buildExport(
                    db = Rotblock.database(context),
                    settings = Rotblock.settings(context).current(),
                    nowMs = System.currentTimeMillis(),
                )
                context.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
            }
        }
    }

    Text(
        "A reinstall or a lost phone loses every rule and all history, and this is the only way " +
            "to keep a copy. There is deliberately no way to read one back in: restoring rules " +
            "would apply any loosening in them instantly, which is the one thing this app exists " +
            "to stop.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))
    TextButton(
        onClick = {
            launcher.launch("rotblock-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.json")
        },
        contentPadding = PaddingValues(0.dp),
    ) { Text("Export a copy") }
}

/** One row of the diagnostics list: the file plus a summary read out of its own JSON. */
private data class CaptureRow(val file: java.io.File, val atMs: Long, val summary: String)

private fun captureTimeLabel(atMs: Long): String {
    val local = java.time.Instant.ofEpochMilli(atMs).atZone(java.time.ZoneId.systemDefault())
    return "%04d-%02d-%02d %02d:%02d:%02d".format(
        local.year, local.monthValue, local.dayOfMonth, local.hour, local.minute, local.second,
    )
}

/**
 * A capture is read back just far enough to show one honest line per row -- what was in front of
 * you and whether the service was even bound to say -- without parsing the whole file for a list
 * nobody is reading closely yet.
 */
private fun summarize(json: org.json.JSONObject): String {
    val enforcement = json.optJSONObject("enforcement")
    if (enforcement == null || !enforcement.optBoolean("connected", false)) {
        return "service not bound"
    }
    val targetId = enforcement.optString("currentTargetId", "").takeIf { it.isNotBlank() }
    val pkg = enforcement.optString("currentPackage", "").takeIf { it.isNotBlank() }
    return when {
        targetId != null -> "$pkg → $targetId"
        pkg != null -> pkg
        else -> "nothing in front"
    }
}

private fun loadCaptureRows(dir: java.io.File): List<CaptureRow> =
    com.ezhou.rotblock.diag.CaptureStore(dir).list().map { file ->
        val parsed = runCatching { org.json.JSONObject(file.readText()) }
        CaptureRow(
            file = file,
            atMs = parsed.getOrNull()?.optLong("capturedAtMs") ?: 0L,
            summary = parsed.map { summarize(it) }.getOrDefault("unreadable capture"),
        )
    }

/**
 * One capture per tap of the diagnostics Quick Settings tile, kept as plain files rather than
 * anything in the database -- see [com.ezhou.rotblock.diag.CaptureStore]. Export is SAF-only, the
 * same as [ExportControls]: no `ACTION_SEND`, because a capture holds page URLs and on-screen
 * text and this app does not get to decide that leaving the device is fine.
 */
@Composable
internal fun DiagnosticsControls() {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val dir = remember { com.ezhou.rotblock.diag.CaptureStore.directoryFor(context) }
    var rows by remember { mutableStateOf<List<CaptureRow>>(emptyList()) }
    var refreshToken by remember { mutableStateOf(0) }
    var pendingSave by remember { mutableStateOf<java.io.File?>(null) }

    LaunchedEffect(refreshToken) {
        rows = withContext(Dispatchers.IO) { loadCaptureRows(dir) }
    }

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val file = pendingSave
        pendingSave = null
        if (uri == null || file == null) return@rememberLauncherForActivityResult
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(file.readBytes()) }
                }
            }
        }
    }

    Text(
        "A capture writes down everything rotblock currently believes about your phone to one " +
            "file: which app or site is in front and why it would or would not be blocked, plus " +
            "the on-screen text and page URLs that led to that answer. That makes a capture the " +
            "most sensitive thing this app holds -- treat one the way you would a screenshot, and " +
            "only save or share it when you mean to.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(6.dp))
    SelectionContainer {
        Text(
            "Files stay on this phone, never uploaded, at " +
                "/sdcard/Android/data/com.ezhou.rotblock/files/diagnostics/ -- pull one with a " +
                "computer attached:\nadb pull /sdcard/Android/data/com.ezhou.rotblock/files/diagnostics/",
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Spacer(Modifier.height(10.dp))

    if (rows.isEmpty()) {
        Text(
            "No captures yet. Open Quick Settings and tap the rotblock diagnostics tile.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }

    rows.forEach { row ->
        Row(
            Modifier.fillMaxWidth().padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(captureTimeLabel(row.atMs), style = MaterialTheme.typography.bodyMedium)
                Text(
                    row.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(
                onClick = {
                    pendingSave = row.file
                    saveLauncher.launch(row.file.name)
                },
                contentPadding = PaddingValues(0.dp),
            ) { Text("Save a copy") }
        }
    }
    Spacer(Modifier.height(8.dp))
    TextButton(
        onClick = {
            scope.launch {
                withContext(Dispatchers.IO) { com.ezhou.rotblock.diag.CaptureStore(dir).deleteAll() }
                refreshToken++
            }
        },
        contentPadding = PaddingValues(0.dp),
    ) { Text("Delete all") }
}
