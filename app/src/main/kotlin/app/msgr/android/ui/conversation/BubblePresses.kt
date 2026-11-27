package app.msgr.android.ui.conversation

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Which press a message bubble saw (MSGR-29.1-ANDROID): [detectBubbleLongPress] claims every press it watches on the
 * Initial pass, before the message list's container sees it on the Main pass, so the container's background
 * long-press ([backgroundLongPress]) never fires for a press that started on a bubble — the bubble's own menu does.
 * One per message list; main thread only.
 */
internal class BubblePresses {
    private var claimed: PointerId? = null

    /** The press [id] started on a bubble. */
    fun claim(id: PointerId) {
        claimed = id
    }

    /** True when the press [id] started on a bubble. */
    fun isClaimed(id: PointerId): Boolean = claimed == id
}

/** The message list's [BubblePresses]; null (no claims) outside one, as in a lone bubble's preview. */
internal val LocalBubblePresses = staticCompositionLocalOf<BubblePresses?> { null }

/**
 * A long press on the message list's background — anywhere no bubble took the press (MSGR-29.1-ANDROID): watched on
 * the Main pass, after every row; a press a bubble claimed ([presses]) or a child consumed (a tap target), one that
 * moved past the touch slop or was consumed by the list's scroll, and one released early are left alone. Held past
 * the long-press timeout, [onLongPress] runs and the rest of the gesture is consumed, so nothing underneath sees a tap.
 */
internal fun Modifier.backgroundLongPress(
    presses: BubblePresses,
    onLongPress: () -> Unit,
): Modifier = pointerInput(presses) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
        if (down.isConsumed || presses.isClaimed(down.id)) return@awaitEachGesture
        var ended = false
        val slop = viewConfiguration.touchSlop
        withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            while (!ended) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val change = event.changes.firstOrNull { it.id == down.id }
                val moved = change != null && (change.position - down.position).getDistance() > slop
                ended = change == null || change.changedToUpIgnoreConsumed() || change.isConsumed || moved
            }
        }
        if (ended) return@awaitEachGesture
        onLongPress()
        do {
            val event = awaitPointerEvent(PointerEventPass.Main)
            event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
    }
}
