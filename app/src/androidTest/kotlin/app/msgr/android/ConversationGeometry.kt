package app.msgr.android

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import app.msgr.android.ui.conversation.ConversationTags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlin.math.abs

// Laid-out Compose geometry for the MSGR-3.12-ANDROID keyboard and composer tests: where message rows, the list and
// the composer field actually sit in the window, read from the semantics tree after layout — never from list state.

/** The newest row of [mixedHeightMessages]: the list's bottom item while following the latest messages. */
const val MIXED_NEWEST = "h${MIXED_HEIGHT_COUNT - 1}"

/** A mid-history row ("Row 40") the reading-history tests scroll to. */
const val MIXED_HISTORY_TEXT = "Row 40"

/** How far a reference message may drift from its viewport-relative position after a resize settles. */
val REFERENCE_TOLERANCE = 8.dp

/** A node's vertical extent in window pixels: unclipped position + size (boundsInRoot is clipped to the list). */
data class Span(
    val top: Float,
    val bottom: Float,
) {
    /** The span's height in pixels. */
    val height: Float get() = bottom - top

    /** True when this span lies wholly inside [outer]. */
    fun within(outer: Span): Boolean = top >= outer.top && bottom <= outer.bottom
}

/** This node's window [Span] (shared with the MSGR-3.13-ANDROID retention helpers). */
internal fun SemanticsNode.span(): Span = Span(positionInWindow.y, positionInWindow.y + size.height)

/** Every message row's tag starts with this; the rest is the row's stored message id. */
internal val MESSAGE_TAG_PREFIX = ConversationTags.message("")

/** Matches any conversation message row (shared with the MSGR-3.13-ANDROID retention helpers). */
internal val isMessageRow =
    SemanticsMatcher("a conversation message row") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(MESSAGE_TAG_PREFIX) == true
    }

/** The window span of the single node tagged [tag], or null while it is not composed. */
fun ComposeTestRule.spanOf(tag: String): Span? = onAllNodesWithTag(tag).fetchSemanticsNodes().singleOrNull()?.span()

/** The window span of the node tagged [tag], failing with [label] when it is missing. */
fun ComposeTestRule.requireSpan(
    tag: String,
    label: String,
): Span = spanOf(tag) ?: throw AssertionError("$label: no node tagged $tag")

/** True when message [id]'s row lies wholly inside the list's viewport. */
fun ComposeTestRule.messageFullyInList(id: String): Boolean {
    val row = spanOf(ConversationTags.message(id)) ?: return false
    val list = spanOf(ConversationTags.LIST) ?: return false
    return row.within(list)
}

/**
 * A message whose place on screen a resize must keep: [id], and the distance in pixels from the bottom of its row to
 * the bottom edge of the list's viewport.
 *
 * Viewport-relative position is measured from the viewport's BOTTOM edge. The list is a reversed LazyColumn anchored
 * at its bottom (newest last), so that edge is the one the list's scroll position is kept against; it is also where
 * the keyboard and the composer push from. Measured from the top instead, every keyboard show would "move" each
 * message by the keyboard's height even though the user still sees it sitting the same distance above the composer.
 */
data class Reference(
    val id: String,
    val fromListBottom: Float,
)

/**
 * The fully visible message row nearest the list's bottom edge, as a [Reference]: the row a bottom-anchored resize
 * keeps in view, so a later "not visible" is a real failure rather than a reference chosen off the shrinking (top)
 * edge, which any bottom-anchored resize scrolls out of view while keeping its distance from the bottom.
 */
fun ComposeTestRule.captureReference(): Reference {
    val list = requireSpan(ConversationTags.LIST, "capturing a reference")
    val row =
        onAllNodes(isMessageRow)
            .fetchSemanticsNodes()
            .filter { it.span().within(list) }
            .maxByOrNull { it.span().bottom }
            ?: throw AssertionError("capturing a reference: no message row fully inside the list $list")
    val id = row.config[SemanticsProperties.TestTag].removePrefix(MESSAGE_TAG_PREFIX)
    return Reference(id, list.bottom - row.span().bottom)
}

/**
 * After a resize settles, the same reference remains visible (fully when it fits at its original anchor), within
 * [REFERENCE_TOLERANCE] of its original bottom-relative position, without jumping to [newestId].
 */
fun ComposeTestRule.assertReferenceHeld(
    reference: Reference,
    newestId: String,
    label: String,
) {
    val list = requireSpan(ConversationTags.LIST, label)
    val row = requireSpan(ConversationTags.message(reference.id), "$label: reference ${reference.id}")
    val tolerance = with(density) { REFERENCE_TOLERANCE.toPx() }
    assertReferenceGeometry(reference, row, list, tolerance, label)
    assertEquals("$label: newest message $newestId fully visible (a forced jump)", false, messageFullyInList(newestId))
}

/** The assertions used by the real geometry adapter, also exercised with deterministic boundary cases. */
internal fun assertReferenceGeometry(
    reference: Reference,
    row: Span,
    list: Span,
    tolerance: Float,
    label: String,
) {
    val drift = (list.bottom - row.bottom) - reference.fromListBottom
    assertTrue(
        "$label: reference ${reference.id} drifted ${drift}px from its place above the list's bottom edge " +
            "(tolerance ${tolerance}px; row $row, list $list)",
        abs(drift) <= tolerance,
    )
    // Keeping the original bottom offset can clip a row after a resize, even when its height alone fits.
    // Require the whole row whenever it fits at that anchor; otherwise it must still intersect the viewport.
    val fitsAtAnchor = reference.fromListBottom >= 0 && reference.fromListBottom + row.height <= list.height
    val visible = if (fitsAtAnchor) row.within(list) else row.top < list.bottom && row.bottom > list.top
    assertTrue("$label: reference ${reference.id} not visible (row $row, list $list)", visible)
}

/**
 * Following the latest messages ([label] names the moment): the newest bubble [newestId] is fully inside the list and
 * wholly above the composer field, and the field's bottom is at or above [obstructionTop] — the top of the keyboard,
 * or of the navigation bar while there is none.
 */
fun ComposeTestRule.assertNewestAboveComposer(
    newestId: String,
    field: Span,
    obstructionTop: Float,
    label: String,
) {
    val list = requireSpan(ConversationTags.LIST, label)
    val newest = requireSpan(ConversationTags.message(newestId), "$label: newest $newestId")
    assertTrue("$label: newest $newestId not fully inside the list (row $newest, list $list)", newest.within(list))
    assertTrue("$label: newest $newestId overlaps the composer (row $newest, field $field)", newest.bottom <= field.top)
    assertTrue(
        "$label: composer field bottom ${field.bottom} below the keyboard/navigation inset top $obstructionTop",
        field.bottom <= obstructionTop + SUBPIXEL,
    )
}

private val hasReplyAction =
    SemanticsMatcher("has the Reply action") { node ->
        node.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any { it.label == "Reply" }
    }

/**
 * Swipes message [id]'s bubble right — the bubble itself, which carries the swipe and the "Reply" action, rather than
 * its full-width row, whose left edge is empty space beside an outgoing bubble.
 */
fun ComposeTestRule.swipeToReply(id: String) {
    onNode(hasReplyAction and hasAnyAncestor(hasTestTag(ConversationTags.message(id))), useUnmergedTree = true)
        .performTouchInput { swipeRight() }
}

/** Rounding slack for comparing a float layout position with an integer inset edge. */
const val SUBPIXEL = 0.5f
