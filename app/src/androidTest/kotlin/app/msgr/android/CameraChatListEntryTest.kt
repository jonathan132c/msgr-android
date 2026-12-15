package app.msgr.android

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.theme.CameraSendDimens
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * MSGR-31.21-ANDROID AC3: the chat list's Camera, now opened through the one camera route with its `chats` destination,
 * still shows the full "Send to" sheet in its review and a send still returns to the chat list. A regression pin: it
 * uses only tags that existed before this ticket, so it runs green on the base as well as after the change. Presence
 * of the sheet's parts and the measured 330dp (the capture ends where it starts) are separate checks; nothing of the
 * conversation mode (the Send bar) is drawn.
 */
@RunWith(AndroidJUnit4::class)
class CameraChatListEntryTest {
    private val mara = Peer()
    private val relay = ShareRelay(mara)
    private val camera = FakeCameraRule()
    private val compose = createAndroidComposeRule<MainActivity>()

    private val chats =
        object : ExternalResource() {
            override fun before() = runBlocking {
                MsgrDb.get(targetContext()).conversations.upsert(
                    ConversationFixture.conversation().copy(peerAci = mara.aci),
                )
            }
        }

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(relay.mailbox)
            .around(FreshSettingsRule())
            .around(FreshAttachmentsRule())
            .around(camera)
            .around(chats)
            .around(compose)

    private fun photoReview() {
        compose.openCameraFromChatList()
        compose.awaitNode(described("Take photo"))
        compose.onNode(described("Take photo")).performClick()
        compose.awaitNode(hasTestTag(CameraTags.REVIEW_IMAGE))
    }

    @Test
    fun theReviewShowsTheFullSendToSheetAndNoConversationBar() {
        photoReview()

        listOf(CameraTags.SEND_SHEET, CameraTags.SEND_TITLE, CameraTags.SEND_SEARCH, CameraTags.SEND_LIST).forEach {
            compose.onNodeWithTag(it).assertExists()
        }
        compose.onNodeWithTag(CameraTags.SEND_TITLE).assertTextEquals("Send to")
        val sheet = compose.onNodeWithTag(CameraTags.SEND_SHEET).getBoundsInRoot()
        val capture = compose.onNodeWithTag(CameraTags.REVIEW_CAPTURE).getBoundsInRoot()
        assertEquals("the sheet's height", CameraSendDimens.sheetHeight.value, sheet.height.value, 1f)
        val gap = abs(capture.bottom.value - sheet.top.value)
        assertTrue("capture bottom ${capture.bottom} vs sheet top ${sheet.top}", gap <= 1f)
        compose.onAllNodes(hasTestTag(CameraTags.DIRECT_SEND_BAR)).assertCountEquals(0)
    }

    @Test
    fun sendAsksWhoUntilAChatIsPickedThenSendsToItAndReturnsToTheChatList() {
        photoReview()
        val send = compose.onNodeWithTag(CameraTags.SEND_BUTTON)
        send.assertIsNotEnabled().assertTextEquals("Choose who to send to")

        compose.awaitNode(hasTestTag(CameraTags.sendRow("chat:mara")))
        compose.onNodeWithTag(CameraTags.sendRow("chat:mara")).performClick()
        send.assertIsEnabled().assertTextEquals("Send to 1")
        // The send's per-peer fan-out and the outbox PUT take the protocol lock the launch's pre-key pool generation
        // holds, measured past the 10 s bound on the emulator. Settle that first, so the waits below measure the send.
        relay.mailbox.awaitSharePreKeyRefresh()
        // The send's enqueue takes PreKeySync.mutex, which the launch's pre-key pool generation holds; on a loaded
        // emulator that outlasted the 10 s wait below (MSGR-11.261-ANDROID gate: prekey_refresh_failed after teardown).
        relay.mailbox.awaitSharePreKeyRefresh()
        send.performClick()

        // Read on the main thread: a test-thread read overlapping the navigation's draws tripped Compose's
        // SnapshotStateObserver thread check here.
        compose.awaitNodeOnMain(heading("Chats"))
        compose.awaitNoNodeOnMain(hasTestTag(CameraTags.REVIEW))
        compose.waitUntil(ASYNC_TIMEOUT_MS) { relay.submitted.size == 1 }
        assertEquals("one message, to Mara", 1, relay.submitted.size)
    }
}
