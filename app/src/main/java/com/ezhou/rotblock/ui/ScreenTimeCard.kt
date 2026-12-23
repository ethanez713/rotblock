package com.ezhou.rotblock.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ezhou.rotblock.insights.SegmentSlot
import com.ezhou.rotblock.insights.screenTimeSegments
import com.ezhou.rotblock.insights.seriesSlot
import com.ezhou.rotblock.insights.splitPercents
import com.ezhou.rotblock.insights.splitScreenTime
import com.ezhou.rotblock.policy.Policy
import com.ezhou.rotblock.readout.formatDuration
import com.ezhou.rotblock.setup.SettingsScreen
import java.util.Date

private const val UNBLOCKED_PREVIEW = 10

@Composable
internal fun ScreenTimeCard(
    state: InsightsState,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    historyKey: String?,
    onHistoryKey: (String?) -> Unit,
    unblockedExpanded: Boolean,
    onUnblockedExpanded: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val colors = segmentColors()
    val colorFor: (String) -> Color = { key ->
        colors.getValue(seriesSlot(key, state.slots, state.rotblockedKeys))
    }
    val bars = remember(state.buckets, state.slots, state.rotblockedKeys, colors) {
        state.buckets.map { bucket ->
            val (rotblocked, unblocked) =
                screenTimeSegments(bucket.perTarget, state.slots, state.rotblockedKeys)
                    .map { part -> part.slot to Segment(part.ms / 60_000f, colors.getValue(part.slot)) }
                    .partition { (slot, _) -> slot.rotblocked }
            Bar(
                label = DAY_LABEL.format(Date(bucket.dayStartMs)),
                segments = unblocked.map { it.second },
                below = rotblocked.map { it.second },
            )
        }
    }
    val rows = remember(state.buckets, state.rotblockedKeys, selected) {
        val source = if (selected != null) {
            state.buckets[selected].perTarget.map { it.key to it.value }
        } else {
            state.totalsByTarget
        }
        source.filter { it.second > 0L }.sortedWith(
            compareByDescending<Pair<String, Long>> { it.second }.thenBy { it.first },
        )
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                "Screen time",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                screenTimeHeader(state, selected),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!state.usageAccessGranted) {
                Text(
                    "Insights can only show rotblocked time. Open usage access settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .clickable { openSettings(context, SettingsScreen.USAGE_ACCESS) },
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "Unblocked above the line · rotblocked below",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))

            StackedBarChart(
                bars = bars,
                height = 220.dp,
                selectedIndex = selected,
                onSelect = onSelect,
                labelEvery = axisLabelEvery(bars.size),
                formatGridValue = ::formatAxisMinutes,
            )

            if (historyKey != null) {
                Spacer(Modifier.height(12.dp))
                HistoryCard(
                    state = state,
                    targetKey = historyKey,
                    color = colorFor(historyKey),
                    onClose = { onHistoryKey(null) },
                )
            }

            Spacer(Modifier.height(12.dp))
            // The breakdown is the light-mode relief for the sub-3:1 series colours: every value
            // is readable as text, not only as a coloured block.
            if (rows.isEmpty()) {
                Text(
                    "Nothing recorded in this range.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                TimeSection(
                    title = "Rotblocked",
                    rows = rows.filter { it.first in state.rotblockedKeys },
                    state = state,
                    colorFor = colorFor,
                    historyKey = historyKey,
                    onRow = onHistoryKey,
                )
                Spacer(Modifier.height(8.dp))
                TimeSection(
                    title = "Unblocked",
                    rows = rows.filter { it.first !in state.rotblockedKeys },
                    state = state,
                    colorFor = colorFor,
                    historyKey = historyKey,
                    onRow = onHistoryKey,
                    collapsible = true,
                    expanded = unblockedExpanded,
                    onToggleExpanded = { onUnblockedExpanded(!unblockedExpanded) },
                )
            }
        }
    }
}

@Composable
private fun segmentColors(): Map<SegmentSlot, Color> = mapOf(
    SegmentSlot.WARM_0 to ChartPalette.warm(0),
    SegmentSlot.WARM_1 to ChartPalette.warm(1),
    SegmentSlot.WARM_2 to ChartPalette.warm(2),
    SegmentSlot.OTHER_WARM to ChartPalette.otherWarm(),
    SegmentSlot.COOL_0 to ChartPalette.cool(0),
    SegmentSlot.COOL_1 to ChartPalette.cool(1),
    SegmentSlot.COOL_2 to ChartPalette.cool(2),
    SegmentSlot.OTHER_COOL to ChartPalette.otherCool(),
)

private fun screenTimeHeader(state: InsightsState, selected: Int?): String {
    if (selected == null) {
        return "${formatDuration(state.totalUsageMs)} over ${state.days} days · tap a bar"
    }
    val bucket = state.buckets[selected]
    val split = splitScreenTime(bucket.perTarget, state.rotblockedKeys)
    val (rotPct, unPct) = splitPercents(split)
    val whenLabel = bucketLabel(state.weekly, bucket.dayStartMs)
    return "$whenLabel: ${formatDuration(split.totalMs)} · " +
        "${formatDuration(split.rotblockedMs)} rotblocked ($rotPct%), " +
        "${formatDuration(split.unblockedMs)} unblocked ($unPct%)"
}

private fun bucketLabel(weekly: Boolean, dayStartMs: Long): String {
    val day = DAY_LABEL.format(Date(dayStartMs))
    return if (weekly) "Week of $day" else day
}

@Composable
private fun HistoryCard(
    state: InsightsState,
    targetKey: String,
    color: Color,
    onClose: () -> Unit,
) {
    val total = remember(state.buckets, targetKey) {
        state.buckets.sumOf { it.perTarget[targetKey] ?: 0L }
    }
    val average = if (state.days <= 0) 0L else total / state.days
    val bars = remember(state.buckets, targetKey, color) {
        state.buckets.map { bucket ->
            val ms = bucket.perTarget[targetKey] ?: 0L
            Bar(
                label = DAY_LABEL.format(Date(bucket.dayStartMs)),
                segments = if (ms > 0L) listOf(Segment(ms / 60_000f, color)) else emptyList(),
            )
        }
    }
    val label = state.targetLabels[targetKey] ?: targetKey.substringAfter(':', targetKey)

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "${formatDuration(total)} · ${formatDuration(average)} a day",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onClose) { Text("Close") }
            }
            Spacer(Modifier.height(8.dp))
            StackedBarChart(
                bars = bars,
                height = 120.dp,
                labelEvery = axisLabelEvery(bars.size),
                gridLines = 2,
                formatGridValue = ::formatAxisMinutes,
            )
        }
    }
}

@Composable
private fun TimeSection(
    title: String,
    rows: List<Pair<String, Long>>,
    state: InsightsState,
    colorFor: (String) -> Color,
    historyKey: String?,
    onRow: (String) -> Unit,
    collapsible: Boolean = false,
    expanded: Boolean = false,
    onToggleExpanded: () -> Unit = {},
) {
    val subtotal = rows.sumOf { it.second }
    val visible = if (collapsible && !expanded) rows.take(UNBLOCKED_PREVIEW) else rows
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                formatDuration(subtotal),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        visible.forEach { (key, ms) ->
            BreakdownRow(
                label = state.targetLabels[key] ?: key.substringAfter(':', key),
                value = formatDuration(ms),
                color = colorFor(key),
                targetKey = key,
                selected = key == historyKey,
                onClick = { onRow(key) },
            )
        }
        if (collapsible && rows.size > UNBLOCKED_PREVIEW) {
            TextButton(onClick = onToggleExpanded, contentPadding = PaddingValues(0.dp)) {
                Text(
                    if (expanded) "Show fewer" else moreAppsLabel(rows.size - UNBLOCKED_PREVIEW),
                )
            }
        }
    }
}

private fun moreAppsLabel(count: Int): String =
    if (count == 1) "1 more app" else "$count more apps"

@Composable
private fun BreakdownRow(
    label: String,
    value: String,
    color: Color,
    targetKey: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) MaterialTheme.colorScheme.surface else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 4.dp),
    ) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Spacer(Modifier.width(8.dp))
        val kind = Policy.kindOf(targetKey)
        if (kind != null) {
            TargetAvatar(
                kind = kind,
                matcher = targetKey.substringAfter(':'),
                label = label,
                size = 28.dp,
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Ticks are whole minutes. Past an hour they read as hours so a week-scale axis still fits. */
private fun formatAxisMinutes(minutes: Float): String {
    val whole = minutes.toInt()
    if (whole < 60) return "${whole}m"
    val hours = whole / 60
    val rest = whole % 60
    if (rest == 0) return "${hours}h"
    val tenths = (rest * 10) / 60
    return if (tenths == 0) "${hours}h" else "$hours.${tenths}h"
}
