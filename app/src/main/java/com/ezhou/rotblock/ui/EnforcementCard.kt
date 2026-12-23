package com.ezhou.rotblock.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ezhou.rotblock.service.EnforcementStatus
import com.ezhou.rotblock.workout.WorkoutMode
import kotlinx.coroutines.delay

/**
 * What enforcement believes right now, and the last few things it decided.
 *
 * Here because every failure this app has had presents identically: the app is on screen and
 * nothing happens. Whether that is a dropped target, an unreadable address bar, a pause still
 * running, or a service that is not bound at all is invisible from the outside, and guessing at it
 * from the block screen's absence is how an afternoon disappears.
 */
@Composable
internal fun EnforcementCard() {
    var snapshot by remember { mutableStateOf(EnforcementStatus.snapshot()) }
    var expanded by remember { mutableStateOf(false) }

    // Only while this screen is composed, so nothing polls in the background.
    LaunchedEffect(Unit) {
        while (true) {
            snapshot = EnforcementStatus.snapshot()
            delay(1_000)
        }
    }

    Text("Right now", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(4.dp))
    Text(
        "What the service currently thinks is on screen. If something is not being counted, this " +
            "is where it shows.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(12.dp))

    Card(colors = CardDefaults.cardColors()) {
        Column(Modifier.padding(16.dp)) {
            StatusRow("Service", if (snapshot.connected) "running" else "not connected")
            StatusRow("Foreground app", snapshot.currentPackage ?: "—")
            StatusRow("Enforcing", snapshot.currentTargetId ?: "nothing")
            StatusRow(
                "Counting time against",
                snapshot.accruingTargetId
                    ?: if (snapshot.interstitialShowing) "nothing (our screen is up)" else "nothing",
            )
            StatusRow(
                "Last screen read",
                snapshot.lastRead?.let { read ->
                    val age = (System.currentTimeMillis() - snapshot.lastReadAtMs) / 1000
                    "$read (${age}s ago)"
                } ?: "none yet",
            )
            // Only while a workout is live. A row reading "not in a workout" would be there almost
            // always, saying nothing, on the one panel whose value is that everything on it is
            // worth reading -- and workout mode overrides every rule on the phone, so the minutes
            // it was on are exactly the ones a puzzling block has to be explained against.
            snapshot.workoutUntilMs?.let { until ->
                // Whether it reaches the app in front is a separate fact from whether it is on, and
                // it is the one this panel is for: with an allowed app up, every rule behaves
                // normally while a workout is running, which reads as workout mode being broken
                // unless the row says so.
                val reaching = WorkoutMode.overrideUntilMs(snapshot.currentPackage) != null
                StatusRow(
                    "Workout mode",
                    "on (${snapshot.workoutSource ?: "unknown"}), until ${clockTime(until)} at the latest" +
                        if (reaching) "" else " — allowing ${snapshot.currentPackage}",
                )
            }

            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "Hide what happened" else "Show what happened")
            }

            if (expanded) {
                SelectionContainer {
                    Column {
                        if (snapshot.trail.isEmpty()) {
                            Text(
                                "Nothing yet. Open a blocked app and come back.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        snapshot.trail.forEach { entry ->
                            Text(
                                buildString {
                                    append(clockTime(entry.atMs))
                                    append("  ")
                                    append(entry.text)
                                    if (entry.repeats > 1) append("  ×${entry.repeats}")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(150.dp),
        )
        Text(value, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }
}

internal fun clockTime(atMs: Long): String {
    val local = java.time.Instant.ofEpochMilli(atMs).atZone(java.time.ZoneId.systemDefault())
    return "%02d:%02d:%02d".format(local.hour, local.minute, local.second)
}
