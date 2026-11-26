package app.msgr.android.ui.stories

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs

/** A held pointer pauses immediately, and releasing a hold or cancelling it never synthesizes a tap. */
@Composable
internal fun Modifier.storyViewerGestures(actions: StoryViewerActions): Modifier {
    val current by rememberUpdatedState(actions)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            current.onHold(true)
            try {
                var finished = false
                var moved = false
                while (!finished) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id }
                    if (change == null || event.changes.size != 1 || change.isConsumed) break
                    val delta = change.position - down.position
                    if (delta.getDistance() > viewConfiguration.touchSlop) moved = true
                    if (!change.pressed) {
                        change.consume()
                        when {
                            delta.y > viewConfiguration.touchSlop * SWIPE_SLOP && abs(delta.y) > abs(delta.x) ->
                                current.onClose()
                            !moved &&
                                change.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis ->
                                if (down.position.x < size.width / THIRDS) current.onPrevious() else current.onNext()
                        }
                        finished = true
                    }
                }
            } finally {
                current.onHold(false)
            }
        }
    }
}

private const val SWIPE_SLOP = 3
private const val THIRDS = 3f
