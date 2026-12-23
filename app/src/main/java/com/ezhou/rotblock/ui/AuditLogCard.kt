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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ezhou.rotblock.audit.AuditEvent
import com.ezhou.rotblock.audit.AuditType
import java.util.Date

@Composable
internal fun AuditLogCard(page: AuditPage?, onPage: (Int) -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                "Everything that changed the rules",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "Append-only. There is no way to edit or delete an entry, including from here.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LaunchedEffect(page?.page, page?.count, page?.events?.size) {
                val shown = page ?: return@LaunchedEffect
                if (shown.page > 0 && shown.events.isEmpty() && shown.count > 0) {
                    onPage(((shown.count - 1) / AUDIT_PAGE_SIZE).coerceAtLeast(0))
                }
            }
            if (page == null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Working it out…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (page.count == 0) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Nothing yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Spacer(Modifier.height(8.dp))
                page.events.forEachIndexed { index, event ->
                    if (index > 0) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                    }
                    EventEntry(event)
                }
                Box(Modifier.fillMaxWidth()) {
                    TextButton(
                        onClick = { onPage(page.page - 1) },
                        enabled = page.hasNewer,
                        modifier = Modifier.align(Alignment.CenterStart),
                    ) { Text("Newer") }
                    Text(
                        page.position,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center),
                    )
                    TextButton(
                        onClick = { onPage(page.page + 1) },
                        enabled = page.hasOlder,
                        modifier = Modifier.align(Alignment.CenterEnd),
                    ) { Text("Older") }
                }
            }
        }
    }
}

@Composable
private fun EventEntry(event: AuditEvent) {
    Row(Modifier.padding(vertical = 10.dp)) {
        Box(
            Modifier
                .padding(top = 5.dp)
                .size(8.dp)
                .clip(CircleShape)
                .background(event.type.tint()),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                event.detail.ifBlank { event.type.readable() },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (event.type.isRelaxation()) FontWeight.SemiBold else FontWeight.Normal,
            )
            event.userReason?.takeIf { it.isNotBlank() }?.let { reason ->
                Spacer(Modifier.height(2.dp))
                Text(
                    "“$reason”",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(4.dp))
            Row {
                Text(
                    TIME_FORMAT.format(Date(event.tsMs)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (event.overBudget) {
                    Text(
                        "  ·  over budget",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

/** Red for the escape hatches, green for anything that tightens the rules, grey for context. */
@Composable
private fun AuditType.tint(): Color = when (this) {
    AuditType.EMERGENCY_SKIP,
    AuditType.PAUSE_STARTED,
    AuditType.WEAKENING_QUEUED,
    AuditType.WEAKENING_APPLIED,
    AuditType.SERVICE_DISABLED,
    -> MaterialTheme.colorScheme.error

    AuditType.POLICY_CREATED,
    AuditType.POLICY_STRENGTHENED,
    AuditType.WEAKENING_CANCELLED,
    AuditType.PAUSE_ENDED_EARLY,
    AuditType.PAUSE_EXPIRED,
    AuditType.COOLDOWN_ABANDONED,
    AuditType.SERVICE_ENABLED,
    -> MaterialTheme.colorScheme.primary

    else -> MaterialTheme.colorScheme.outline
}

private fun AuditType.isRelaxation(): Boolean = when (this) {
    AuditType.EMERGENCY_SKIP,
    AuditType.PAUSE_STARTED,
    AuditType.WEAKENING_APPLIED,
    AuditType.SERVICE_DISABLED,
    -> true

    else -> false
}

private fun AuditType.readable(): String =
    name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
