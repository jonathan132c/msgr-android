// The 44dp target and the 1px centre tolerance are literal test geometry.
@file:Suppress("MagicNumber")

package app.msgr.android

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.ui.camera.CameraTags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * MSGR-11.264-ANDROID, the MSGR-31.23 review nits that show on screen, through MainActivity over the fake camera: an
 * empty Add text field shows its "Add text…" hint inside the pill (and loses it when typed into, regains it when
 * cleared), and a text item's accessibility node is at least 44dp on each axis around its glyph box. The item is the
 * narrow letter "i" so the glyph box is surely under 44dp and the padding is really measured. Every wait is on the edit
 * probe's value or a node, bounded.
 */
@RunWith(AndroidJUnit4::class)
class CameraTextAccessibilityTest {
    private val camera = FakeCameraRule()
    private val compose = createAndroidComposeRule<MainActivity>()
    private val probe = EditProbeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain.outerRule(SeededCredentialsRule()).around(FreshSettingsRule()).around(camera).around(probe).around(compose)

    private val hint = hasText("Add text…")
    private val itemNode = hasContentDescription("i, text on the photo")

    private fun openField() {
        compose.reviewPhoto()
        compose.onNode(described("Add text")).performClick()
        compose.awaitNode(hasTestTag(CameraTags.EDIT_TEXT_FIELD))
    }

    private fun addNarrowItem() {
        openField()
        compose.onNodeWithTag(CameraTags.EDIT_TEXT_FIELD).performTextInput("i")
        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.texts.size == 1 }
        compose.onNodeWithTag(CameraTags.EDIT_TEXT_FIELD).performImeAction()
        compose.awaitNoNode(hasTestTag(CameraTags.EDIT_TEXT_FIELD))
        compose.awaitNode(hasTestTag(CameraTags.EDIT_TEXT_ITEM))
    }

    /** The hint is read from the unmerged tree: the field's own semantics may absorb its children. */
    private fun hintShown() = compose.onAllNodes(hint, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun awaitHint(shown: Boolean) = compose.waitUntil(ASYNC_TIMEOUT_MS) { hintShown() == shown }

    private fun density(): Float = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density

    private fun bounds(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun hintBounds() = compose.onNode(hint, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun inside(inner: Rect, outer: Rect): Boolean {
        val across = inner.left >= outer.left && inner.right <= outer.right
        return across && inner.top >= outer.top && inner.bottom <= outer.bottom
    }

    /**
     * The review sits under imePadding, so the layout moves while the keyboard's inset animation runs, and each fetch
     * waits for idle (letting frames pass): two nodes read one after the other can come from different frames. Read both
     * until two consecutive reads agree and [holds] is true of them, bounded, and return THAT read for the assertions.
     */
    private fun settledPair(first: () -> Rect, second: () -> Rect, holds: (Rect, Rect) -> Boolean): Pair<Rect, Rect> {
        var previous: Pair<Rect, Rect>? = null
        var settled: Pair<Rect, Rect>? = null
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            val read = first() to second()
            settled = read.takeIf { it == previous && holds(it.first, it.second) }
            previous = read
            settled != null
        }
        return checkNotNull(settled) { "no settled read; the last was $previous" }
    }

    private fun centred(item: Rect, glyphs: Rect): Boolean {
        val acrossX = abs(item.center.x - glyphs.center.x) <= 1f
        return acrossX && abs(item.center.y - glyphs.center.y) <= 1f
    }

    @Test
    fun anEmptyTextFieldShowsTheAddTextHintInsideThePill() {
        openField()

        awaitHint(true)
        // Both rects from ONE settled layout: the review's imePadding moves the field while the keyboard animates, so
        // two separate fetches can read the field mid-animation and the hint once it settled. Asserted on the one
        // settled read, never on fresh reads taken after it (the keyboard may still be moving them).
        val (shown, pill) = settledPair(::hintBounds, { bounds(CameraTags.EDIT_TEXT_FIELD) }, ::inside)
        assertTrue("the hint $shown lies inside the field $pill", shown.left >= pill.left && shown.right <= pill.right)
        assertTrue("the hint $shown lies inside the field $pill", shown.top >= pill.top && shown.bottom <= pill.bottom)
    }

    @Test
    fun typingHidesTheHintAndClearingBringsItBack() {
        openField()
        awaitHint(true)

        compose.onNodeWithTag(CameraTags.EDIT_TEXT_FIELD).performTextInput("Hi")
        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.texts.size == 1 }
        awaitHint(false)

        compose.onNodeWithTag(CameraTags.EDIT_TEXT_FIELD).performTextClearance()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.texts.none { it.text.isNotBlank() } }
        awaitHint(true)
    }

    @Test
    fun theTextItemsAccessibleNodeIsAtLeast44dpEachWay() {
        addNarrowItem()

        compose.onNodeWithTag(CameraTags.EDIT_TEXT_ITEM).assertWidthIsAtLeast(44.dp)
        compose.onNodeWithTag(CameraTags.EDIT_TEXT_ITEM).assertHeightIsAtLeast(44.dp)
    }

    @Test
    fun theNodeIsCentredOnTheGlyphsAndTheOutlineStillHugsThem() {
        addNarrowItem()

        // Closing the field hides the keyboard, so the layout moves under imePadding: assert on one settled read.
        val (item, glyphs) =
            settledPair({ bounds(CameraTags.EDIT_TEXT_ITEM) }, { bounds(CameraTags.EDIT_TEXT_GLYPHS) }, ::centred)
        val minPx = 44 * density()
        assertTrue("the glyph box ${glyphs.width} x ${glyphs.height} px is under 44dp", glyphs.width < minPx && glyphs.height < minPx)
        assertTrue("the padded node $item is bigger than the glyphs $glyphs", item.width > glyphs.width && item.height > glyphs.height)
        assertTrue("centres agree in x: $item vs $glyphs", abs(item.center.x - glyphs.center.x) <= 1f)
        assertTrue("centres agree in y: $item vs $glyphs", abs(item.center.y - glyphs.center.y) <= 1f)
    }

    @Test
    fun eachItemIsStillExactlyOneDescribedNode() {
        addNarrowItem()

        compose.onAllNodes(itemNode).assertCountEquals(1)
        val glyphs = compose.onNodeWithTag(CameraTags.EDIT_TEXT_GLYPHS).fetchSemanticsNode().config
        assertFalse("the glyph box has no click action", glyphs.contains(SemanticsActions.OnClick))
        assertFalse("the glyph box has no description", glyphs.contains(SemanticsProperties.ContentDescription))
        assertEquals("one item in the edit list", 1, probe.latest.texts.size)
    }

    @Test
    fun thePaddedNodesClickActionStillSelectsAndReopensTheField() {
        addNarrowItem()

        compose.onNodeWithTag(CameraTags.EDIT_TEXT_ITEM).performSemanticsAction(SemanticsActions.OnClick)

        compose.awaitNode(hasTestTag(CameraTags.EDIT_TEXT_FIELD))
    }
}
