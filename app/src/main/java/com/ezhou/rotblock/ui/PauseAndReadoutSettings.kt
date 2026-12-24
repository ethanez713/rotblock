package com.ezhou.rotblock.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ezhou.rotblock.Rotblock
import com.ezhou.rotblock.data.Dial
import com.ezhou.rotblock.data.RotblockSettings
import com.ezhou.rotblock.setup.blocking
import com.ezhou.rotblock.setup.canPostNotifications
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Every knob that decides how hard it is to let something through, in one place.
 *
 * The pause budget and the weakening delay share a section because they are the same question
 * asked twice: how much friction sits between wanting past a rule and being past it. A
 * pause buys minutes now, a weakening delay taxes the edit that would buy them permanently, and
 * neither can switch blocking off for good.
 */
@Composable
internal fun LettingThroughControls(settings: RotblockSettings, viewModel: RotblockViewModel) {
    val pending by viewModel.pendingChanges.collectAsStateWithLifecycle()

    @Composable
    fun DialRow(dial: Dial, shown: IntRange, steps: Int) {
        val waiting = pending.firstOrNull { it.targetId == dial.id }
        // Keyed on the waiting change as well as the value: queueing one leaves the value alone, and
        // the slider would otherwise stay where it was dropped, showing a setting not in force.
        key(waiting?.id) {
            SliderRow(
                label = dial.label,
                value = dial.read(settings).toFloat(),
                range = shown.first.toFloat()..shown.last.toFloat(),
                steps = steps,
                format = { dial.format(it.roundToInt()) },
                onChange = { viewModel.setDial(dial, it.roundToInt()) },
            )
        }
        if (waiting != null) {
            val now = rememberNow()
            LaunchedEffect(now >= waiting.applyAtMs) { if (now >= waiting.applyAtMs) viewModel.refresh() }
            PendingChangeCard(waiting, now, onCancel = { viewModel.cancelPending(waiting) })
        }
    }

    Text(
        "None of these can switch blocking off permanently — every pause still ends by itself. " +
            "Making one stricter applies at once. Making one looser, or moving the reset hour, " +
            "waits like any other loosening.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(12.dp))

    DialRow(Dial.PAUSE_COOLDOWN, shown = 0..120, steps = 11)
    DialRow(Dial.PAUSES_PER_DAY, shown = 0..10, steps = 9)
    DialRow(Dial.PAUSE_MINUTES_PER_DAY, shown = 0..240, steps = 15)
    DialRow(Dial.DAY_START_HOUR, shown = 0..12, steps = 11)

    Spacer(Modifier.height(12.dp))
    Text(
        "How long an edit waits before it takes effect, when that edit makes a rule weaker — " +
            "raising a limit, turning a block off, deleting it — or loosens a setting above. " +
            "Tightening is never delayed. Set it to 0 to turn the wait off entirely, once the " +
            "current wait has passed.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    DialRow(Dial.LOOSENING_DELAY, shown = 0..240, steps = 15)
}

/**
 * The countdown readout: a ring over the app, a notification, or neither.
 *
 * What earns it the space is the second thing it does: a failure here presents as "the app is open
 * and nothing happens", and a readout that is
 * *missing* while you sit in a quota'd app says the service is not counting, without opening
 * anything to find out. That is why the transparency slider stops at 10% rather than at nothing --
 * and why a drag-dismiss only lasts the one session rather than turning the ring off the way this
 * toggle does. This switch is the only way to make that permanent.
 */
@Composable
internal fun CountdownControls(settings: RotblockSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Asked for here because this is where the user expresses the intent; if they refuse, or
    // revoke it later, the requirement list above says so and offers the prompt again. This
    // screen does not need to track the answer.
    val requestNotifications = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    Text(
        "A countdown of what is left of an allowance, shown only while that allowance is actually " +
            "being spent — if it is not there, nothing is being counted. Drag the ring anywhere, " +
            "or flick it onto the X at the bottom to get it out from under whatever you are " +
            "reading; that only puts it away for now, and it comes back the next time something " +
            "is being counted. Turning it off below is the one way to make that stick.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))

    ToggleRow(
        label = "Countdown ring on screen",
        checked = settings.hudEnabled,
        onChange = { scope.launch { Rotblock.settings(context).setHudEnabled(it) } },
    )
    if (settings.hudEnabled) {
        SliderRow(
            label = "How solid it looks",
            value = settings.hudOpacityPercent.toFloat(),
            range = 10f..100f,
            steps = 8,
            format = { "${it.toInt()}%" },
            onChange = {
                scope.launch { Rotblock.settings(context).setHudOpacityPercent(it.toInt()) }
            },
        )
    }

    ToggleRow(
        label = "Countdown as a notification",
        checked = settings.hudNotification,
        onChange = { on ->
            if (on && !canPostNotifications(context)) {
                requestNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
            scope.launch { Rotblock.settings(context).setHudNotification(on) }
        },
    )
}

/**
 * Off by default, unlike everything else this app infers a page from. [LinkConsensus] and
 * [PageSignature] only ever read what a page already shows; this instead taps the browser's own
 * toolbar-reveal control to try to bring a scrolled-away address bar back -- a real, user-visible
 * action on a page that might carry no rule at all, so it is opted into rather than assumed.
 */
@Composable
internal fun RevealControls(settings: RotblockSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    Text(
        "Some browsers hide the address bar once you scroll, which can leave a site untracked " +
            "until you scroll back up. When this is on, rotblock will occasionally tap your " +
            "browser's toolbar to bring the bar back and check where you are.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))
    ToggleRow(
        label = "Tap to find the page",
        checked = settings.revealAddressBar,
        onChange = { scope.launch { Rotblock.settings(context).setRevealAddressBar(it) } },
    )
}
