package app.msgr.android

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import app.msgr.android.ui.conversation.ConversationTags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

// MSGR-3.13-ANDROID: what the retention tests observe on the production conversation screen, kept as three separate
// ledgers as the ticket asks — STORED ids (what msgr.db or the screen's input holds), PRESENTED ids (the message-row
// semantics nodes the list actually composed, by their ConversationTags.message(id) tag) and VISIBLE bounds (the
// measured window Span of a presented row that intersects the list's viewport). Never list state, never fixed sleeps.

/** The widest vertical band of the list's viewport that no message row may leave uncovered once a scroll settles. */
val BLANK_BAND_TOLERANCE = 120.dp

/** How long one fling gesture takes: fast enough that the list keeps flinging after the finger lifts. */
const val FLING_MS = 60L

/** True when this span and [other] overlap by at least a pixel. */
fun Span.intersects(other: Span): Boolean = top < other.bottom && bottom > other.top

/** Every message-row node the list has composed right now, by stored id, with each node's window span. */
fun ComposeTestRule.presentedRows(): Map<String, List<Span>> = onAllNodes(isMessageRow)
    .fetchSemanticsNodes()
    .groupBy({ it.config[SemanticsProperties.TestTag].removePrefix(MESSAGE_TAG_PREFIX) }, { it.span() })

/** The presented rows whose measured span intersects the list's viewport, by id. */
fun ComposeTestRule.visibleRows(label: String): Map<String, Span> {
    val list = requireSpan(ConversationTags.LIST, label)
    return presentedRows()
        .mapNotNull { (id, spans) -> spans.firstOrNull { it.intersects(list) }?.let { id to it } }
        .toMap()
}

/** Fails, naming each id and its node count, when any stored message is presented by more than one row node. */
fun ComposeTestRule.assertNoDuplicateRows(label: String) {
    val duplicated = presentedRows().filterValues { it.size > 1 }.mapValues { it.value.size }
    assertEquals("$label: ids presented by more than one row node (id=count)", emptyMap<String, Int>(), duplicated)
}

/**
 * The viewport is not blank: measured, not mere node presence. At least one message row intersects the list, and the
 * widest band of the list no row covers (padding, the typing row and inter-row gaps included) is at most
 * [BLANK_BAND_TOLERANCE]. A list that settled showing nothing — or a sliver of rows above an empty screen — fails with
 * the band it measured.
 */
fun ComposeTestRule.assertViewportNotBlank(label: String) {
    val list = requireSpan(ConversationTags.LIST, label)
    val rows = visibleRows(label).values.sortedBy { it.top }
    assertTrue("$label: no message row inside the list's viewport $list", rows.isNotEmpty())
    var covered = list.top
    var widest = 0f
    rows.forEach { row ->
        widest = maxOf(widest, row.top - covered)
        covered = maxOf(covered, row.bottom)
    }
    widest = maxOf(widest, list.bottom - covered)
    val tolerance = with(density) { BLANK_BAND_TOLERANCE.toPx() }
    assertTrue(
        "$label: ${widest}px of the list's viewport $list is blank (tolerance ${tolerance}px; rows ${rows.size})",
        widest <= tolerance,
    )
}

/**
 * Scrolls the list to the item whose KEY is [id] — the production LazyColumn's own key-to-index map — and returns the
 * row's measured span once it settles, failing with [label] when the key is not in the list, when the row is presented
 * more or less than once, or when it is not on screen.
 */
fun ComposeTestRule.revealByKey(
    id: String,
    label: String,
): Span {
    val scrolled = runCatching { onNodeWithTag(ConversationTags.LIST).performScrollToKey(id) }
    scrolled.exceptionOrNull()?.let { throw AssertionError("$label: message $id is not reachable by its key", it) }
    waitForIdle()
    val nodes = onAllNodesWithTag(ConversationTags.message(id)).fetchSemanticsNodes()
    assertEquals("$label: row nodes presenting message $id", 1, nodes.size)
    val list = requireSpan(ConversationTags.LIST, label)
    val row = nodes.single().span()
    assertTrue("$label: message $id not on screen after scrolling to it (row $row, list $list)", row.intersects(list))
    return row
}

/** One fast fling of the list: [towardOlder] drags the finger down, revealing older rows of the reversed list. */
fun ComposeTestRule.fling(towardOlder: Boolean) {
    onNodeWithTag(ConversationTags.LIST).performTouchInput {
        val inset = height * SWIPE_INSET
        if (towardOlder) {
            swipeDown(startY = top + inset, endY = bottom - inset, durationMillis = FLING_MS)
        } else {
            swipeUp(startY = bottom - inset, endY = top + inset, durationMillis = FLING_MS)
        }
    }
}

/**
 * Repeated fast scrolling with direction reversals and both boundaries, [rounds] times. Each round flings towards
 * older rows three times, reverses twice, reverses again; every second round also jumps to [oldestId] and flings past
 * it (and back), then to [newestId] and flings past it (and back). [during] runs between flings while the previous
 * fling is still animating — no wait in between — so a row update lands mid-scroll. After each round the list
 * settles and must show a non-blank viewport with no duplicated row.
 */
fun ComposeTestRule.stressScroll(
    rounds: Int,
    oldestId: String,
    newestId: String,
    label: String,
    during: (step: Int) -> Unit = {},
) {
    var step = 0
    fun flingThen(towardOlder: Boolean) {
        fling(towardOlder)
        during(step++)
    }
    repeat(rounds) { round ->
        listOf(true, true, true, false, false, true).forEach(::flingThen)
        if (round % 2 == 1) {
            revealByKey(oldestId, "$label, round ${round + 1}: oldest boundary")
            listOf(true, true, false).forEach(::flingThen)
            revealByKey(newestId, "$label, round ${round + 1}: newest boundary")
            listOf(false, false, true).forEach(::flingThen)
        }
        waitForIdle()
        assertViewportNotBlank("$label, round ${round + 1} settled")
        assertNoDuplicateRows("$label, round ${round + 1} settled")
    }
}

/**
 * The three ledgers after a sweep over every stored id ([stored], oldest first): each presented id and the visible
 * span measured for it when the list was scrolled to it.
 */
class IdLedger(
    val stored: List<String>,
) {
    /** Ids seen on a presented row node during the sweep, in the order first seen. */
    val presented = linkedSetOf<String>()

    /** The measured span of each id whose row intersected the viewport when the list was scrolled to it. */
    val visible = linkedMapOf<String, Span>()

    /** Asserts every stored id was presented and visible, and nothing was presented that is not stored. */
    fun assertComplete(label: String) {
        assertEquals("$label: stored ids never presented as a row", emptyList<String>(), stored - presented)
        assertEquals("$label: stored ids never visible on screen", emptyList<String>(), stored - visible.keys)
        assertEquals("$label: presented rows with no stored message", emptyList<String>(), (presented - stored.toSet()).toList())
    }
}

/**
 * Scrolls to every id of [stored] by key, newest first, recording the presented ids and the visible span of each,
 * checking each row is presented once; then asserts the ledgers agree ([IdLedger.assertComplete]).
 */
fun ComposeTestRule.sweep(
    stored: List<String>,
    label: String,
): IdLedger {
    val ledger = IdLedger(stored)
    stored.asReversed().forEach { id ->
        ledger.visible[id] = revealByKey(id, "$label: sweep")
        ledger.presented += presentedRows().keys
    }
    ledger.assertComplete(label)
    return ledger
}

/** How far inside the list's top and bottom edges a fling starts and ends, as a share of its height. */
private const val SWIPE_INSET = 0.15f
