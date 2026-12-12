package app.msgr.android

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraReviewScreen
import app.msgr.android.ui.camera.CameraSendState
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.camera.ReviewPhoto
import app.msgr.android.ui.theme.LocalPressProbe
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.camera.SendSheetRules
import app.msgr.core.chatlist.ConversationRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-31.7-ANDROID review round 1 (the MSGR-11.251 defect on the HD toggle): the HD pill's press fill takes the
 * toggle's `enabled`, so while a send runs it is drawn at rest and never grows under a tap its switch ignores. Read from
 * the press probe's drawn geometry (the 1dp growth lies outside the node's bounds), over the production review screen,
 * with the real animator scale pinned so the pressFill branch is the one under test.
 */
@RunWith(AndroidJUnit4::class)
class CameraHdPressTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val animatorScale = AnimatorScaleRule()

    private val rows = listOf(ConversationRow("mara", peerAci = "aci-mara", title = "Mara Okafor", lastMessageAt = 3))
    private val targets = SendSheetRules.targets(rows, emptyList(), "aci-self")
    private val state = CameraSendState()
    private val recorder = PressRecorder()

    private fun show() {
        compose.setContent {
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

    private fun hd(): SemanticsNodeInteraction = compose.onNodeWithTag(CameraTags.HD)

    @Test
    fun aDisabledHdToggleNeverGrowsWhileASendRuns() {
        animatorScale.set("1")
        show()
        compose.onNodeWithTag(CameraTags.SEND_LIST).performScrollToNode(hasTestTag(CameraTags.sendRow("chat:mara")))
        compose.onNodeWithTag(CameraTags.sendRow("chat:mara")).performClick()
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).performClick()
        assertTrue("sending", state.sending)
        hd().assertIsNotEnabled()
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(PRESS_FRAME_MS)
        compose.awaitDraw()
        val bounds = hd().boundsPx()
        // Precondition: the pill is drawn by pressFill (at rest), so the flat motion-off fill cannot pass this vacuously.
        val rest = recorder.last(bounds, raised = false)
        assertEquals("the disabled pill's rest progress", 0f, rest.progress, PRESS_EPS)
        assertGrownBy("the rest shape", ownBox(bounds), rest.drawn, 0f)

        hd().pressAndHold()
        compose.settlePress()

        val surface = recorder.inside(bounds, raised = false)
        assertTrue("a disabled HD pill's fill grew: $surface", surface.all { it.progress == 0f })
        assertGrownBy("the held disabled pill", ownBox(bounds), recorder.last(bounds, raised = false).drawn, 0f)
        assertEquals("the pill's bounds moved", bounds, hd().boundsPx())

        hd().releasePress()
        compose.settlePress()
        assertEquals("hd flipped while sending", false, state.hd)
    }

    private companion object {
        const val PHOTO_EDGE = 4
    }
}
