package app.msgr.android

import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import kotlin.math.abs

// MSGR-33.6-ANDROID: what every screenshot-warning-dot test shares. The dot is found by BOTH its description and the
// surface's tag, in the UNMERGED tree — a clickable row merges its children, so the merged node's bounds would be the
// row's, not the dot's.

/** The dot's one content description. */
const val DOT_DESCRIPTION = "Allows screenshots"

/** The ring the dot overhangs its fill by, and the measurement tolerance (the ticket's 2dp ring, +/- half a dp). */
private val DOT_RING = 2.dp
private const val DOT_TOLERANCE = 0.5f

/** The dot at [tag]: described "Allows screenshots", in the unmerged tree. */
fun ComposeTestRule.dotNode(tag: String): SemanticsNodeInteraction = onNode(
    hasContentDescription(DOT_DESCRIPTION) and hasTestTag(tag),
    useUnmergedTree = true,
)

/** Whether a dot tagged [tag] exists right now. */
fun ComposeTestRule.dotExists(tag: String): Boolean {
    val dots = onAllNodes(hasContentDescription(DOT_DESCRIPTION) and hasTestTag(tag), useUnmergedTree = true)
    return dots.fetchSemanticsNodes().isNotEmpty()
}

/** Waits (bounded) until the dot at [tag] exists: a stored flag reaches the screen off the compose clock. */
fun ComposeTestRule.awaitDot(tag: String) {
    waitUntil(ASYNC_TIMEOUT_MS) { dotExists(tag) }
}

/** Waits (bounded) until the dot at [tag] is gone, without leaving the screen. */
fun ComposeTestRule.awaitNoDot(tag: String) {
    waitUntil(ASYNC_TIMEOUT_MS) { !dotExists(tag) }
}

/** Any node tagged [tag], merged or not: for a tile whose frame sits inside a clickable row. */
fun ComposeTestRule.unmergedBounds(tag: String): DpRect = onNode(hasTestTag(tag), useUnmergedTree = true)
    .getUnclippedBoundsInRoot()

/** Asserts [actual] is within half a dp of [expected]; the message names what was measured. */
fun assertDotNear(
    what: String,
    expected: Dp,
    actual: Dp,
) = assertTrue("$what: expected $expected, measured $actual", abs((expected - actual).value) <= DOT_TOLERANCE)

/**
 * Asserts the dot at [dotTag] sits at the top-left of the tile at [tileTag], measured in the root: its box starts one ring
 * (2dp) up and left of the tile's corner, so the 25 %-of-the-tile (at least 8dp) FILL is flush with the corner; the box
 * is the fill plus a ring on every side; and its centre lies in the tile's top-left quadrant. Returns the dot's bounds.
 */
fun ComposeTestRule.assertDotAtTopLeft(
    what: String,
    dotTag: String,
    tileTag: String,
): DpRect {
    val tile = unmergedBounds(tileTag)
    val dot = dotNode(dotTag).getUnclippedBoundsInRoot()
    val edge = tile.right - tile.left
    val fill = maxOf(8.dp, edge * 0.25f)
    assertDotNear("$what dot's left vs the tile's", tile.left - DOT_RING, dot.left)
    assertDotNear("$what dot's top vs the tile's", tile.top - DOT_RING, dot.top)
    assertDotNear("$what dot's width (fill + ring on both sides)", fill + DOT_RING * 2, dot.right - dot.left)
    assertDotNear("$what dot's height", fill + DOT_RING * 2, dot.bottom - dot.top)
    val centreX = (dot.left + dot.right) / 2
    val centreY = (dot.top + dot.bottom) / 2
    assertTrue(
        "$what dot's centre ($centreX, $centreY) is not in the top-left quadrant of the tile $tile",
        centreX < (tile.left + tile.right) / 2 && centreY < (tile.top + tile.bottom) / 2,
    )
    return dot
}
