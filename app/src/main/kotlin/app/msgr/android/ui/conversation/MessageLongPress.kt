package app.msgr.android.ui.conversation

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed

/**
 * A bubble's long-press (MSGR-5.10-ANDROID), seen BEFORE anything inside the bubble: a web link or a failed message's
 * retry consumes the press it starts on, which hid it from an ordinary tap detector, and a link's click would fire on
 * the release of a long press. So the press is watched on the Initial pass without consuming it; a press held past
 * the long-press timeout without moving calls [onLongPress] and then consumes the rest of that gesture, so the link
 * or retry underneath sees it cancelled instead of tapped. A tap, a scroll or a swipe-to-reply passes through as
 * before. Every press it watches is claimed in [presses] (MSGR-29.1-ANDROID), so the list's background long-press
 * leaves it to this bubble.
 */
internal suspend fun PointerInputScope.detectBubbleLongPress(
    presses: BubblePresses?,
    onLongPress: () -> Unit,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        presses?.claim(down.id)
        var ended = false
        val slop = viewConfiguration.touchSlop
        withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            while (!ended) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id }
                val moved = change != null && (change.position - down.position).getDistance() > slop
                ended = change == null || change.changedToUpIgnoreConsumed() || change.isConsumed || moved
            }
        }
        if (ended) return@awaitEachGesture
        onLongPress()
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
    }
}
