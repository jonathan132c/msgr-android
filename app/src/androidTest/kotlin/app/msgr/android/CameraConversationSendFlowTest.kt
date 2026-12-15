package app.msgr.android

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.core.content.Content
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import kotlinx.coroutines.flow.first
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
 * MSGR-31.21-ANDROID AC1, end to end through MainActivity over the fake camera and [ShareRelay]: the composer's Camera
 * in Mara's conversation opens the shared camera; after a photo the review has no "Send to" sheet (absent, and the
 * capture area measurably ends where the Send bar starts), Send reads "Send", delivers ONE message to Mara only
 * through the production send (one upload, one `PUT /v1/messages/{mara}`, none to Dad) and returns to the
 * conversation, which shows the photo "· Sending" while the relay refuses that PUT and "· Sent" once the outbox's next
 * attempt is accepted (AC2's last clause); a failed upload leaves the review up with the error line, Send live again, nothing PUT and the capture
 * kept; Discard returns to the conversation. Every wait is on its effect's own node or request, bounded.
 */
@RunWith(AndroidJUnit4::class)
class CameraConversationSendFlowTest {
    private val mara = Peer()
    private val relay = ShareRelay(mara)
    private val camera = FakeCameraRule()
    private val compose = createAndroidComposeRule<MainActivity>()

    /** Mara's and Dad's chats exist before the chat list first reads msgr.db. */
    private val chats =
        object : ExternalResource() {
            override fun before() = runBlocking {
                val conversations = MsgrDb.get(targetContext()).conversations
                conversations.upsert(ConversationFixture.conversation().copy(peerAci = mara.aci))
                conversations.upsert(
                    ConversationFixture.conversation("dad").copy(peerAci = DAD_ACI, title = "Dad"),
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
        compose.openCameraFromConversation("mara")
        compose.awaitNode(described("Take photo"))
        compose.onNode(described("Take photo")).performClick()
        compose.awaitNode(hasTestTag(CameraTags.REVIEW_IMAGE))
    }

    /** Every message PUT the relay saw, as "PUT path": the proof of who was sent to. */
    private fun messagePuts(): List<String> = relay.bodies.map { it.first }.filter { "PUT /v1/messages/" in it }

    @Test
    fun theConversationReviewHasNoSheetAndItsCaptureEndsWhereTheSendBarStarts() {
        photoReview()
        // MSGR-11.261-ANDROID: the bar carries the loading line until the row resolves, so wait before measuring.
        awaitSendEnabled()

        listOf(CameraTags.SEND_SHEET, CameraTags.SEND_TITLE, CameraTags.SEND_SEARCH, CameraTags.SEND_LIST).forEach {
            // Presence, not layout: none of the sheet's parts is composed at all.
            compose.onAllNodes(hasTestTag(it)).assertCountEquals(0)
        }
        val bar = compose.onNodeWithTag(CameraTags.DIRECT_SEND_BAR).getBoundsInRoot()
        val capture = compose.onNodeWithTag(CameraTags.REVIEW_CAPTURE).getBoundsInRoot()
        val gap = abs(capture.bottom.value - bar.top.value)
        assertTrue("capture bottom ${capture.bottom} vs bar top ${bar.top}", gap <= 1f)
        assertEquals("the bar's height", CameraSendDimens.directBarHeight.value, bar.height.value, 1f)
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).assertIsEnabled().assertTextEquals("Send")
        compose.onAllNodes(hasTestTag(CameraTags.SEND_LOADING)).assertCountEquals(0)
        compose.onAllNodes(hasTestTag(CameraTags.SEND_CHAT_GONE)).assertCountEquals(0)
        assertEquals("nothing sent yet", emptyList<String>(), messagePuts())
    }

    /** Mara's stored photo message (the one outgoing row with an attachment), or null before it is stored. */
    private fun storedPhoto(): MessageRow? = runBlocking {
        MsgrDb.get(targetContext()).messages.observeMessages("mara", MESSAGE_LIMIT).first()
            .firstOrNull { it.attachments.isNotEmpty() }
    }

    /** Message [id]'s row in the conversation showing the outgoing meta line "HH:mm · [status]". */
    private fun photoRow(
        id: String,
        status: String,
    ): SemanticsMatcher = hasTestTag(ConversationTags.message(id)) and
        hasAnyDescendant(hasTextMatching(Regex("""\d\d:\d\d · $status""")))

    /** Waits (bounded) until Send is enabled: the conversation's row has been read from msgr.db. */
    private fun awaitSendEnabled() = compose.waitUntil(ASYNC_TIMEOUT_MS) {
        compose.onAllNodes(hasTestTag(CameraTags.SEND_BUTTON) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun aConversationDeletedWhileTheReviewIsOpenSaysSoAndSendStaysDisabled() {
        photoReview()
        awaitSendEnabled()
        compose.onAllNodes(hasTestTag(CameraTags.SEND_CHAT_GONE)).assertCountEquals(0)

        // Any deleter (the expiry job, a linked device) reaches the bar through this same version-to-null emission.
        runBlocking { MsgrDb.get(targetContext()).conversations.delete("mara") }

        compose.awaitNode(hasTestTag(CameraTags.SEND_CHAT_GONE) and hasText("This chat is no longer available"))
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).assertIsNotEnabled().performClick()
        assertEquals("a tap on the disabled Send", emptyList<String>(), messagePuts())
        compose.onNodeWithTag(CameraTags.REVIEW).assertExists()
        assertEquals("the capture is kept", 1, captureFiles().size)
        compose.onAllNodes(hasTestTag(CameraTags.SEND_LOADING)).assertCountEquals(0)
    }

    @Test
    fun sendDeliversOneMessageToMaraOnlyAndReturnsToTheConversation() {
        // The relay refuses the message PUT at first, so the conversation can be seen with the message on its way.
        relay.failMessagePut = true
        photoReview()
        compose.onNodeWithTag(CameraTags.MESSAGE_FIELD).performTextInput(CAPTION)
        // The outbox's PUT takes the protocol lock the launch's pre-key pool generation holds (past 10 s on the
        // emulator): settle it first, so the wait below measures the send.
        relay.mailbox.awaitSharePreKeyRefresh()
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).performClick()

        // Read on the main thread while the send navigates away (see awaitNodeOnMain).
        compose.awaitNodeOnMain(hasTestTag(ConversationTags.LIST))
        compose.awaitNoNodeOnMain(hasTestTag(CameraTags.REVIEW))
        // An attempt reached the relay and was refused: the stored row is Sending and the conversation shows it so.
        compose.waitUntil(ASYNC_TIMEOUT_MS) { messagePuts().isNotEmpty() }
        val sending = checkNotNull(storedPhoto()) { "no photo row stored for Mara" }
        assertEquals("the stored row after a refused attempt", MessageStatus.Sending, sending.status)
        compose.awaitNode(photoRow(sending.id, "Sending"))

        // The relay accepts the outbox's next attempt (at most 8 s later on its schedule): the same row reads Sent.
        relay.failMessagePut = false
        compose.waitUntil(RETRY_TIMEOUT_MS) { relay.submitted.isNotEmpty() }
        compose.awaitNode(photoRow(sending.id, "Sent"))
        compose.waitUntil(ASYNC_TIMEOUT_MS) { relay.opened().any { it is Content.Attachment } }
        val message = relay.opened().filterIsInstance<Content.Attachment>().single()
        assertEquals("the caption the peer reads", CAPTION, message.body)
        assertEquals("one message accepted", 1, relay.submitted.size)
        assertEquals("every message PUT went to Mara", setOf("PUT /v1/messages/${mara.aci}"), messagePuts().toSet())
        assertEquals("objects uploaded", 1, relay.blobs.size)
        val pointer = message.attachments.single()
        assertTrue("the blob the pointer names was uploaded", relay.blobs.containsKey(pointer.attachmentId))
        // The conversation, not the chat list: its header names Mara and no chat row is composed.
        compose.awaitNode(hasText("Mara Okafor"))
        compose.onAllNodes(chatRow("mara")).assertCountEquals(0)
    }

    @Test
    fun aFailedUploadKeepsTheReviewWithItsErrorAndPutsNothing() {
        relay.failUploadUrl = true
        photoReview()
        compose.awaitNode(hasTestTag(CameraTags.SEND_BUTTON))

        compose.onNodeWithTag(CameraTags.SEND_BUTTON).performClick()

        compose.awaitNode(hasTestTag(CameraTags.SEND_ERROR))
        compose.onNodeWithTag(CameraTags.REVIEW).assertExists()
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).assertIsEnabled().assertTextEquals("Send")
        assertEquals("no message went", emptyList<String>(), messagePuts())
        assertEquals("the capture is kept", 1, captureFiles().size)
    }

    @Test
    fun discardLeavesTheCameraForTheConversationAndDeletesTheCapture() {
        photoReview()

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.awaitNode(hasText("Discard photo?"))
        compose.onNode(hasText("Discard")).performClick()

        compose.awaitNode(hasTestTag(ConversationTags.LIST))
        compose.awaitNoNode(hasTestTag(CameraTags.SCREEN))
        compose.waitUntil(ASYNC_TIMEOUT_MS) { captureFiles().isEmpty() }
        assertEquals("nothing was sent", emptyList<String>(), messagePuts())
    }

    private companion object {
        const val CAPTION = "Lunch at Rosa’s"
        const val DAD_ACI = "00000000-0000-4000-8000-0000000000d4"
        const val MESSAGE_LIMIT = 50

        /** Long enough for the outbox's next attempt (its widest early gap is 8 s) plus the send itself. */
        const val RETRY_TIMEOUT_MS = 20_000L
    }
}
