package com.ezhou.rotblock.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ezhou.rotblock.policy.Policy
import com.ezhou.rotblock.policy.TargetKind

private enum class BlockKind(val label: String) {
    App("App"), Website("Website"), Feed("Feed"), Group("Group")
}

/** What is being configured once a target has been chosen. */
internal data class Chosen(
    val kind: TargetKind,
    val matcher: String,
    val label: String,
    val members: List<String> = emptyList(),
)

private val ChosenSaver = listSaver<Chosen?, String>(
    save = { if (it == null) emptyList() else listOf(it.kind.name, it.matcher, it.label) + it.members },
    restore = { saved ->
        if (saved.isEmpty()) null else Chosen(TargetKind.valueOf(saved[0]), saved[1], saved[2], saved.drop(3))
    },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddBlockSheet(
    /** Every rule that exists: what a group is built out of, and what cannot be added twice. */
    allPolicies: List<Policy>,
    onDismiss: () -> Unit,
    onSave: (kind: TargetKind, matcher: String, label: String, draft: RuleDraft) -> Unit,
    /** Non-null to skip the picker and edit an existing rule in place. */
    editing: Policy? = null,
    grayscaleAvailable: Boolean = false,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val existing = remember(allPolicies) { allPolicies.map { it.id }.toSet() }
    var kind by rememberSaveable { mutableStateOf(BlockKind.App) }
    /** What the group picker last handed over, so Back returns to it rather than to a blank one. */
    var groupDraft by rememberSaveable(stateSaver = ChosenSaver) { mutableStateOf<Chosen?>(null) }
    var chosen by rememberSaveable(stateSaver = ChosenSaver) {
        // A group opens on its own picker even when editing, because its members are part of what
        // is being edited and the allowance editor has no room to hold them.
        mutableStateOf(
            editing?.takeIf { it.kind != TargetKind.GROUP }
                ?.let { Chosen(it.kind, it.matcher, it.label) },
        )
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        val target = chosen
        if (target != null) {
            RuleEditor(
                chosen = target,
                existing = editing,
                grayscaleAvailable = grayscaleAvailable,
                onBack = if (editing != null && target.kind != TargetKind.GROUP) {
                    null
                } else {
                    ({ chosen = null })
                },
                onConfirm = { draft ->
                    onSave(
                        target.kind,
                        target.matcher,
                        target.label,
                        draft.copy(members = target.members),
                    )
                },
            )
            return@ModalBottomSheet
        }

        if (editing?.kind == TargetKind.GROUP) {
            GroupPicker(allPolicies, editing, groupDraft) { groupDraft = it; chosen = it }
            return@ModalBottomSheet
        }

        Column(Modifier.padding(horizontal = 20.dp)) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                BlockKind.entries.forEachIndexed { index, entry ->
                    SegmentedButton(
                        selected = kind == entry,
                        onClick = { kind = entry },
                        shape = SegmentedButtonDefaults.itemShape(index, BlockKind.entries.size),
                        label = { Text(entry.label) },
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        when (kind) {
            BlockKind.App -> AppPicker(existing) { chosen = it }
            BlockKind.Website -> WebsitePicker(existing) { chosen = it }
            BlockKind.Feed -> FeedPicker(existing) { chosen = it }
            BlockKind.Group -> GroupPicker(allPolicies, null, groupDraft) { groupDraft = it; chosen = it }
        }
    }
}

/** The one-line explanations under a control. Small, muted, and kept to a single sentence. */
@Composable
internal fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
