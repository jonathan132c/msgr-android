package app.msgr.android.ui.stories

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay

/**
 * Compose's frame clock drives active duration; wall-clock expiry is read independently by the callback. Frames are
 * awaited every frame only while [animating]; otherwise nothing moves per frame, so the clock wakes only for the
 * expiry check ([untilExpiryMs]) and the composition can go idle instead of running a frame loop forever.
 */
@Composable
internal fun StoryViewerClock(
    epoch: Any?,
    animating: Boolean,
    untilExpiryMs: () -> Long,
    onFrame: (deltaMs: Long) -> Unit,
) {
    val current by rememberUpdatedState(onFrame)
    val until by rememberUpdatedState(untilExpiryMs)
    // Reset the baseline on selection/loading/pause/motion/lifecycle changes. A window that receives no background
    // frames must not count the entire background interval as active playback on its first resumed frame.
    LaunchedEffect(epoch, animating) {
        var previous = withFrameNanos { it / NANOS_PER_MS }
        current(0L)
        while (!animating) {
            // Sleep to one frame before the current story's expiry, then check it inside that frame.
            delay(expiryWait(until()))
            withFrameNanos { current(0L) }
        }
        while (true) {
            val now = withFrameNanos { it / NANOS_PER_MS }
            current((now - previous).coerceAtLeast(0L))
            previous = now
        }
    }
}

/** Release video while backgrounded or a navigation transition removes this destination from RESUMED. */
@Composable
internal fun rememberViewerActive(lifecycle: Lifecycle): Boolean {
    var active by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            active = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return active
}

/** The idle clock's sleep: up to one frame short of expiry, re-checked at least every [EXPIRY_CHECK_MAX_MS]. */
internal fun expiryWait(untilMs: Long): Long = (untilMs.coerceAtMost(EXPIRY_CHECK_MAX_MS) - FRAME_MS).coerceAtLeast(0)

private const val NANOS_PER_MS = 1_000_000L
private const val FRAME_MS = 16L
private const val EXPIRY_CHECK_MAX_MS = 1_000L
