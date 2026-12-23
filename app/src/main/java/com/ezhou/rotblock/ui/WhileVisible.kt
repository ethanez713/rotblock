package com.ezhou.rotblock.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

/**
 * Runs [block] now and every [periodMs] for as long as the screen is visible.
 *
 * A plain `LaunchedEffect` loop follows the composition, which survives the app going to the
 * background, so it would keep the phone working for a screen nobody is looking at.
 */
@Composable
fun RepeatWhileVisible(periodMs: Long, vararg keys: Any?, block: suspend () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val latest by rememberUpdatedState(block)
    LaunchedEffect(owner, periodMs, *keys) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                latest()
                delay(periodMs)
            }
        }
    }
}

/** The time, re-read every second. For state that changes with the clock and announces nothing. */
@Composable
fun rememberNow(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    RepeatWhileVisible(1_000) { now = System.currentTimeMillis() }
    return now
}
