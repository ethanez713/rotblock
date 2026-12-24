package com.ezhou.rotblock.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ezhou.rotblock.data.RotblockSettings
import com.ezhou.rotblock.diag.Diagnostics
import com.ezhou.rotblock.setup.RequirementId
import com.ezhou.rotblock.setup.blocking
import com.ezhou.rotblock.setup.isInstalledFromStore
import com.ezhou.rotblock.workout.WorkoutMode

@Composable
fun SetupScreen(viewModel: RotblockViewModel, settings: RotblockSettings) {
    val context = LocalContext.current
    val policies by viewModel.policies.collectAsStateWithLifecycle()

    // One list, shared with onboarding and the Blocks banner, re-read while you look at it.
    val requirements = rememberRequirements(settings, policies)
    val consent = rememberConsentGate(settings)
    val sideloaded = remember { !isInstalledFromStore(context) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        Text(
            "Setup",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            when {
                requirements.blocking.isNotEmpty() ->
                    "Something below is stopping rules from being enforced."
                // Everything required is fine and something optional is not, which is its own
                // sentence: a screen that says "all good" above a red card is not to be believed.
                requirements.any { !it.isReady } ->
                    "Rules are being enforced. Something optional below is not working."
                else -> "Everything rotblock needs is in place."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            requirements.forEach { requirement ->
                RequirementCard(requirement, onNeedsConsent = consent.onNeedsConsent)
            }
        }

        Spacer(Modifier.height(20.dp))

        // Everything below is collapsed, and each header carries the setting's current value, so
        // the screen reads as a short list of answers rather than eight essays. The requirement
        // cards above are the exception and stay open: they are the only part of this screen that
        // is ever urgent, and one that has to be opened to be seen is one nobody sees.
        Section("Letting something through", pauseSummary(settings)) {
            LettingThroughControls(settings, viewModel)
        }
        Section("The countdown readout", countdownSummary(settings)) {
            CountdownControls(settings)
        }
        Section("Workout mode", workoutSummary(settings)) {
            WorkoutControls(settings, viewModel)
        }
        Section(
            "Finding a scrolled-away page",
            if (settings.revealAddressBar) "On" else "Off",
        ) { RevealControls(settings) }
        Section("Testing the block screen", blockTestSummary(settings)) {
            BlockScreenTestControls(context)
        }
        Section("Keeping a copy", "Write every rule and all history to a file") {
            ExportControls(viewModel::export)
        }
        Section("Diagnostic captures", diagnosticsSummary()) {
            DiagnosticsControls(viewModel::saveCapture)
        }

        Spacer(Modifier.height(28.dp))
        EnforcementCard()

        // Only for a sideloaded build, and only while enforcement is not running. "Restricted
        // settings" is a story about a switch that would not turn on, so once it is on this card
        // is a paragraph about a problem that has already been solved, sitting under the one
        // screen where every extra word costs.
        val enforcementReady = requirements.firstOrNull {
            it.id == RequirementId.ENFORCEMENT
        }?.isReady ?: false
        if (sideloaded && !enforcementReady) {
            Spacer(Modifier.height(28.dp))
            AdbCard(context)
        }
        Spacer(Modifier.height(40.dp))
    }
}

/**
 * One collapsed setting group: what it is, what it is currently set to, and the controls behind a
 * tap.
 *
 * The summary is the point rather than decoration. This screen is read to answer "what is it doing
 * right now", and a header that says "60s wait · 3 a day" answers that without opening anything --
 * which is what lets the explanations stay long enough to be worth reading when they are opened.
 */
@Composable
private fun Section(title: String, summary: String, content: @Composable () -> Unit) {
    var expanded by rememberSaveable(title) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = if (expanded) "Hide" else "Show",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (expanded) {
            Column(Modifier.padding(bottom = 12.dp)) { content() }
        }
    }
}

private fun pauseSummary(settings: RotblockSettings): String {
    val cooldown = if (settings.cooldownSeconds == 0) "no wait" else "${settings.cooldownSeconds}s wait"
    val perDay = if (settings.maxPausesPerDay == 0) "unlimited" else "${settings.maxPausesPerDay} a day"
    val loosening = when (val m = settings.weakeningDelayMinutes) {
        0 -> "loosening applies at once"
        in 1..59 -> "loosening waits ${m}m"
        else -> "loosening waits ${"${m / 60}h ${m % 60}m".removeSuffix(" 0m")}"
    }
    return "$cooldown · $perDay · $loosening"
}

private fun countdownSummary(settings: RotblockSettings): String = when {
    settings.hudEnabled && settings.hudNotification -> "Ring and notification"
    settings.hudEnabled -> "Ring, ${settings.hudOpacityPercent}% solid"
    settings.hudNotification -> "Notification only"
    // Named rather than left as "Off", because an absent readout is supposed to mean "nothing is
    // being counted" -- and that reading is only honest if it is obvious you switched it off.
    else -> "Off — nothing will show while time is spent"
}

/**
 * "Live" reads straight off [WorkoutMode], not off [settings] -- the toggle only says whether the
 * feature may run, and a workout starting or ending fires no settings change at all.
 */
private fun workoutSummary(settings: RotblockSettings): String = when {
    !settings.workoutModeEnabled -> "Off"
    WorkoutMode.activeUntilMs() != null -> "Live now"
    else -> "On, nothing running"
}

private fun blockTestSummary(settings: RotblockSettings): String = when {
    settings.blockTestAtMs == 0L -> "Never tested"
    settings.blockTestSeen -> "Last test: the block screen appeared"
    else -> "Last test: nothing appeared"
}

private fun diagnosticsSummary(): String {
    val at = Diagnostics.lastCaptureAtMs
    return if (at == 0L) "Never captured" else "Last capture ${clockTime(at)}"
}

@Composable
private fun AdbCard(context: Context) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("If Android hides the accessibility toggle", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                "Android 13+ puts accessibility behind “Restricted settings” for sideloaded apps. " +
                    "Run this over ADB once and the toggle becomes available:",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            SelectionContainer {
                Text(
                    "adb shell appops set ${context.packageName} " +
                        "ACCESS_RESTRICTED_SETTINGS allow\n\n" +
                        "# optional, enables the greyscale option:\n" +
                        "adb shell pm grant ${context.packageName} " +
                        "android.permission.WRITE_SECURE_SETTINGS",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "On a Galaxy, also set Battery to Unrestricted and take rotblock out of " +
                    "“Deep sleeping apps”, or One UI will kill the service.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
