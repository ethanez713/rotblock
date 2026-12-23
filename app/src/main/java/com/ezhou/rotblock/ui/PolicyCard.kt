package com.ezhou.rotblock.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ezhou.rotblock.insights.RuleEffect
import com.ezhou.rotblock.policy.Policy
import com.ezhou.rotblock.policy.TargetKind
import com.ezhou.rotblock.policy.formatWindowSeconds
import com.ezhou.rotblock.readout.formatDuration

@Composable
internal fun PolicyCard(
    policy: Policy,
    usage: PolicyUsage?,
    effect: RuleEffect?,
    nowMs: Long,
    paused: Boolean,
    scopedUntilMs: Long?,
    onResume: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onEdit: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    // Recomputed against the screen's own one-second clock, so a card watched across a window
    // opening changes over rather than sitting on a stale answer.
    val offHours = policy.enabled && !policy.schedule.isActiveAt(nowMs)
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TargetAvatar(policy)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        policy.label,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (policy.enabled) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        policy.describeRule(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Options")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Edit") },
                            onClick = { menuOpen = false; onEdit() },
                        )
                        DropdownMenuItem(
                            text = { Text(if (policy.enabled) "Disable" else "Enable") },
                            onClick = { menuOpen = false; onToggle(!policy.enabled) },
                        )
                        DropdownMenuItem(
                            text = { Text("Remove") },
                            onClick = { menuOpen = false; onDelete() },
                        )
                    }
                }
            }

            if (policy.kind == TargetKind.GROUP) {
                Spacer(Modifier.height(10.dp))
                GroupMembers(policy)
            }

            if (usage?.quotaMs != null) {
                Spacer(Modifier.height(12.dp))
                QuotaBar(usage = usage, enabled = policy.enabled && !paused && !offHours)
                Spacer(Modifier.height(6.dp))
                Text(
                    usage.statusLine(nowMs, paused || !policy.enabled || offHours),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (offHours && !paused) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Outside its hours — not in force right now.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (scopedUntilMs != null) {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        (if (paused) "Paused" else "Partly paused") + " — ${formatDuration(scopedUntilMs - nowMs)} left",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onResume) { Text("Resume") }
                }
            }

            // A rule written this morning has nothing to report, and "Blocked 0 times · paused
            // past 0 times / Not enough history yet" is two lines of nothing on every new card.
            if (effect != null && effect.hasAnythingToSay) {
                Spacer(Modifier.height(6.dp))
                Text(
                    effect.describeCounts(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    effect.describeTrend(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** "Blocked 34 times · paused past 6 times" -- what actually happened, no interpretation. */
private fun RuleEffect.describeCounts(): String =
    "Blocked $blocksShown ${if (blocksShown == 1) "time" else "times"} · " +
        "paused past $pausesPastIt ${if (pausesPastIt == 1) "time" else "times"}"

/**
 * A trend within the retention window, never a claim about the rule causing it -- see
 * insights/RuleEffect.kt. "Not enough history" is the common case (a fresh rule, or one that
 * hasn't seen 28 days of regular use) and is written to read as expected, not as broken.
 */
private fun RuleEffect.describeTrend(): String {
    if (!hasEnoughHistory) return "Not enough history yet"
    val first = firstHalfDailyMeanMs ?: return "Not enough history yet"
    val second = secondHalfDailyMeanMs ?: return "Not enough history yet"
    val secondStr = formatDailyMean(second)
    return when {
        second < first -> "$secondStr/day, down from ${formatDailyMean(first)}/day"
        second > first -> "$secondStr/day, up from ${formatDailyMean(first)}/day"
        else -> "$secondStr/day, steady"
    }
}

private fun formatDailyMean(ms: Long): String {
    val minutes = ms / 60_000
    return if (minutes > 0) "${minutes}m" else "<1m"
}

@Composable
private fun QuotaBar(usage: PolicyUsage, enabled: Boolean) {
    val quota = usage.quotaMs ?: return
    val fraction = (usage.usedMs.toFloat() / quota.toFloat()).coerceIn(0f, 1f)
    val fill = when {
        !enabled -> MaterialTheme.colorScheme.outline
        usage.isExhausted -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(MaterialTheme.colorScheme.outlineVariant),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction)
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(fill),
        )
    }
}

private fun PolicyUsage.statusLine(nowMs: Long, inactive: Boolean): String {
    val quota = quotaMs ?: return ""
    if (inactive) return "${formatDuration(usedMs)} used of ${formatDuration(quota)}"
    val remaining = remainingMs ?: 0L
    return if (remaining > 0) {
        "${formatDuration(remaining)} left"
    } else if (poolLeftMs > 0) {
        "On today's free time — ${formatDuration(poolLeftMs)} left"
    } else {
        val release = nextReleaseMs
        if (release != null && release > nowMs) {
            "Out of time — more in ${formatDuration(release - nowMs)}"
        } else {
            "Out of time"
        }
    }
}

/**
 * What is inside a group, as the members' own icons.
 *
 * A group's card is otherwise the only one that cannot say what it is about: every other rule has
 * a target with a name and a logo, and a group has a name someone typed. The icons are the answer
 * to "shared between what", which is the only question this card raises and none of the others do.
 */
@Composable
private fun GroupMembers(policy: Policy) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        policy.members.take(MAX_MEMBER_AVATARS).forEach { member ->
            val kind = Policy.kindOf(member) ?: TargetKind.WEBSITE
            val matcher = member.substringAfter(':')
            TargetAvatar(kind, matcher, matcher, size = 24.dp)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            memberSummary(policy.members),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Room for a handful of icons on a phone-width card; the rest are counted instead. */
private const val MAX_MEMBER_AVATARS = 5

private fun memberSummary(members: List<String>): String {
    val names = members.map { it.substringAfter(':') }
    val overflow = names.size - MAX_MEMBER_AVATARS
    return when {
        names.isEmpty() -> "Nothing in it yet"
        overflow > 0 -> "${names.take(MAX_MEMBER_AVATARS).joinToString(", ")} +$overflow more"
        else -> names.joinToString(", ")
    }
}

private fun Policy.describeRule(): String {
    val allowance = quotaSeconds?.let { quota ->
        val minutes = quota / 60
        val seconds = quota % 60
        val amount = if (seconds == 0) "$minutes min" else "$minutes min ${seconds}s"
        "$amount in any ${formatWindowSeconds(windowSeconds)}"
    } ?: "Blocked completely"
    val pooled = if (poolSeconds > 0) "$allowance · first ${poolSeconds / 60} min free daily" else allowance
    val base = schedule.describe()?.let { "$pooled · $it" } ?: pooled
    return if (enabled) base else "$base (off)"
}
