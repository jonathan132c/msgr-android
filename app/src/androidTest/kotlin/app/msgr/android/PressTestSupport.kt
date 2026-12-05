package app.msgr.android

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performTouchInput
import app.msgr.android.ui.chatlist.ChatListActions
import app.msgr.android.ui.chatlist.ChatRowActions
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.theme.PressFrame
import app.msgr.android.ui.theme.PressProbe
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.messaging.MessageRow
import org.junit.Assert.assertEquals
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList

/**
 * MSGR-27.2-ANDROID: the press-growth test seam. Records every frame the press nodes draw (LocalPressProbe), because
 * the 1dp growth lies OUTSIDE a node's bounds and so outside its captureToImage; tests read the drawn shape here.
 */
class PressRecorder : PressProbe {
    val frames = CopyOnWriteArrayList<PressFrame>()

    override fun drew(frame: PressFrame) {
        frames += frame
    }

    /** Frames drawn by a press node whose bounds' centre lies inside [boundsPx] (a node's bounds in the root, px). */
    fun inside(
        boundsPx: Rect,
        raised: Boolean? = null,
    ): List<PressFrame> = frames.filter {
        boundsPx.contains(it.boundsInRoot.center) && (raised == null || it.raised == raised)
    }

    /** The newest frame inside [boundsPx]; fails naming what was recorded when there is none. */
    fun last(
        boundsPx: Rect,
        raised: Boolean? = null,
    ): PressFrame = inside(boundsPx, raised).lastOrNull()
        ?: throw AssertionError("no press frame inside $boundsPx (raised=$raised) among ${frames.size} recorded")

    /** Drops what was recorded so far, so later reads see only frames drawn after now. */
    fun clear() = frames.clear()
}

/** A node's bounds in the root, px. */
fun SemanticsNodeInteraction.boundsPx(): Rect = fetchSemanticsNode().boundsInRoot

/** Px insets of a content node inside an element: the element's padding around it. */
data class InsetsPx(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

/**
 * What MSGR-27.2-ANDROID AC3 reads of one element: its layout bounds, its touch bounds (the first clickable node at or
 * under it, widened by the platform to ViewConfiguration.minimumTouchTargetSize — 48dp), the padding around its first
 * text (null for a control with none), and the bounds of every node under it, so anything inside that moved or
 * resized shows as a difference. Read with the unmerged tree.
 */
data class Measured(
    val bounds: Rect,
    val touch: Rect,
    val padding: InsetsPx?,
    val subtree: List<Rect>,
)

/** Measures the node (fetched from the unmerged tree) as [Measured]. */
fun SemanticsNodeInteraction.measure(): Measured {
    val node = fetchSemanticsNode()
    val nodes = node.flatten()
    val touchNode = nodes.firstOrNull { SemanticsActions.OnClick in it.config } ?: node
    val b = node.boundsInRoot
    val padding =
        nodes.drop(1).firstOrNull { SemanticsProperties.Text in it.config }?.boundsInRoot?.let {
            InsetsPx(it.left - b.left, it.top - b.top, b.right - it.right, b.bottom - it.bottom)
        }
    return Measured(b, touchNode.touchBoundsInRoot, padding, nodes.map { it.boundsInRoot })
}

private fun SemanticsNode.flatten(): List<SemanticsNode> = listOf(this) + children.flatMap { it.flatten() }

/** Presses the node's centre and keeps it held. */
fun SemanticsNodeInteraction.pressAndHold() = performTouchInput { down(center) }

/** Lifts the held pointer. */
fun SemanticsNodeInteraction.releasePress() = performTouchInput { up() }

/** Cancels the held pointer, as a parent taking the gesture does. */
fun SemanticsNodeInteraction.cancelPress() = performTouchInput { cancel() }

/** Advances the paused test clock well past the press spring's ~200 ms settle, then waits for the frame's draw. */
fun ComposeContentTestRule.settlePress() {
    mainClock.advanceTimeBy(PRESS_SETTLE_MS)
    awaitDraw()
}

/** Steps the paused clock one frame at a time for [frames] frames, drawing each, so every spring sample is recorded. */
fun ComposeContentTestRule.stepPressFrames(frames: Int) {
    repeat(frames) {
        mainClock.advanceTimeBy(PRESS_FRAME_MS)
        awaitDraw()
    }
}

/**
 * Waits until the window has drawn its current state. The paused clock moves the animation, but drawing runs on the
 * platform's own frame, so a probe read straight after advancing can still see the previous frame; a capture draws.
 */
fun ComposeContentTestRule.awaitDraw() {
    // The first root is the content's window; a popup (a long-press menu) would be a second one.
    onAllNodes(isRoot()).onFirst().captureToImage()
}

/** Asserts [drawn] is [rest] grown by exactly [px] on every side — the probe's geometry, not a renderer's pixels. */
fun assertGrownBy(
    what: String,
    rest: Rect,
    drawn: Rect,
    px: Float,
) {
    assertEquals("$what left", rest.left - px, drawn.left, PRESS_EPS)
    assertEquals("$what top", rest.top - px, drawn.top, PRESS_EPS)
    assertEquals("$what right", rest.right + px, drawn.right, PRESS_EPS)
    assertEquals("$what bottom", rest.bottom + px, drawn.bottom, PRESS_EPS)
}

/** A node's own box (0,0 at its top-left) for bounds in the root. */
fun ownBox(bounds: Rect): Rect = Rect(Offset.Zero, bounds.size)

/** The frame's drawn shape in root px (the probe reports it in the node's own coordinates). */
fun PressFrame.drawnInRoot(): Rect = drawn.translate(boundsInRoot.topLeft)

/**
 * The content window's rendered root (MSGR-27.5-ANDROID): pixels a press draws OUTSIDE a node's bounds are only here,
 * and a clip earlier in the chain shows as those pixels staying unchanged even though the probe reports the growth.
 */
fun ComposeContentTestRule.rootBitmap(): Bitmap = onAllNodes(isRoot()).onFirst().captureToImage().asAndroidBitmap()

/**
 * An implementation of interface [T] whose every method does nothing — for a screen's action interface with many
 * events, when a press test only presses (MSGR-27.5-ANDROID).
 */
inline fun <reified T : Any> noActions(): T {
    val type = T::class.java
    val proxy =
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
            when (method.name) {
                "equals" -> self === args?.firstOrNull()
                "hashCode" -> System.identityHashCode(self)
                "toString" -> type.simpleName
                else -> null
            }
        }
    return proxy as T
}

/** Chat-list actions that do nothing: the press tests only press. */
object NoChatListActions : ChatListActions {
    override val row: ChatRowActions =
        object : ChatRowActions {
            override fun open(row: ConversationRow) = Unit

            override fun setPinned(
                row: ConversationRow,
                pinned: Boolean,
            ) = Unit

            override fun setMuted(
                row: ConversationRow,
                muted: Boolean,
            ) = Unit

            override fun markRead(row: ConversationRow) = Unit

            override fun moveToFolder(
                row: ConversationRow,
                folder: String?,
            ) = Unit

            override fun delete(row: ConversationRow) = Unit
        }

    override fun onQueryChange(query: String) = Unit

    override fun onFilterSelect(filter: ChatFilter) = Unit

    override fun onOpenRequests() = Unit

    override fun onCamera() = Unit

    override fun onMoreOptions() = Unit

    override fun onEditFolders() = Unit
}

/** Conversation actions that do nothing: the press tests only press. */
object NoConversationActions : ConversationActions {
    override fun onBack() = Unit

    override fun onComposerChange(text: String) = Unit

    override fun onSend() = Unit

    override fun onReply(message: MessageRow) = Unit

    override fun onCancelReply() = Unit

    override fun onRetry(message: MessageRow) = Unit
}

/**
 * Past the spring's settle (~200 ms) plus a scrolling list's 100 ms tap delay before a row reports its press, on the
 * paused clock — and under the 400 ms long-press timeout, so a held row or bubble never opens its menu mid-test.
 */
const val PRESS_SETTLE_MS = 380L

/** One frame of the paused clock. */
const val PRESS_FRAME_MS = 16L

/** Geometry tolerance in px: the probe reports floats from the same arithmetic. */
const val PRESS_EPS = 0.01f
