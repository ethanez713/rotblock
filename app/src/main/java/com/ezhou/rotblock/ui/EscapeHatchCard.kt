package com.ezhou.rotblock.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.Date

@Composable
internal fun EscapeHatchCard(state: InsightsState) {
    val pauseColor = ChartPalette.series(0)
    val bars = state.dayStarts.mapIndexed { index, day ->
        val normal = (state.pauseCounts.getOrElse(index) { 0 } -
            state.emergencyCounts.getOrElse(index) { 0 }).coerceAtLeast(0)
        Bar(
            label = DAY_LABEL.format(Date(day)),
            segments = listOfNotNull(
                Segment(normal.toFloat(), pauseColor).takeIf { normal > 0 },
                Segment(state.emergencyCounts.getOrElse(index) { 0 }.toFloat(), ChartPalette.critical)
                    .takeIf { state.emergencyCounts.getOrElse(index) { 0 } > 0 },
            ),
        )
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                "How often you let something through",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                buildString {
                    append(state.pauseCount)
                    append(if (state.pauseCount == 1) " pause" else " pauses")
                    if (state.emergencyCount > 0) {
                        append(", ${state.emergencyCount} of them skipping the cooldown")
                    }
                    append('.')
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))

            StackedBarChart(
                bars = bars,
                height = 120.dp,
                labelEvery = axisLabelEvery(bars.size),
                gridLines = 2,
                formatGridValue = { it.toInt().toString() },
            )

            Spacer(Modifier.height(12.dp))
            LegendRow(pauseColor, "Pause after the cooldown", state.pauseCount.minus(state.emergencyCount).coerceAtLeast(0).toString())
            LegendRow(ChartPalette.critical, "Emergency skip", state.emergencyCount.toString())
        }
    }
}
