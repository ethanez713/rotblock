package com.ezhou.rotblock.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.unit.dp
import com.ezhou.rotblock.data.RotblockSettings
import com.ezhou.rotblock.workout.WorkoutMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Every enabled rule blocks, the screen goes greyscale, and rotblock nudges you if you drift back
 * onto your phone -- outside the allowlist, and for as long as the workout app's own notification says a workout is running,
 * or until [WorkoutMode.capMs] runs out, whichever comes first. See the requirements list above for
 * whether the automatic half of this is actually working; the manual button below works either way.
 */
@Composable
internal fun WorkoutControls(settings: RotblockSettings, viewModel: RotblockViewModel) {
    Text(
        "While a workout is running, every enabled rule blocks, the screen goes greyscale, and " +
            "rotblock nudges you if you drift onto your phone — apart from the apps you allow " +
            "through, which are chosen on the Blocks screen.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))

    // The switch itself lives on the Blocks screen, next to the rules it overrides. Saying so is
    // not optional: without it this section is a set of knobs for something with no visible way to
    // turn on, which reads as broken rather than as configured elsewhere.
    if (!settings.workoutModeEnabled) {
        Text(
            "Switched on from the Blocks screen, next to your rules.",
            style = MaterialTheme.typography.bodyMedium,
        )
        return
    }

    Spacer(Modifier.height(4.dp))
    WorkoutAppPicker(
        currentPackage = settings.workoutAppPackage,
        onPick = { viewModel.setWorkoutAppPackage(it) },
    )

    ChoiceRow(
        label = "Remind me after",
        selected = settings.workoutReminderSeconds,
        options = listOf(30 to "30s", 60 to "1 min", 120 to "2 min", 300 to "5 min"),
        onChange = { viewModel.setWorkoutReminderSeconds(it) },
    )

    ChoiceRow(
        label = "Give up after",
        selected = settings.workoutCapMinutes,
        options = listOf(60 to "1 hour", 120 to "2 hours", 180 to "3 hours", 240 to "4 hours"),
        onChange = { viewModel.setWorkoutCapMinutes(it) },
    )
    Text(
        "A workout that never ends stops overriding your rules after this.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Spacer(Modifier.height(12.dp))
    val activeUntil = WorkoutMode.activeUntilMs()
    if (activeUntil != null) {
        Text(
            "Live since ${clockTime(WorkoutMode.startedAtMs)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
    }
    TextButton(
        onClick = {
            if (activeUntil != null) viewModel.endWorkoutNow() else viewModel.startWorkoutNow()
        },
        contentPadding = PaddingValues(0.dp),
    ) { Text(if (activeUntil != null) "End workout mode" else "Start a workout now") }
}

/** A picker for the app whose notification [WorkoutListener] watches, reusing [loadLaunchableApps]. */
@Composable
private fun WorkoutAppPicker(currentPackage: String, onPick: (String) -> Unit) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<InstalledApp>>(emptyList()) }
    var showDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            loadLaunchableApps(context.packageManager, exclude = context.packageName)
        }
    }
    val current = remember(apps, currentPackage) { apps.firstOrNull { it.packageName == currentPackage } }

    Row(
        Modifier
            .fillMaxWidth()
            .clickable { showDialog = true }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        current?.icon?.let {
            Image(bitmap = it, contentDescription = null, modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text("Workout app", style = MaterialTheme.typography.bodyMedium)
            Text(
                current?.label ?: currentPackage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text("Workout app") },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(apps, key = { it.packageName }) { app ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onPick(app.packageName)
                                    showDialog = false
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            app.icon?.let {
                                Image(bitmap = it, contentDescription = null, modifier = Modifier.size(32.dp))
                                Spacer(Modifier.width(12.dp))
                            }
                            Text(app.label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDialog = false }) { Text("Close") }
            },
        )
    }
}
