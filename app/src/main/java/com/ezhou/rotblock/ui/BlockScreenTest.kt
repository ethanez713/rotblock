package com.ezhou.rotblock.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ezhou.rotblock.Rotblock
import com.ezhou.rotblock.block.BlockSelfTest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private sealed interface BlockTestState {
    data class Idle(val message: String? = null) : BlockTestState
    data object Running : BlockTestState
    data object AwaitingReport : BlockTestState
}

/**
 * Fires the real block screen with a synthetic label and asks whether it actually appeared.
 *
 * `overlayGranted` above only proves rotblock *asked* to draw over other apps -- some OEMs grant
 * that and silently drop the window anyway, which nothing on the phone can query for. This runs
 * the exact path a real block takes (`BlockOverlay`, via [BlockSelfTest]) rather than a mock, and
 * records what the human looking at the screen reports back.
 */
@Composable
internal fun BlockScreenTestControls(context: Context) {
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<BlockTestState>(BlockTestState.Idle()) }

    // No event marks the overlay coming down -- a tap and the ten-second timeout both just stop
    // it -- so this polls the same way EnforcementCard does, and only while this state is active.
    LaunchedEffect(state) {
        if (state !is BlockTestState.Running) return@LaunchedEffect
        while (BlockSelfTest.isRunning) delay(250)
        state = BlockTestState.AwaitingReport
    }

    Text(
        "Puts the real block screen up for a few seconds, right here on top of this one. That " +
            "checks the service is running and that the window actually paints — some phones " +
            "grant the permission and drop the window anyway. It does not test foreground " +
            "detection or whether a rule would fire.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))

    when (val current = state) {
        is BlockTestState.Idle -> {
            TextButton(
                onClick = {
                    state = when (BlockSelfTest.request()) {
                        true -> BlockTestState.Running
                        false -> BlockTestState.Idle(
                            "A block is already on screen. Try again once it clears.",
                        )
                        null -> BlockTestState.Idle(
                            "Enforcement is not running, so there is nothing to test.",
                        )
                    }
                },
                contentPadding = PaddingValues(0.dp),
            ) { Text("Test the block screen") }
            current.message?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }

        BlockTestState.Running -> Text(
            "Showing it now. Tap “I saw it” on the block screen, or wait for it to go.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        BlockTestState.AwaitingReport -> {
            Text("Did it appear?", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(
                    onClick = {
                        scope.launch {
                            Rotblock.settings(context)
                                .setBlockTestResult(System.currentTimeMillis(), seen = true)
                        }
                        state = BlockTestState.Idle()
                    },
                    contentPadding = PaddingValues(0.dp),
                ) { Text("I saw it") }
                TextButton(
                    onClick = {
                        scope.launch {
                            Rotblock.settings(context)
                                .setBlockTestResult(System.currentTimeMillis(), seen = false)
                        }
                        state = BlockTestState.Idle()
                    },
                    contentPadding = PaddingValues(0.dp),
                ) { Text("Nothing appeared") }
            }
        }
    }
}
