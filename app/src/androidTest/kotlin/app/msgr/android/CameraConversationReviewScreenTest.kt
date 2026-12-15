package app.msgr.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraReviewScreen
import app.msgr.android.ui.camera.CameraSendProblem
import app.msgr.android.ui.camera.CameraSendState
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.camera.DirectSend
import app.msgr.android.ui.camera.ReviewPhoto
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.camera.CaptureSendPlan
import app.msgr.core.chatlist.ConversationRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * MSGR-31.21-ANDROID AC1 and AC2 over the stateless review screen in conversation mode (`direct` set): no "Send to"
 * sheet — absent, and a MEASURED layout change (the capture area ends where the bar starts, the options row sits 12dp
 * above it, the bar is the derived height) — a Send button that reads "Send" and stays on the raised fill, disabled,
 * until the conversation row resolved; a tap hands the plan for that one chat only, with the View once and HD toggles
 * as tapped; a clip has HD but no View once; a send under way, a failed one and an unreadable msgr.db each have their
 * own state. The route's real send is CameraConversationSendFlowTest's.
 */
@RunWith(AndroidJUnit4::class)
class CameraConversationReviewScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val mara = ConversationRow("mara", peerAci = "aci-mara", title = "Mara Okafor", lastMessageAt = 3)
    private val state = CameraSendState()
    private val sends = mutableListOf<Pair<CaptureSendPlan, String?>>()
    private var retries = 0
    private var direct by mutableStateOf(DirectSend(row = null))

    private fun show(photo: ReviewPhoto = ReviewPhoto.Shown(ImageBitmap(PHOTO_EDGE, PHOTO_EDGE))) {
        compose.setContent {
            MsgrTheme {
                CameraReviewScreen(
                    photo = photo,
                    targets = null,
                    state = state,
                    onRetake = {},
                    onSend = { plan, caption -> sends += plan to caption },
                    direct = direct,
                )
            }
        }
    }

    @Test
    fun thereIsNoSendToSheetAndTheCaptureEndsWhereTheBarStartsWithTheOptionsRowTwelveDpAboveIt() {
        direct = DirectSend(mara)
        show()

        listOf(
            CameraTags.SEND_SHEET,
            CameraTags.SEND_TITLE,
            CameraTags.SEND_SEARCH,
            CameraTags.SEND_LIST,
            CameraTags.SEND_LOADING,
            CameraTags.SEND_CHAT_GONE,
        ).forEach {
            compose.onAllNodes(hasTestTag(it)).assertCountEquals(0)
        }
        val bar = compose.onNodeWithTag(CameraTags.DIRECT_SEND_BAR).getBoundsInRoot()
        val capture = compose.onNodeWithTag(CameraTags.REVIEW_CAPTURE).getBoundsInRoot()
        val field = compose.onNodeWithTag(CameraTags.MESSAGE_FIELD).getBoundsInRoot()
        assertNear("capture bottom against the bar's top", bar.top.value, capture.bottom.value)
        assertNear("the bar's height", CameraSendDimens.directBarHeight.value, bar.height.value)
        assertTrue("the bar is not the 330dp sheet: ${bar.height}", bar.height < CameraSendDimens.sheetHeight)
        val aboveBar = bar.top.value - CameraSendDimens.optionsAboveSheet.value
        assertNear("options row above the bar", aboveBar, field.bottom.value)
        compose.onNodeWithTag(CameraTags.VIEW_ONCE).assertWidthIsAtLeast(44.dp).assertHeightIsAtLeast(44.dp)
        compose.onNodeWithTag(CameraTags.HD).assertWidthIsAtLeast(44.dp).assertHeightIsAtLeast(44.dp)
    }

    @Test
    fun sendReadsSendAndStaysDisabledUntilTheConversationResolvesThenSendsToThatChatOnly() {
        show()
        val send = compose.onNodeWithTag(CameraTags.SEND_BUTTON)

        send.assertIsNotEnabled().assertTextEquals("Send")
        send.performClick()
        assertEquals("sends before the row resolved", 0, sends.size)

        direct = DirectSend(mara)
        compose.waitForIdle()
        send.assertIsEnabled().assertTextEquals("Send")
        send.performClick()
        assertEquals("sends after one tap", 1, sends.size)
        val plan = sends.single().first
        assertEquals("the plan's chats", listOf("mara"), plan.chats.map { it.id })
        assertTrue("no story, no contact: $plan", !plan.story && plan.contacts.isEmpty())
        send.performClick()
        assertEquals("a second tap while sending", 1, sends.size)
    }

    @Test
    fun viewOnceAndHdAreTheirOwnTogglesAndTravelInThePlanTogether() {
        direct = DirectSend(mara)
        show()

        compose.onNodeWithTag(CameraTags.VIEW_ONCE).performClick()
        compose.onNodeWithTag(CameraTags.HD).performClick()
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).performClick()

        val plan = sends.single().first
        assertTrue("view once and HD both on: $plan", plan.viewOnce && plan.hd && !plan.story)
        assertEquals("the plan's chats", listOf("mara"), plan.chats.map { it.id })
    }

    @Test
    fun aClipOffersHdButNoViewOnce() {
        direct = DirectSend(mara)
        show(ReviewPhoto.Video)

        compose.onAllNodes(hasTestTag(CameraTags.VIEW_ONCE)).assertCountEquals(0)
        compose.onNodeWithTag(CameraTags.HD).assertExists()
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).assertTextEquals("Send")
    }

    @Test
    fun theCaptionTypedGoesWithTheSend() {
        direct = DirectSend(mara)
        show()

        compose.onNodeWithTag(CameraTags.MESSAGE_FIELD).performTextInput("  hello  ")
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).performClick()

        assertEquals("the caption sent", "hello", sends.single().second)
    }

    @Test
    fun aSendUnderWayShowsSendingWithTheRingAndAFailedOneShowsItsErrorWithSendLiveAgain() {
        direct = DirectSend(mara)
        show()
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(CameraTags.SEND_BUTTON).assertTextEquals("Sending…").assertIsNotEnabled()
        compose.onNodeWithTag(CameraTags.SEND_PROGRESS).assertExists()

        state.failed(CameraSendProblem.Failed)
        compose.waitForIdle()

        compose.onNodeWithTag(CameraTags.SEND_ERROR).assertExists()
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).assertTextEquals("Send").assertIsEnabled()
        compose.onAllNodes(hasTestTag(CameraTags.SEND_PROGRESS)).assertCountEquals(0)
    }

    @Test
    fun anUnreadableDatabaseShowsTheLoadFailureWithATryAgainAndSendStaysDisabled() {
        direct = DirectSend(row = null, failed = true, onRetry = { retries++ })
        show()

        compose.onNodeWithTag(CameraTags.SEND_LOAD_FAILED).assertExists()
        compose.onAllNodes(hasTestTag(CameraTags.SEND_LOADING)).assertCountEquals(0)
        compose.onAllNodes(hasTestTag(CameraTags.SEND_CHAT_GONE)).assertCountEquals(0)
        compose.onNodeWithTag(CameraTags.SEND_LOAD_RETRY).assertHeightIsAtLeast(44.dp).performClick()
        assertEquals("Try again", 1, retries)
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).assertIsNotEnabled()
    }

    @Test
    fun whileTheConversationIsReadTheBarSaysLoadingAndSendStaysDisabled() {
        show()

        compose.onNodeWithTag(CameraTags.SEND_LOADING).assertTextEquals("Loading your chats…")
        compose.onAllNodes(hasTestTag(CameraTags.SEND_CHAT_GONE)).assertCountEquals(0)
        compose.onAllNodes(hasTestTag(CameraTags.SEND_LOAD_FAILED)).assertCountEquals(0)
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).assertIsNotEnabled().assertTextEquals("Send")
        // Measured, apart from the node's presence: the line is inside the bar, which grew, and the capture follows it.
        val loading = compose.onNodeWithTag(CameraTags.DIRECT_SEND_BAR).getBoundsInRoot()
        val capture = compose.onNodeWithTag(CameraTags.REVIEW_CAPTURE).getBoundsInRoot()
        assertNear("capture bottom against the bar's top", loading.top.value, capture.bottom.value)
        assertTrue(
            "the bar grew for the line: ${loading.height} vs ${CameraSendDimens.directBarHeight}",
            loading.height > CameraSendDimens.directBarHeight,
        )

        direct = DirectSend(mara)
        compose.waitForIdle()

        compose.onAllNodes(hasTestTag(CameraTags.SEND_LOADING)).assertCountEquals(0)
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).assertIsEnabled().assertTextEquals("Send")
        val resolved = compose.onNodeWithTag(CameraTags.DIRECT_SEND_BAR).getBoundsInRoot()
        assertNear("the resolved bar's height", CameraSendDimens.directBarHeight.value, resolved.height.value)
    }

    @Test
    fun aConversationThatIsGoneSaysSoWithNoTryAgainAndSendStaysDisabled() {
        direct = DirectSend(row = null, gone = true)
        show()

        val gone = compose.onNodeWithTag(CameraTags.SEND_CHAT_GONE)
        gone.assertTextEquals("This chat is no longer available")
        gone.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        listOf(CameraTags.SEND_LOADING, CameraTags.SEND_LOAD_FAILED, CameraTags.SEND_LOAD_RETRY).forEach {
            compose.onAllNodes(hasTestTag(it)).assertCountEquals(0)
        }
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).assertIsNotEnabled()
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).performClick()
        assertEquals("sends after a tap on Send for a chat that is gone", 0, sends.size)
        // Measured, apart from presence: the line sits inside the bar above Send, the bar grew, the capture follows it.
        val bar = compose.onNodeWithTag(CameraTags.DIRECT_SEND_BAR).getBoundsInRoot()
        val line = gone.getBoundsInRoot()
        val send = compose.onNodeWithTag(CameraTags.SEND_BUTTON).getBoundsInRoot()
        val capture = compose.onNodeWithTag(CameraTags.REVIEW_CAPTURE).getBoundsInRoot()
        assertNear("capture bottom against the bar's top", bar.top.value, capture.bottom.value)
        assertTrue("the line is inside the bar: line $line, bar $bar", line.top >= bar.top && line.bottom <= bar.bottom)
        assertTrue("the line is above Send: line $line, Send $send", line.bottom <= send.top)
        assertTrue(
            "the bar grew for the line: ${bar.height} vs ${CameraSendDimens.directBarHeight}",
            bar.height > CameraSendDimens.directBarHeight,
        )
    }

    private fun assertNear(
        what: String,
        expected: Float,
        actual: Float,
    ) = assertTrue("$what: expected $expected, was $actual", abs(expected - actual) <= TOLERANCE_DP)

    private companion object {
        const val PHOTO_EDGE = 16
        const val TOLERANCE_DP = 1f
    }
}
