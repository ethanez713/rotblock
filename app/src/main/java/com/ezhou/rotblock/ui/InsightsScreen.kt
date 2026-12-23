package com.ezhou.rotblock.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.ezhou.rotblock.insights.splitPercents
import com.ezhou.rotblock.insights.splitScreenTime
import com.ezhou.rotblock.readout.formatDuration

/**
 * Whole-phone screen time, split by whether a current rule covers it, plus how often an escape
 * hatch was used.
 *
 * The two charts stay on separate axes: minutes and counts share no scale, and a dual-axis chart
 * would invite comparing two marks that mean nothing to each other.
 */
@Composable
fun InsightsScreen(viewModel: RotblockViewModel) {
    // On the way out rather than in: by the time an effect runs on entry, the first frame has
    // already painted the page left over from last time.
    DisposableEffect(viewModel) { onDispose { viewModel.showAuditPage(0) } }
    val state by viewModel.insights.collectAsStateWithLifecycle()
    val requestedPage by viewModel.auditPageIndex.collectAsStateWithLifecycle()
    val audit by viewModel.auditLog.collectAsStateWithLifecycle()
    val shownAudit = audit?.takeIf { it.page == requestedPage }

    var days by rememberSaveable { mutableIntStateOf(7) }
    var selected by remember(days) { mutableStateOf<Int?>(null) }
    var historyKey by remember(days) { mutableStateOf<String?>(null) }
    var unblockedExpanded by remember(days, selected) { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, days) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.loadInsights(days) }
    }

    val ready = state?.takeIf { it.days == days }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                "Insights",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }

        item {
            RangeChips(days = days, onDays = { days = it })
        }

        if (ready == null) {
            item { Text("Working it out…", style = MaterialTheme.typography.bodyMedium) }
        } else {
            item { Scorecard(ready) }
            item { WhereTheTimeWent(ready) }
            item {
                ScreenTimeCard(
                    state = ready,
                    selected = selected?.takeIf { it in ready.buckets.indices },
                    onSelect = { selected = it },
                    historyKey = historyKey,
                    onHistoryKey = { key -> historyKey = if (historyKey == key) null else key },
                    unblockedExpanded = unblockedExpanded,
                    onUnblockedExpanded = { unblockedExpanded = it },
                )
            }
            item { EscapeHatchCard(ready) }
        }

        item { AuditLogCard(shownAudit, onPage = viewModel::showAuditPage) }
    }
}

@Composable
private fun RangeChips(days: Int, onDays: (Int) -> Unit) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        listOf(7, 30, 90, 365).forEach { option ->
            FilterChip(
                selected = days == option,
                onClick = { onDays(option) },
                label = { Text("$option days") },
            )
        }
    }
}

/** Four numbers that do not need a chart to make their point. */
@Composable
private fun Scorecard(state: InsightsState) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        StatTile("Pauses", state.pauseCount.toString(), Modifier.weight(1f))
        StatTile(
            "Emergency",
            state.emergencyCount.toString(),
            Modifier.weight(1f),
            emphasis = state.emergencyCount > 0,
        )
        StatTile("Paused", "${state.totalPauseMinutes}m", Modifier.weight(1f))
        StatTile(
            "Loosened",
            state.weakeningCount.toString(),
            Modifier.weight(1f),
            emphasis = state.weakeningCount > 0,
        )
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier, emphasis: Boolean = false) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = modifier,
    ) {
        Column(Modifier.padding(vertical = 12.dp, horizontal = 10.dp)) {
            Text(
                value,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (emphasis) ChartPalette.critical else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Total screen time, and how it splits between rotblocked and everything else. */
@Composable
private fun WhereTheTimeWent(state: InsightsState) {
    val split = remember(state.buckets, state.rotblockedKeys) {
        splitScreenTime(state.buckets, state.rotblockedKeys)
    }
    val (rotPct, unPct) = splitPercents(split)
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                "Where the time went",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                formatDuration(split.totalMs),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            LegendRow(
                ChartPalette.warm(0),
                "Rotblocked",
                "${formatDuration(split.rotblockedMs)} · $rotPct%",
            )
            LegendRow(
                ChartPalette.cool(0),
                "Unblocked",
                "${formatDuration(split.unblockedMs)} · $unPct%",
            )
            if (split.totalMs > 0L) {
                Spacer(Modifier.height(8.dp))
                ProportionBar(split.rotblockedMs, split.unblockedMs)
            }
        }
    }
}

@Composable
private fun ProportionBar(rotblockedMs: Long, unblockedMs: Long) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(RoundedCornerShape(3.dp)),
    ) {
        if (rotblockedMs > 0L) {
            Box(
                Modifier
                    .weight(rotblockedMs.toFloat())
                    .fillMaxHeight()
                    .background(ChartPalette.warm(0)),
            )
        }
        if (rotblockedMs > 0L && unblockedMs > 0L) {
            Spacer(Modifier.width(2.dp).fillMaxHeight())
        }
        if (unblockedMs > 0L) {
            Box(
                Modifier
                    .weight(unblockedMs.toFloat())
                    .fillMaxHeight()
                    .background(ChartPalette.cool(0)),
            )
        }
    }
}
