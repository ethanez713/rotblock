package com.ezhou.rotblock.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.ezhou.rotblock.insights.DiscouragingStatsResult
import com.ezhou.rotblock.insights.STATS_DAYS
import com.ezhou.rotblock.insights.deltaMinutes
import com.ezhou.rotblock.insights.formatHoursMinutes
import com.ezhou.rotblock.readout.DayBarsView
import com.ezhou.rotblock.readout.HourClocksView
import com.ezhou.rotblock.readout.barColor
import com.ezhou.rotblock.readout.stackColor

val MoreRedLight = Color(0xFFE80808)
val MoreRedDark = Color(0xFFFF4A4A)
val LessGreenLight = Color(0xFF1B8A32)
val LessGreenDark = Color(0xFF4DDB6F)

@Composable
fun moreColor(): Color = if (isSystemInDarkTheme()) Ds.Night.more else Ds.more

@Composable
fun lessColor(): Color = if (isSystemInDarkTheme()) Ds.Night.less else Ds.less

@Composable
fun HourClocks(minutesMs: Long, onDark: Boolean, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { HourClocksView(it).also { v -> v.onDarkSurface = onDark } },
        update = {
            it.onDarkSurface = onDark
            it.minutesMs = minutesMs
        },
        modifier = modifier.fillMaxWidth().wrapContentHeight(),
    )
}

@Composable
fun DayBars(
    appMs: List<Long>,
    overlayMs: List<Long> = emptyList(),
    stackMs: List<Long> = emptyList(),
    onDark: Boolean,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        factory = { DayBarsView(it).also { v -> v.onDarkSurface = onDark } },
        update = {
            it.onDarkSurface = onDark
            it.overlayMs = overlayMs
            it.stackMs = stackMs
            it.appMs = appMs
        },
        modifier = modifier.fillMaxWidth().height(108.dp),
    )
}

@Composable
fun CompareDelta(
    todayMs: Long,
    avgMs: Long,
    headSize: TextUnit = 18.sp,
    subSize: TextUnit = 12.sp,
    modifier: Modifier = Modifier,
) {
    val d = deltaMinutes(todayMs, avgMs)
    val color = when {
        d > 0 -> moreColor()
        d < 0 -> lessColor()
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val head = when {
        d > 0 -> "${formatHoursMinutes(d * 60_000L)} more"
        d < 0 -> "${formatHoursMinutes(-d * 60_000L)} less"
        else -> "same"
    }
    Column(modifier = modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            head,
            color = color,
            fontFamily = InterstitialMono,
            fontSize = headSize,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Text(
            "than your 30-day average",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontFamily = InterstitialMono,
            fontSize = subSize,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

/** Ordinary and emergency pause time over 30 days. Shown wherever a pause is being decided. */
@Composable
fun PausesGlance(stats: DiscouragingStatsResult, onDark: Boolean, modifier: Modifier = Modifier) {
    val today = stats.pauseTotalDailyMs.last()
    val emergencyToday = stats.emergencyDailyMs.last()
    val emergencyNote =
        if (emergencyToday > 0L) " · ${formatHoursMinutes(emergencyToday)} emergency" else ""
    Column(modifier = modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            "pauses · ${formatHoursMinutes(today)} today$emergencyNote",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontFamily = InterstitialMono,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        DayBars(appMs = stats.pauseDailyMs, stackMs = stats.emergencyDailyMs, onDark = onDark)
        PauseLegend(onDark)
        Spacer(Modifier.height(10.dp))
        CompareDelta(today, stats.pauseAvg30Ms)
    }
}

@Composable
private fun PauseLegend(onDark: Boolean) {
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = Color(barColor(onDark)))) { append("■ ") }
            append("ordinary   ")
            withStyle(SpanStyle(color = Color(stackColor(onDark)))) { append("■ ") }
            append("emergency")
        },
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontFamily = InterstitialMono,
    )
}

@Composable
private fun SerifHeader(text: String, fontSize: TextUnit) {
    Text(
        text,
        color = MaterialTheme.colorScheme.onSurface,
        fontFamily = InterstitialSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = fontSize,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun TodayLine(text: String, fontSize: TextUnit) {
    Text(
        text,
        color = MaterialTheme.colorScheme.onSurface,
        fontFamily = InterstitialMono,
        fontWeight = FontWeight.Medium,
        fontSize = fontSize,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun GlanceHairline() {
    HorizontalDivider(
        modifier = Modifier.padding(vertical = 12.dp),
        thickness = 1.5.dp,
        color = if (isSystemInDarkTheme()) Ds.Night.divider else Ds.divider,
    )
}

@Composable
fun UsageGlance(
    stats: DiscouragingStatsResult,
    targetLabel: String?,
    dense: Boolean,
    onDark: Boolean,
    modifier: Modifier = Modifier,
) {
    val appDays = stats.thisTargetDailyMs.ifEmpty { List(STATS_DAYS) { 0L } }
    val allDays = stats.allBlockedDailyMs.ifEmpty { List(STATS_DAYS) { 0L } }
    Column(modifier = modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (dense && targetLabel != null) {
            TodayLine("$targetLabel · ${formatHoursMinutes(stats.thisTargetToday)} today", 18.sp)
            Spacer(Modifier.height(6.dp))
        } else if (!dense) {
            TodayLine("${formatHoursMinutes(stats.thisTargetToday)} today", 19.sp)
            Spacer(Modifier.height(6.dp))
        }
        HourClocks(stats.thisTargetToday, onDark)
        Spacer(Modifier.height(6.dp))
        CompareDelta(stats.thisTargetToday, stats.thisTargetAvg30Ms, headSize = 17.sp)
        if (!dense) {
            GlanceHairline()
            SerifHeader("Total blocked", 15.sp)
            Spacer(Modifier.height(2.dp))
            TodayLine("${formatHoursMinutes(stats.allBlockedToday)} today", 14.sp)
            Spacer(Modifier.height(6.dp))
            HourClocks(stats.allBlockedToday, onDark)
            Spacer(Modifier.height(6.dp))
            CompareDelta(stats.allBlockedToday, stats.allBlockedAvg30Ms, headSize = 13.sp, subSize = 11.sp)
            GlanceHairline()
            DayBars(
                appMs = appDays,
                overlayMs = allDays,
                onDark = onDark,
            )
        }
    }
}
