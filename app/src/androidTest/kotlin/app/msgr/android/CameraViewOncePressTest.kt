package app.msgr.android

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraReviewScreen
import app.msgr.android.ui.camera.CameraSendState
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.camera.ReviewPhoto
import app.msgr.android.ui.theme.LocalPressProbe
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.PressGrowth
import app.msgr.core.camera.SendSheetRules
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-11.251-ANDROID (the MSGR-31.20 review nit): the View once toggle's press fill takes the toggle's `enabled`, so a
 * toggle disabled by a send under way is drawn at rest and never grows under a tap its switch ignores. Read from the
 * press probe's drawn geometry (the 1dp growth lies outside the node's bounds, so not in its pixels), over the
 * production review screen, with the real animator scale pinned so the pressFill branch is the one under test.
 */
@RunWith(AndroidJUnit4::class)
class CameraViewOncePressTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val animatorScale = AnimatorScaleRule()

    private val rows =
        listOf(
            ConversationRow("mara", peerAci = "aci-mara", title = "Mara Okafor", lastMessageAt = 3),
            ConversationRow("union", ConversationKind.Group, title = "Tenants Union", lastMessageAt = 2),
            ConversationRow("dad", peerAci = "aci-dad", title = "Dad", lastMessageAt = 1),
        )
    private val targets = SendSheetRules.targets(rows, emptyList(), "aci-self", groupSizes = mapOf("union" to 5))
    private val state = CameraSendState()
    private val recorder = PressRecorder()
    private var density = Density(1f)

    private fun show() {
        compose.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(LocalPressProbe provides recorder) {
                MsgrTheme {
                    CameraReviewScreen(
                        photo = ReviewPhoto.Shown(ImageBitmap(PHOTO_EDGE, PHOTO_EDGE)),
                        targets = targets,
                        state = state,
                        onRetake = {},
                        onSend = { _, _ -> },
                    )
                }
            }
        }
    }

    private fun row(key: String): SemanticsNodeInteraction {
        val tag = hasTestTag(CameraTags.sendRow(key))
        compose.onNodeWithTag(CameraTags.SEND_LIST).performScrollToNode(tag)
        return compose.onNode(tag)
    }

    private fun toggle(): SemanticsNodeInteraction = compose.onNodeWithTag(CameraTags.VIEW_ONCE)

    @Test
    fun aDisabledToggleNeverGrowsWhileASendRuns() {
        animatorScale.set("1")
        show()
        row("chat:dad").performClick()
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).performClick()
        assertTrue("sending", state.sending)
        toggle().assertIsNotEnabled()
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(PRESS_FRAME_MS)
        compose.awaitDraw()
        val bounds = toggle().boundsPx()
        // Precondition: the toggle is drawn by pressFill (at rest), so the flat motion-off fill cannot pass this vacuously.
        val rest = recorder.last(bounds, raised = false)
        assertEquals("the disabled toggle's rest progress", 0f, rest.progress, PRESS_EPS)
        assertGrownBy("the rest shape", ownBox(bounds), rest.drawn, 0f)

        toggle().pressAndHold()
        compose.settlePress()

        val surface = recorder.inside(bounds, raised = false)
        assertTrue("a disabled toggle's fill grew: $surface", surface.all { it.progress == 0f })
        assertGrownBy("the held disabled toggle", ownBox(bounds), recorder.last(bounds, raised = false).drawn, 0f)
        val raised = recorder.inside(bounds, raised = true)
        assertTrue("a raised press was drawn: $raised", raised.none { it.progress > 0f })
        assertEquals("the toggle's bounds moved", bounds, toggle().boundsPx())

        toggle().releasePress()
        compose.settlePress()
        assertEquals("view once flipped while sending", false, state.viewOnce)
    }

    @Test
    fun anEnabledToggleStillGrowsOnePxPerSideWhileHeld() {
        animatorScale.set("1")
        show()
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(PRESS_FRAME_MS)
        compose.awaitDraw()
        val bounds = toggle().boundsPx()
        assertEquals("rest progress", 0f, recorder.last(bounds, raised = false).progress, PRESS_EPS)

        toggle().pressAndHold()
        compose.settlePress()

        val held = recorder.last(bounds, raised = false)
        assertEquals("held progress", 1f, held.progress, SETTLED_PROGRESS_EPS)
        assertGrownBy("the held toggle", ownBox(bounds), held.drawn, PressGrowth.GROWTH_DP * density.density)

        toggle().releasePress()
        compose.settlePress()
        assertEquals("released progress", 0f, recorder.last(bounds, raised = false).progress, SETTLED_PROGRESS_EPS)
    }

    @Test
    fun withMotionOffTheToggleIsFlatAndDrawsNoPressFrame() {
        animatorScale.set("0")
        show()
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(PRESS_FRAME_MS)
        compose.awaitDraw()
        val bounds = toggle().boundsPx()

        toggle().pressAndHold()
        compose.settlePress()

        assertTrue("a press frame was drawn: ${recorder.inside(bounds)}", recorder.inside(bounds).isEmpty())
    }

    private companion object {
        const val PHOTO_EDGE = 4

        /** The spring settles to within PressGrowth.SETTLE_THRESHOLD (1 %) of its target. */
        const val SETTLED_PROGRESS_EPS = 0.02f
    }
}
