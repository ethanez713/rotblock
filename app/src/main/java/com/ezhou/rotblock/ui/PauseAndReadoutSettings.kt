package com.ezhou.rotblock.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ezhou.rotblock.Rotblock
import com.ezhou.rotblock.data.RotblockSettings
import com.ezhou.rotblock.setup.blocking
import com.ezhou.rotblock.setup.hasNotificationPermission
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Every knob that decides how hard it is to let something through, in one place.
 *
 * The pause budget and the weakening delay used to be two sections, and they are the same
 * question asked twice: how much friction sits between wanting past a rule and being past it. A
 * pause buys minutes now, a weakening delay taxes the edit that would buy them permanently, and
 * neither can switch blocking off for good.
 */
@Composable
internal fun LettingThroughControls(settings: RotblockSettings) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    Text(
        "None of these can switch blocking off permanently — every pause still ends by itself.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(12.dp))

    SliderRow(
        label = "Cooldown before a pause starts",
        value = settings.cooldownSeconds.toFloat(),
        range = 0f..120f,
        steps = 11,
        format = { if (it.toInt() == 0) "off" else "${it.toInt()}s" },
        onChange = { scope.launch { Rotblock.settings(context).setCooldownSeconds(it.toInt()) } },
    )
    SliderRow(
        label = "Pauses allowed per day",
        value = settings.maxPausesPerDay.toFloat(),
        range = 0f..10f,
        steps = 9,
        format = { if (it.toInt() == 0) "unlimited" else "${it.toInt()}" },
        onChange = { scope.launch { Rotblock.settings(context).setMaxPausesPerDay(it.toInt()) } },
    )
    SliderRow(
        label = "Pause minutes per day",
        value = settings.maxPauseMinutesPerDay.toFloat(),
        range = 0f..240f,
        steps = 15,
        format = { if (it.toInt() == 0) "unlimited" else "${it.toInt()} min" },
        onChange = {
            scope.launch { Rotblock.settings(context).setMaxPauseMinutesPerDay(it.toInt()) }
        },
    )
    SliderRow(
        label = "Day resets at",
        value = settings.dayStartHour.toFloat(),
        range = 0f..12f,
        steps = 11,
        format = { "${it.toInt()}:00" },
        onChange = { scope.launch { Rotblock.settings(context).setDayStartHour(it.toInt()) } },
    )

    Spacer(Modifier.height(12.dp))
    Text(
        "How long an edit waits before it takes effect, when that edit makes a rule weaker — " +
            "raising a limit, turning a block off, deleting it. Tightening a rule is never " +
            "delayed. Set it to 0 to turn the wait off entirely.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    SliderRow(
        label = "Wait before a loosening applies",
        value = settings.weakeningDelayMinutes.toFloat(),
        range = 0f..240f,
        steps = 15,
        format = {
            when (val m = it.toInt()) {
                0 -> "off"
                in 1..59 -> "$m min"
                else -> "${m / 60}h ${m % 60}m".removeSuffix(" 0m")
            }
        },
        onChange = {
            scope.launch { Rotblock.settings(context).setWeakeningDelayMinutes(it.toInt()) }
        },
    )
}

/**
 * The countdown readout: a ring over the app, a notification, or neither.
 *
 * On by default now that the ring can be dragged out of the way instead of only ever accepted or
 * hidden for good. What earns it the space either way is the second thing it does: every failure
 * this app has had presents as "the app is open and nothing happens", and a readout that is
 * *missing* while you sit in a quota'd app says the service is not counting, without opening
 * anything to find out. That is why the transparency slider stops at 10% rather than at nothing --
 * and why a drag-dismiss only lasts the one session rather than turning the ring off the way this
 * toggle does. This switch is the only way to make that permanent.
 */
@Composable
internal fun CountdownControls(settings: RotblockSettings) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()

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
            if (on && !hasNotificationPermission(context)) {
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
    val scope = androidx.compose.runtime.rememberCoroutineScope()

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
