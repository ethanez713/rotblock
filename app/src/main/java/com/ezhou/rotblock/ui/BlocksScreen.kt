package com.ezhou.rotblock.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ezhou.rotblock.block.Grayscale
import com.ezhou.rotblock.data.RotblockSettings
import com.ezhou.rotblock.policy.PolicySort
import com.ezhou.rotblock.policy.sortedFor
import com.ezhou.rotblock.setup.blocking

@Composable
fun BlocksScreen(
    viewModel: RotblockViewModel,
    settings: RotblockSettings,
    onOpenSetup: () -> Unit,
) {
    val policies by viewModel.policies.collectAsStateWithLifecycle()
    val usage by viewModel.usage.collectAsStateWithLifecycle()
    val budget by viewModel.budget.collectAsStateWithLifecycle()
    val pending by viewModel.pendingChanges.collectAsStateWithLifecycle()
    val ruleEffects by viewModel.ruleEffects.collectAsStateWithLifecycle()
    var showAdd by rememberSaveable { mutableStateOf(false) }
    var showWorkoutAllowlist by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val editing = policies.firstOrNull { it.id == editingId }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    val context = LocalContext.current
    val grayscaleAvailable = remember { Grayscale(context).isAvailable }

    // Re-sorted on the rules, the choice, and the counts — never on the heartbeat. Strictness is a
    // property of the rules, and a block count only moves when loadRuleEffects re-reads the audit
    // log, so nothing here reshuffles just because a second passed.
    val blockCounts = remember(ruleEffects) { ruleEffects.mapValues { it.value.blocksShown } }
    val sorted = remember(policies, settings.blocksSort, blockCounts) {
        policies.sortedFor(settings.blocksSort, blockCounts)
    }

    // A list of rules that is quietly enforcing none of them is the worst screen in this app, and
    // it is indistinguishable from a working one. This is the difference.
    val broken = rememberRequirements(settings, policies).blocking

    // A one-second heartbeat so countdowns and remaining-time bars stay live while you look at them.
    RepeatWhileVisible(1_000) {
        now = System.currentTimeMillis()
        viewModel.refresh()
    }

    // Reloaded on the rule list, not the heartbeat: it scans a month of audit and usage history,
    // which nothing about a passing second changes.
    LaunchedEffect(policies) { viewModel.loadRuleEffects() }

    Scaffold(
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showAdd = true },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("Add block") },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Above the pause banner, because it outranks it: a pause is you deciding nothing is
            // blocked, this is nothing being blocked without anyone deciding it.
            if (broken.isNotEmpty()) {
                item(key = "setup-banner") {
                    NotEnforcingBanner(broken = broken, onOpenSetup = onOpenSetup)
                }
            }

            item {
                PauseBanner(
                    settings = settings,
                    nowMs = now,
                    budget = budget,
                    onEndPause = viewModel::endPause,
                    onEndAllScoped = { viewModel.endTargetPause(settings.pausedTargets.keys) },
                    onPause = {
                        context.startActivity(
                            Intent(context, PauseRequestActivity::class.java),
                        )
                    },
                )
            }

            // Directly under the pause banner, because it is the same question answered the other
            // way round: a pause is you deciding nothing is blocked, this is you handing over the
            // decision entirely for as long as a workout runs. Both belong above the rules, since
            // both override what every card below them says.
            item(key = "workout") {
                WorkoutBanner(
                    enabled = settings.workoutModeEnabled,
                    allowedCount = settings.workoutAllowedPackages.size,
                    nowMs = now,
                    onChange = viewModel::setWorkoutModeEnabled,
                    onOpenAllowlist = { showWorkoutAllowlist = true },
                )
            }

            items(pending, key = { "pending-${it.id}" }) { change ->
                PendingChangeCard(
                    change = change,
                    nowMs = now,
                    onCancel = { viewModel.cancelPending(change) },
                )
            }

            if (policies.isEmpty()) {
                item { EmptyState() }
            }

            // Only worth the row once there is an order to argue about.
            if (policies.size > 1) {
                item(key = "sort") {
                    SortRow(
                        selected = settings.blocksSort,
                        onSelect = viewModel::setBlocksSort,
                    )
                }
            }

            items(sorted, key = { it.id }) { policy ->
                val globalPaused = settings.isPaused(now)
                // The card's own scoped deadline, global excluded: the latest scoped pause across
                // its charged targets (a group's members, or just its own id). Shown as a per-card
                // "Resume" only when there is no global pause -- you cannot un-pause one app while
                // everything is paused, and the banner owns that case.
                val pausedMembers = policy.chargedTargets.filter { now < (settings.pausedTargets[it] ?: 0L) }
                val scopedUntil = pausedMembers.maxOfOrNull { settings.pausedTargets.getValue(it) }
                val fullyPaused = globalPaused ||
                    (pausedMembers.isNotEmpty() && pausedMembers.size == policy.chargedTargets.size)
                PolicyCard(
                    policy = policy,
                    usage = usage[policy.id],
                    effect = ruleEffects[policy.id],
                    nowMs = now,
                    paused = fullyPaused,
                    scopedUntilMs = scopedUntil.takeIf { !globalPaused },
                    onResume = { viewModel.endTargetPause(policy.chargedTargets) },
                    onToggle = { viewModel.setPolicyEnabled(policy, it) },
                    onDelete = { viewModel.deletePolicy(policy) },
                    onEdit = { editingId = policy.id },
                )
            }
        }
    }

    if (showWorkoutAllowlist) {
        WorkoutAllowlistSheet(
            allowed = settings.workoutAllowedPackages,
            workoutPackage = settings.workoutAppPackage,
            onAllow = viewModel::setWorkoutAppAllowed,
            onDismiss = { showWorkoutAllowlist = false },
        )
    }

    if (showAdd || editing != null) {
        AddBlockSheet(
            allPolicies = policies,
            editing = editing,
            grayscaleAvailable = grayscaleAvailable,
            onDismiss = { showAdd = false; editingId = null },
            onSave = { kind, matcher, label, draft ->
                viewModel.savePolicy(kind, matcher, label, draft)
                showAdd = false
                editingId = null
            },
        )
    }
}

/**
 * The order the cards are in.
 *
 * Two chips rather than a menu behind an icon: there are two answers, both worth reading, and the
 * chosen one has to be visible — a list quietly in an order you did not pick is how you end up
 * believing a rule is missing.
 */
@Composable
private fun SortRow(selected: PolicySort, onSelect: (PolicySort) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            "Sort",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        PolicySort.entries.forEach { sort ->
            FilterChip(
                selected = sort == selected,
                onClick = { onSelect(sort) },
                label = { Text(sort.label) },
            )
        }
    }
}

@Composable
private fun EmptyState() {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp)) {
            Text("Nothing is blocked yet", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                "Add the apps that eat your evenings. You can block them outright, or give " +
                    "yourself a few minutes out of every hour.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
