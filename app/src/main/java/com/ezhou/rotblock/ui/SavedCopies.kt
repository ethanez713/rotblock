package com.ezhou.rotblock.ui

import android.net.Uri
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.ezhou.rotblock.diag.CaptureStore
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** A copy of every rule, setting and history row, written wherever the user chooses. */
@Composable
internal fun ExportControls(onExport: (Uri, (saved: Boolean) -> Unit) -> Unit) {
    var saved by remember { mutableStateOf<Boolean?>(null) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) onExport(uri) { saved = it }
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
            saved = null
            launcher.launch("rotblock-${LocalDate.now()}.json")
        },
        contentPadding = PaddingValues(0.dp),
    ) { Text("Export a copy") }
    SaveResult(saved)
}

/** Says how a save went. A copy that silently was not written is worse than none. */
@Composable
private fun SaveResult(saved: Boolean?) {
    if (saved == null) return
    Text(
        if (saved) "Saved." else "Could not write that file. Nothing was saved.",
        style = MaterialTheme.typography.bodySmall,
        color = if (saved) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
    )
}

/** One row of the diagnostics list: the file plus a summary read out of its own JSON. */
private data class CaptureRow(val file: File, val atMs: Long, val summary: String)

/**
 * A capture is read back just far enough to show one honest line per row -- what was in front of
 * you and whether the service was even bound to say -- without parsing the whole file for a list
 * nobody is reading closely yet.
 */
private fun summarize(json: JSONObject): String {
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

private fun loadCaptureRows(dir: File): List<CaptureRow> =
    CaptureStore(dir).list().map { file ->
        val parsed = runCatching { JSONObject(file.readText()) }
        CaptureRow(
            file = file,
            atMs = parsed.getOrNull()?.optLong("capturedAtMs") ?: 0L,
            summary = parsed.map { summarize(it) }.getOrDefault("unreadable capture"),
        )
    }

/**
 * One capture per tap of the diagnostics Quick Settings tile, kept as plain files rather than
 * anything in the database -- see [CaptureStore]. Export is SAF-only, the
 * same as [ExportControls]: no `ACTION_SEND`, because a capture holds page URLs and on-screen
 * text and this app does not get to decide that leaving the device is fine.
 */
@Composable
internal fun DiagnosticsControls(onSave: (File, Uri, (saved: Boolean) -> Unit) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dir = remember { CaptureStore.directoryFor(context) }
    var rows by remember { mutableStateOf<List<CaptureRow>>(emptyList()) }
    var refreshToken by remember { mutableStateOf(0) }
    var pendingSave by rememberSaveable { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf<Boolean?>(null) }

    LaunchedEffect(refreshToken) {
        rows = withContext(Dispatchers.IO) { loadCaptureRows(dir) }
    }

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val name = pendingSave
        pendingSave = null
        if (uri != null && name != null) onSave(File(dir, name), uri) { saved = it }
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
                Text(localTime(row.atMs, "yyyy-MM-dd HH:mm:ss"), style = MaterialTheme.typography.bodyMedium)
                Text(
                    row.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(
                onClick = {
                    pendingSave = row.file.name
                    saved = null
                    saveLauncher.launch(row.file.name)
                },
                contentPadding = PaddingValues(0.dp),
            ) { Text("Save a copy") }
        }
    }
    SaveResult(saved)
    Spacer(Modifier.height(8.dp))
    TextButton(
        onClick = {
            scope.launch {
                withContext(Dispatchers.IO) { CaptureStore(dir).deleteAll() }
                refreshToken++
            }
        },
        contentPadding = PaddingValues(0.dp),
    ) { Text("Delete all") }
}
