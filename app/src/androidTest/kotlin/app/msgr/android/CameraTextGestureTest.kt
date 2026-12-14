// Gesture offsets are literal test geometry.
@file:Suppress("MagicNumber")

package app.msgr.android

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraTags
import app.msgr.core.camera.NormPoint
import app.msgr.core.camera.TextFont
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * MSGR-31.23-ANDROID AC1's gesture clause, through MainActivity over the fake camera: "Add text" opens the entry field,
 * typing adds one item at the centre, Done closes the field and leaves the item, a swipe on it MOVES it and a two-finger
 * spread RESIZES it — each measured in the edit list the review reports (the debug-only probe), the real gesture layer
 * in between. The item is in the display font. Every wait is on the probe's own value or a node, bounded.
 */
@RunWith(AndroidJUnit4::class)
class CameraTextGestureTest {
    private val camera = FakeCameraRule()
    private val compose = createAndroidComposeRule<MainActivity>()
    private val probe = EditProbeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain.outerRule(SeededCredentialsRule()).around(FreshSettingsRule()).around(camera).around(probe).around(compose)

    private fun addHi() {
        compose.reviewPhoto()
        compose.onNode(described("Add text")).performClick()
        compose.awaitNode(hasTestTag(CameraTags.EDIT_TEXT_FIELD))
        compose.onNodeWithTag(CameraTags.EDIT_TEXT_FIELD).performTextInput("Hi")
        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.texts.size == 1 }
        compose.onNodeWithTag(CameraTags.EDIT_TEXT_FIELD).performImeAction()
        compose.awaitNoNode(hasTestTag(CameraTags.EDIT_TEXT_FIELD))
        compose.awaitNode(hasTestTag(CameraTags.EDIT_TEXT_ITEM))
    }

    @Test
    fun typedTextIsOneItemAtTheCentreInTheDisplayFontAndDoneKeepsIt() {
        addHi()

        val item = probe.latest.texts.single()
        assertEquals("the typed text", "Hi", item.text)
        assertEquals("the centre", NormPoint(0.5f, 0.5f), item.position)
        assertEquals("the base size", 1f, item.scale, 0f)
        assertEquals("the font", TextFont.Display, item.font)
    }

    @Test
    fun aSwipeOnTheItemMovesItAndASpreadResizesIt() {
        addHi()
        val before = probe.latest.texts.single()

        compose.onNodeWithTag(CameraTags.EDIT_TEXT_ITEM).performTouchInput {
            swipe(center, center + Offset(160f, -120f), 300L)
        }

        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.texts.singleOrNull()?.position != before.position }
        val moved = probe.latest.texts.single()
        assertTrue("moved right by a measurable amount: ${moved.position}", moved.position.x - before.position.x > 0.03f)
        assertTrue("moved up by a measurable amount: ${moved.position}", before.position.y - moved.position.y > 0.02f)
        assertEquals("a drag does not resize", 1f, moved.scale, 0f)

        compose.onNodeWithTag(CameraTags.EDIT_TEXT_ITEM).performTouchInput {
            pinch(center - Offset(30f, 0f), center - Offset(150f, 0f), center + Offset(30f, 0f), center + Offset(150f, 0f), 400L)
        }

        compose.waitUntil(ASYNC_TIMEOUT_MS) { (probe.latest.texts.singleOrNull()?.scale ?: 1f) > 1.5f }
        val resized = probe.latest.texts.single()
        assertTrue("resized larger: ${resized.scale}", resized.scale > 1.5f)
        assertTrue("the drag survived the pinch: ${resized.position}", abs(resized.position.x - moved.position.x) < 0.2f)
        assertEquals("still the one item", 1, probe.latest.texts.size)
    }

    @Test
    fun aTapOnTheItemReopensTheFieldOnIt() {
        addHi()

        compose.onNodeWithTag(CameraTags.EDIT_TEXT_ITEM).performClick()

        compose.awaitNode(hasTestTag(CameraTags.EDIT_TEXT_FIELD))
    }

    @Test
    fun theItemSaysItIsSelectedAndItsClickActionReopensTheField() {
        addHi()

        compose.onNodeWithTag(CameraTags.EDIT_TEXT_ITEM).assertIsSelected()
        compose.onNodeWithTag(CameraTags.EDIT_TEXT_ITEM).performSemanticsAction(SemanticsActions.OnClick)

        compose.awaitNode(hasTestTag(CameraTags.EDIT_TEXT_FIELD))
    }
}
