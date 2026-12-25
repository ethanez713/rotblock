package com.ezhou.rotblock.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ezhou.rotblock.policy.Policy
import com.ezhou.rotblock.policy.Schedule
import com.ezhou.rotblock.policy.TargetKind

/**
 * Everything the rule editor decides about a target, as one value.
 *
 * A single object rather than a longer callback: five of these are ints and booleans, and a
 * positional list that long is one careless reorder away from swapping a quota for a countdown.
 */
data class RuleDraft(
    val quotaSeconds: Int?,
    val windowSeconds: Int,
    val frictionSeconds: Int,
    val grayscale: Boolean,
    val schedule: Schedule,
    /** Target ids a group rule covers; empty for every other kind. See [Policy.members]. */
    val members: List<String> = emptyList(),
    /** See [Policy.poolSeconds]; always 0 for a group. */
    val poolSeconds: Int = 0,
)

/** Preset quotas, in seconds, plus a hard block. The 3-min-an-hour case is the default. */
private val QUOTA_PRESETS = listOf<Pair<String, Int?>>(
    "Block completely" to null,
    "3 min" to 180,
    "5 min" to 300,
    "10 min" to 600,
    "20 min" to 1_200,
)

private val WINDOW_PRESETS = listOf<Pair<String, Int?>>(
    "per hour" to 3_600,
    "per 30 min" to 1_800,
    "per day" to 86_400,
)

private val POOL_PRESETS =
    listOf<Pair<String, Int?>>("None" to 0, "10 min" to 600, "20 min" to 1_200, "30 min" to 1_800)

private val FRICTION_PRESETS =
    listOf<Pair<String, Int?>>("None" to 0, "5s" to 5, "10s" to 10, "20s" to 20)

private const val SECONDS_PER_MINUTE = 60
private const val SECONDS_PER_DAY = 24 * 60 * 60

private const val MAX_QUOTA_MINUTES = 24 * 60

/**
 * A rolling window can only be as long as the usage still on disk. Past
 * [com.ezhou.rotblock.quota.USAGE_RETENTION_MS] the old sessions are pruned, so a window reaching
 * further back would find nothing there and hand the time back rather than count it — a quota that
 * quietly stops running out. A week is well inside it.
 */
private const val MAX_WINDOW_MINUTES = 7 * 24 * 60

private val ScheduleSaver = Saver<Schedule, String>(save = { it.encode() }, restore = { Schedule.decode(it) })

@Composable
internal fun RuleEditor(
    chosen: Chosen,
    existing: Policy?,
    grayscaleAvailable: Boolean,
    onBack: (() -> Unit)?,
    onConfirm: (RuleDraft) -> Unit,
) {
    // Not `existing?.quotaSeconds ?: 180`: a null quota means "block completely", so that elvis
    // would quietly turn an edited hard block into a 3-minute allowance.
    var quotaSeconds by rememberSaveable {
        mutableStateOf<Int?>(if (existing != null) existing.quotaSeconds else 180)
    }
    var windowSeconds by rememberSaveable { mutableStateOf(existing?.windowSeconds ?: 3_600) }
    var frictionSeconds by rememberSaveable { mutableStateOf(existing?.frictionSeconds ?: 0) }
    var grayscale by rememberSaveable { mutableStateOf(existing?.grayscale ?: false) }
    var schedule by rememberSaveable(stateSaver = ScheduleSaver) {
        mutableStateOf(existing?.schedule ?: Schedule.ALWAYS)
    }
    var poolSeconds by rememberSaveable { mutableStateOf(existing?.poolSeconds ?: 0) }
    // Seeded rather than started empty: a rule already carrying a typed value has to come back into
    // the field it was typed in, or the editor opens with no chip lit at all and reads as if the
    // value were unset while the rule still holds it.
    var quotaCustom by rememberSaveable {
        mutableStateOf(customTextFor(quotaSeconds, QUOTA_PRESETS, SECONDS_PER_MINUTE))
    }
    var windowCustom by rememberSaveable {
        mutableStateOf(customTextFor(windowSeconds, WINDOW_PRESETS, SECONDS_PER_MINUTE))
    }
    var frictionCustom by rememberSaveable {
        mutableStateOf(customTextFor(frictionSeconds, FRICTION_PRESETS, 1))
    }
    var poolCustom by rememberSaveable {
        mutableStateOf(customTextFor(poolSeconds, POOL_PRESETS, SECONDS_PER_MINUTE))
    }

    // Scrollable since the schedule rows landed: with two of them this is taller than a phone, and
    // the confirm button is the part that goes off the bottom.
    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TargetAvatar(chosen.kind, chosen.matcher, chosen.label, size = 44.dp)
            Spacer(Modifier.width(12.dp))
            Text(
                chosen.label,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(20.dp))

        Text("How much?", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        DurationChoices(
            presets = QUOTA_PRESETS,
            value = quotaSeconds,
            custom = quotaCustom,
            unit = "min",
            unitSeconds = SECONDS_PER_MINUTE,
            maxUnits = MAX_QUOTA_MINUTES,
            onChange = { seconds, text -> quotaSeconds = seconds; quotaCustom = text },
        )

        if (quotaSeconds != null) {
            Spacer(Modifier.height(20.dp))
            Text("Out of every", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            DurationChoices(
                presets = WINDOW_PRESETS,
                value = windowSeconds,
                custom = windowCustom,
                unit = "min",
                unitSeconds = SECONDS_PER_MINUTE,
                maxUnits = MAX_WINDOW_MINUTES,
                onChange = { seconds, text -> windowSeconds = seconds ?: 0; windowCustom = text },
            )
            Spacer(Modifier.height(8.dp))
            Hint("Rolling window — time comes back gradually, with no top-of-the-hour refill.")
        }

        if (chosen.kind != TargetKind.GROUP) {
            Spacer(Modifier.height(20.dp))
            Text("Free each day", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            DurationChoices(
                presets = POOL_PRESETS,
                value = poolSeconds,
                custom = poolCustom,
                unit = "min",
                unitSeconds = SECONDS_PER_MINUTE,
                maxUnits = MAX_QUOTA_MINUTES,
                onChange = { seconds, text -> poolSeconds = seconds ?: 0; poolCustom = text },
            )
            Spacer(Modifier.height(8.dp))
            Hint("Nothing blocks the first this-many minutes of the day. They still count toward the limit.")
        }

        Spacer(Modifier.height(20.dp))
        ScheduleSection(schedule = schedule, onChange = { schedule = it })

        Spacer(Modifier.height(20.dp))
        Text("Before it opens", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        DurationChoices(
            presets = FRICTION_PRESETS,
            value = frictionSeconds,
            custom = frictionCustom,
            unit = "s",
            unitSeconds = 1,
            maxUnits = FrictionActivity.MAX_SECONDS,
            onChange = { seconds, text -> frictionSeconds = seconds ?: 0; frictionCustom = text },
        )
        Spacer(Modifier.height(6.dp))
        Hint("A blank countdown first. Always lets you through.")

        Spacer(Modifier.height(20.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("Drain the colour", style = MaterialTheme.typography.titleSmall)
                Hint(
                    if (grayscaleAvailable) {
                        "Greyscale while this is open."
                    } else {
                        "Needs a one-time ADB grant — see Setup."
                    },
                )
            }
            Switch(
                checked = grayscale && grayscaleAvailable,
                onCheckedChange = { grayscale = it },
                enabled = grayscaleAvailable,
            )
        }

        if (chosen.kind != TargetKind.GROUP || existing != null) {
            Spacer(Modifier.height(20.dp))
            Hint(
                if (existing != null) {
                    "Loosening waits out the delay. Tightening applies now."
                } else {
                    "If a group already covers this, free time, a shorter wait or keeping the colour " +
                        "waits out the delay. The rest applies now."
                },
            )
        }

        // Said out loud rather than left to a greyed-out button, because the ways to reach it look
        // like perfectly ordinary numbers.
        val refusal = refuseToSave(quotaSeconds, windowSeconds, poolSeconds)
        refusal?.let {
            Spacer(Modifier.height(16.dp))
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        Spacer(Modifier.height(24.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            onBack?.let {
                TextButton(onClick = it) { Text("Back") }
                Spacer(Modifier.width(12.dp))
            }
            Button(
                onClick = {
                    onConfirm(
                        RuleDraft(
                            quotaSeconds, windowSeconds, frictionSeconds, grayscale, schedule,
                            poolSeconds = if (chosen.kind == TargetKind.GROUP) 0 else poolSeconds,
                        ),
                    )
                },
                enabled = refusal == null,
            ) { Text(if (existing != null) "Save changes" else "Add block") }
        }
    }
}

/**
 * Why this draft cannot be saved, or null.
 *
 * The cases that never block are the ones worth refusing rather than warning about: an allowance at least as long
 * as the window it is measured over can never run out, so the rule would sit in the list looking
 * like protection while blocking nothing. Typed numbers make it reachable in a way three chips
 * never did.
 */
private fun refuseToSave(quotaSeconds: Int?, windowSeconds: Int, poolSeconds: Int): String? = when {
    poolSeconds >= SECONDS_PER_DAY -> "Free all day, so this would never block."
    quotaSeconds == null -> null
    quotaSeconds <= 0 -> "Choose how long, or block completely."
    windowSeconds <= 0 -> "Give the window a length."
    quotaSeconds >= windowSeconds -> "That is the whole window, so this would never block."
    else -> null
}
