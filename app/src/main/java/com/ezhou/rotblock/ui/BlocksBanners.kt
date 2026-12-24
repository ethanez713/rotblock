package com.ezhou.rotblock.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ezhou.rotblock.data.PendingChange
import com.ezhou.rotblock.data.RotblockSettings
import com.ezhou.rotblock.pause.BudgetStatus
import com.ezhou.rotblock.readout.formatDuration
import com.ezhou.rotblock.setup.Requirement
import com.ezhou.rotblock.setup.RequirementId
import com.ezhou.rotblock.setup.blocking
import com.ezhou.rotblock.workout.WorkoutMode

/**
 * Says, on the screen people actually look at, that the rules below are not running.
 *
 * Deliberately states the consequence first and the permission second. "Grant the accessibility
 * permission" is a sentence about Android; "none of these are being enforced" is a sentence about
 * the thing the user came here to check.
 */
@Composable
internal fun NotEnforcingBanner(
    broken: List<Requirement>,
    onOpenSetup: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                if (broken.any { it.id == RequirementId.ENFORCEMENT }) {
                    "Nothing is being blocked"
                } else {
                    "Blocking is not working properly"
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(Modifier.height(4.dp))
            // The first one only: a stack of consequences on the main screen reads as a wall of
            // red, and the Setup tab is where the whole list belongs.
            Text(
                broken.first().consequence,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = onOpenSetup) {
                Text(if (broken.size > 1) "Fix ${broken.size} problems" else "Fix this")
            }
        }
    }
}

@Composable
internal fun PauseBanner(
    settings: RotblockSettings,
    nowMs: Long,
    budget: BudgetStatus?,
    onEndPause: () -> Unit,
    onEndAllScoped: () -> Unit,
    onPause: () -> Unit,
) {
    val paused = settings.isPaused(nowMs)
    val scoped = settings.activeScopedPauses(nowMs)
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (paused) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            if (paused) {
                Text(
                    "Paused — nothing is being blocked",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "Blocking comes back on its own in ${formatDuration(settings.pausedUntilMs - nowMs)}.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onEndPause) { Text("Resume blocking now") }
            } else {
                Text(
                    if (scoped.isEmpty()) "Blocking is on" else "Blocking is on — ${scoped.size} app${if (scoped.size == 1) "" else "s"} paused",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    if (scoped.isEmpty()) {
                        budget.describe()
                    } else {
                        // The paused apps carry their own countdown and Resume on their cards below;
                        // this is the roll-up and the one-tap way out of all of them.
                        "The rest of your rules are still blocking. Each paused app lifts on its own."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Row {
                    TextButton(onClick = onPause) { Text("Pause blocking") }
                    if (scoped.isNotEmpty()) {
                        TextButton(onClick = onEndAllScoped) { Text("Resume all") }
                    }
                }
            }
        }
    }
}

/**
 * Workout mode's on/off, on the screen that lists the rules it overrides.
 *
 * The switch lives here, and so does the allowlist, because both are about what the rules below
 * will do. The app to watch and the two intervals stay in Setup: they are set once and never
 * looked at again, whereas these two change what you are looking at on this screen.
 *
 * [nowMs] is the screen's own one-second heartbeat, and taking it as a parameter is what makes the
 * live state honest -- a workout starting or ending is not a settings change and emits nothing this
 * screen collects, so without recomposing on the heartbeat the banner would sit on a stale answer.
 */
@Composable
internal fun WorkoutBanner(
    enabled: Boolean,
    allowedCount: Int,
    nowMs: Long,
    onChange: (Boolean) -> Unit,
    onOpenAllowlist: () -> Unit,
) {
    val liveUntilMs = WorkoutMode.activeUntilMs(nowMs)
    Card(
        colors = CardDefaults.cardColors(
            // Live gets a colour of its own, and deliberately not the pause banner's error colour:
            // that one means "nothing is being blocked", and this is the exact opposite.
            containerColor = if (liveUntilMs != null) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (liveUntilMs != null) "Workout in progress" else "Workout mode",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (liveUntilMs != null) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        when {
                            liveUntilMs != null && allowedCount > 0 ->
                                "Every rule below is blocking, whatever its own allowance says — " +
                                    "outside the apps you allow."
                            liveUntilMs != null ->
                                "Every rule below is blocking, whatever its own allowance says."
                            enabled -> "Waiting for a workout to start."
                            else -> "Block everything below while you are training."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (liveUntilMs != null) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                Switch(checked = enabled, onCheckedChange = onChange)
            }
            // Only once the mode is on: an allowlist for something switched off is a setting for
            // nothing, and the empty card has one job, which is the switch.
            if (enabled) {
                TextButton(onClick = onOpenAllowlist, contentPadding = PaddingValues(0.dp)) {
                    Text(
                        if (allowedCount == 0) {
                            "Allow some apps through"
                        } else {
                            "$allowedCount ${if (allowedCount == 1) "app" else "apps"} allowed through"
                        },
                    )
                }
            }
        }
    }
}

private fun BudgetStatus?.describe(): String {
    if (this == null) return "Pause it from the block screen when you genuinely need something."
    val parts = buildList {
        pausesRemaining?.let { add("$it ${if (it == 1) "pause" else "pauses"} left today") }
        minutesRemaining?.let { add("$it min of pause time left") }
    }
    return if (parts.isEmpty()) "Pauses are unlimited today." else parts.joinToString(" · ")
}

/**
 * A loosening edit waiting out its delay. Shown above the policies because the countdown is the
 * thing you most need to see -- and because cancelling it is meant to be the easy option.
 */
@Composable
internal fun PendingChangeCard(
    change: PendingChange,
    nowMs: Long,
    onCancel: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                "Waiting: ${change.description}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                if (change.applyAtMs > nowMs) {
                    "Takes effect in ${formatDuration(change.applyAtMs - nowMs)}. " +
                        "What is set now stays in force until then."
                } else {
                    "Applying now."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onCancel) { Text("Cancel this change") }
        }
    }
}
