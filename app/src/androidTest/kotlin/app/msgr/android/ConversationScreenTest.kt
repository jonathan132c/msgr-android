package app.msgr.android

import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MessageDao
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.conversation.PinnedBanner
import app.msgr.android.ui.conversation.VoicePlayback
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.conversation.VoiceSpeed
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.StoredAttachment
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.time.ZoneOffset

/** The width of the narrow-phone layout (the Nexus One's 320dp) the composer is checked at. */
private const val NARROW_DP = 320

/**
 * The conversation screen (MSGR-3.6-ANDROID AC4) rendered from a seeded state matching the Conversation artboard:
 * every node the criterion names, and a Send button of at least 44dp once the field has text. Times are formatted
 * in UTC so "14:02" does not depend on the device's zone.
 */
@RunWith(AndroidJUnit4::class)
class ConversationScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val self = "00000000-0000-4000-8000-0000000000a1"
    private val replies = mutableListOf<String>()
    private val retries = mutableListOf<String>()
    private val sent = mutableListOf<String>()
    private val calls = mutableListOf<Boolean>()
    private var cameraTaps = 0

    private fun seeded(messages: List<MessageRow> = ConversationFixture.messages("mara", self)) = ConversationUiState(
        title = "Mara Okafor",
        selfAci = self,
        verified = true,
        timerSeconds = ConversationFixture.WEEK_SECONDS,
        pinned = PinnedBanner("Meet at the east entrance, 6 pm", position = 1, count = 3),
        messages = messages,
        peerTyping = true,
    )

    /** The screen with a real, test-held composer state, so typing and replying behave as in the app. */
    private fun show(state: ConversationUiState = seeded()) {
        compose.setContent {
            var composer by remember { mutableStateOf(ComposerState()) }
            val actions =
                object : ConversationActions {
                    override fun onBack() = Unit

                    override fun onComposerChange(text: String) {
                        composer = composer.copy(text = text)
                    }

                    override fun onSend() {
                        sent += composer.text
                        composer = ComposerState()
                    }

                    override fun onReply(message: MessageRow) {
                        replies += message.id
                        composer = composer.copy(replyTo = message)
                    }

                    override fun onCancelReply() {
                        composer = composer.copy(replyTo = null)
                    }

                    override fun onRetry(message: MessageRow) {
                        retries += message.id
                    }

                    override fun onStartCall(video: Boolean) {
                        calls += video
                    }

                    override fun onOpenCamera() {
                        cameraTaps++
                    }
                }
            MsgrTheme { ConversationScreen(state, composer, actions, ConversationFormat(ZoneOffset.UTC)) }
        }
    }

    /** MSGR-31.21-ANDROID: the composer's Camera is a 44dp control that opens the shared camera, only with no draft. */
    @Test
    fun theComposerCameraIsFortyFourDpOpensTheCameraAndGivesWayToSendWhileADraftIsTyped() {
        show()
        val camera = compose.onNodeWithTag(ConversationTags.CAMERA)

        camera.assertIsDisplayed().assertIsEnabled().assertWidthIsAtLeast(44.dp).assertHeightIsAtLeast(44.dp)
        compose.onNodeWithContentDescription("Camera").assertIsDisplayed()
        camera.performClick()
        assertEquals("camera taps", 1, cameraTaps)

        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).performTextInput("See you there")
        compose.onAllNodes(hasTestTag(ConversationTags.CAMERA)).assertCountEquals(0)
        compose.onNodeWithContentDescription("Send").assertIsDisplayed()

        compose.onNodeWithContentDescription("Send").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(ConversationTags.CAMERA).assertIsDisplayed()
    }

    @Test
    fun theComposerCameraIsDisabledWhileRecordingAndHiddenWhileAMessageIsBeingEdited() {
        val actions =
            object : ConversationActions {
                override fun onBack() = Unit

                override fun onComposerChange(text: String) = Unit

                override fun onSend() = Unit

                override fun onReply(message: MessageRow) = Unit

                override fun onCancelReply() = Unit

                override fun onRetry(message: MessageRow) = Unit

                override fun onOpenCamera() {
                    cameraTaps++
                }
            }
        var composer by mutableStateOf(ComposerState(recording = true))
        compose.setContent {
            MsgrTheme { ConversationScreen(seeded(), composer, actions, ConversationFormat(ZoneOffset.UTC)) }
        }

        compose.onNodeWithTag(ConversationTags.CAMERA).assertIsNotEnabled().performClick()
        assertEquals("a disabled camera never opens", 0, cameraTaps)

        composer = ComposerState(editing = ConversationFixture.messages("mara", self).first())
        compose.waitForIdle()
        compose.onAllNodes(hasTestTag(ConversationTags.CAMERA)).assertCountEquals(0)
    }

    /** A 320dp-wide composer keeps a positive field width beside attach, camera and the mic (no control overlaps). */
    @Test
    fun aNarrowComposerKeepsTheFieldBesideAttachCameraAndTheMic() {
        compose.setContent {
            MsgrTheme {
                Box(Modifier.width(NARROW_DP.dp)) {
                    ConversationScreen(
                        seeded(),
                        ComposerState(),
                        object : ConversationActions {
                            override fun onBack() = Unit

                            override fun onComposerChange(text: String) = Unit

                            override fun onSend() = Unit

                            override fun onReply(message: MessageRow) = Unit

                            override fun onCancelReply() = Unit

                            override fun onRetry(message: MessageRow) = Unit
                        },
                        ConversationFormat(ZoneOffset.UTC),
                    )
                }
            }
        }

        val attach = compose.onNodeWithContentDescription("Add attachment").getBoundsInRoot()
        val field = compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).getBoundsInRoot()
        val camera = compose.onNodeWithTag(ConversationTags.CAMERA).getBoundsInRoot()
        val mic = compose.onNodeWithContentDescription("Record voice message").getBoundsInRoot()
        assertTrue("the field has width: ${field.width}", field.width > 0.dp)
        assertTrue("attach ends before the field", attach.right <= field.left)
        assertTrue("the field ends before the camera", field.right <= camera.left)
        assertTrue("the camera ends before the mic", camera.right <= mic.left)
    }

    @Test
    fun theSeededArtboardShowsEveryNamedNodeAndAFortyFourDpSendButton() {
        show()

        compose.onNode(heading("Mara Okafor")).assertIsDisplayed()
        compose.onNodeWithText("Disappears after 1 week").assertIsDisplayed()
        compose.onNodeWithText("1 of 3", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Pinned: Meet at the east entrance, 6 pm").assertExists()
        // Older messages are lazily composed above the newest-first viewport.
        compose.onNodeWithTag(ConversationTags.LIST).performScrollToNode(hasText("You set disappearing messages to 1 week"))
        compose.onNodeWithText("You set disappearing messages to 1 week").assertIsDisplayed()
        compose.onNodeWithTag(ConversationTags.LIST).performScrollToNode(hasText("Edited · 14:02 · Read"))
        compose.onNodeWithText("Edited · 14:02 · Read").assertIsDisplayed()
        compose.onNodeWithTag(ConversationTags.LIST).performScrollToNode(hasText("Mara is typing"))
        compose.onNodeWithText("Mara is typing").assertIsDisplayed()
        compose.onNodeWithText("Message").assertIsDisplayed()
        compose.onNodeWithContentDescription("Verified").assertIsDisplayed()
        listOf("Back to chats", "Add attachment", "Record voice message").forEach {
            compose.onNodeWithContentDescription(it).assertIsDisplayed()
        }
        // MSGR-5.4-ANDROID: both composer controls are live now.
        compose.onNodeWithContentDescription("Add attachment").assertIsEnabled()
        compose.onNodeWithContentDescription("Record voice message").assertIsEnabled()
        // MSGR-8.2-ANDROID: the header's call buttons start calls now, 44dp each.
        listOf("Video call", "Voice call").forEach {
            compose
                .onNodeWithContentDescription(it)
                .assertIsEnabled()
                .assertWidthIsAtLeast(44.dp)
                .assertHeightIsAtLeast(44.dp)
        }
        compose.onNodeWithContentDescription("Video call").performClick()
        compose.onNodeWithContentDescription("Voice call").performClick()
        assertEquals("calls started (video?)", listOf(true, false), calls)

        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).performTextInput("See you there")

        compose
            .onNodeWithContentDescription("Send")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(44.dp)
            .assertHeightIsAtLeast(44.dp)
            .performClick()
        compose.waitForIdle()
        assertEquals("sent texts", listOf("See you there"), sent)
        compose.onNodeWithContentDescription("Record voice message").assertIsDisplayed()
    }

    /** MSGR-8.2-ANDROID: a request, blocked or safety-number-gated chat cannot start a call from its header. */
    @Test
    fun callButtonsAreDisabledWhenCallsAreNotAllowed() {
        show(seeded().copy(callsEnabled = false))

        listOf("Video call", "Voice call").forEach { compose.onNodeWithContentDescription(it).assertIsNotEnabled() }
    }

    /** MSGR-2.6-ANDROID AC4: an unverified contact's header has no check; the verified seed above proves it can. */
    @Test
    fun anUnverifiedContactHasNoCheckBadgeInTheHeader() {
        show(seeded().copy(verified = false))

        compose.onNode(heading("Mara Okafor")).assertIsDisplayed()
        compose.onNodeWithContentDescription("Verified").assertDoesNotExist()
    }

    /** MSGR-2.6-ANDROID AC3: while the safety number changed unaccepted, the composer gives way to the accept gate. */
    @Test
    fun aChangedSafetyNumberReplacesTheComposerWithTheAcceptGate() {
        val notice =
            MessageRow(
                id = "notice",
                conversationId = "mara",
                senderAci = ConversationFixture.MARA_ACI,
                sentAt = ConversationFixture.at(14, 7),
                kind = MessageKind.SafetyNumberChange,
            )
        show(seeded(ConversationFixture.messages("mara", self) + notice).copy(verified = false, safetyNumberChanged = true))

        // Once as the notice row, once on the gate.
        compose
            .onAllNodesWithText("Your safety number with Mara Okafor has changed", useUnmergedTree = true)
            .assertCountEquals(2)
        compose.onNodeWithTag(ConversationTags.safetyNumberNotice("notice"), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(ConversationTags.ACCEPT_SAFETY_NUMBER).assertIsDisplayed().assertHeightIsAtLeast(44.dp)
        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).assertDoesNotExist()
        compose.onNodeWithContentDescription("Send").assertDoesNotExist()
    }

    @Test
    fun aVoiceNoteAndASentViewOncePhotoRenderTheirRows() {
        show()

        compose.onNodeWithText("0:42 · 1x").assertExists()
        compose.onNodeWithText("View-once photo · sent").assertExists()
        // The fixture's voice note has no stored audio, so there is nothing to play yet — and it says so
        // (MSGR-11.22-ANDROID; VoiceAccessibilityTest covers the Failed state and the spoken duration).
        compose.onNodeWithContentDescription("Play voice message").assertIsNotEnabled()
        compose.onNode(hasStateDescription("Downloading")).assertExists()
    }

    @Test
    fun theSpeedLabelCyclesAndViewOnceRowsFollowTheirState() {
        var speed by mutableStateOf(VoiceSpeed.Normal)
        val viewed = viewOnceRow("viewed", AttachmentState.Viewed)
        val failed = viewOnceRow("failed", AttachmentState.Failed)
        val ready = viewOnceRow("ready", AttachmentState.Ready)
        val opened = mutableListOf<String>()
        val voice = ConversationFixture.messages("mara", self).single { it.id == "voice" }
        compose.setContent {
            val actions =
                object : ConversationActions {
                    override fun onBack() = Unit

                    override fun onComposerChange(text: String) = Unit

                    override fun onSend() = Unit

                    override fun onReply(message: MessageRow) = Unit

                    override fun onCancelReply() = Unit

                    override fun onRetry(message: MessageRow) = Unit

                    override fun onCycleSpeed() {
                        speed = speed.next()
                    }

                    override fun onOpenViewOnce(message: MessageRow) {
                        opened += message.id
                    }
                }
            val state =
                seeded(listOf(voice, viewed, failed, ready)).copy(voice = VoicePlayback(speed = speed), peerTyping = false)
            MsgrTheme { ConversationScreen(state, ComposerState(), actions, ConversationFormat(ZoneOffset.UTC)) }
        }

        compose.onNodeWithText("0:42 · 1x").assertIsDisplayed().assertHeightIsAtLeast(44.dp).performClick()
        compose.onNodeWithText("0:42 · 1.5x").assertIsDisplayed().performClick()
        compose.onNodeWithText("0:42 · 2x").assertIsDisplayed()
        compose.onNodeWithText("Photo viewed").assertIsDisplayed()
        compose.onNodeWithText("Couldn't open attachment").assertIsDisplayed()
        compose.onNodeWithText("View-once photo").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals("opened view-once rows", listOf("ready"), opened)
    }

    private fun viewOnceRow(
        id: String,
        state: AttachmentState,
    ): MessageRow = MessageRow(
        id = id,
        conversationId = "mara",
        senderAci = ConversationFixture.MARA_ACI,
        sentAt = ConversationFixture.at(14, 20 + id.length),
        status = MessageStatus.Read,
        kind = MessageKind.ViewOnce,
        attachments = listOf(StoredAttachment(0, viewOncePointer(id), state)),
    )

    /**
     * Review fix: the press survives the recomposition recording itself causes. The route builds its actions object
     * anew on every composition, as this test does, so a gesture keyed on it was cancelled once recording started and
     * neither release nor cancel ever ran.
     */
    @Test
    fun holdToRecordReleasesAfterTheRecompositionRecordingCauses() {
        val events = mutableListOf<String>()
        compose.setContent {
            var composer by remember { mutableStateOf(ComposerState()) }
            val actions =
                object : ConversationActions {
                    override fun onBack() = Unit

                    override fun onComposerChange(text: String) = Unit

                    override fun onSend() = Unit

                    override fun onReply(message: MessageRow) = Unit

                    override fun onCancelReply() = Unit

                    override fun onRetry(message: MessageRow) = Unit

                    override fun onVoiceStart() {
                        events += "start"
                        composer = composer.copy(recording = true)
                    }

                    override fun onVoiceRelease() {
                        events += "release"
                        composer = composer.copy(recording = false)
                    }

                    override fun onVoiceCancel() {
                        events += "cancel"
                        composer = composer.copy(recording = false)
                    }
                }
            val state = seeded(emptyList()).copy(peerTyping = false)
            MsgrTheme { ConversationScreen(state, composer, actions, ConversationFormat(ZoneOffset.UTC)) }
        }

        compose.onNodeWithContentDescription("Record voice message").performTouchInput { down(center) }
        compose.awaitNode(hasText("Recording · release to send"))
        compose.onNodeWithContentDescription("Record voice message").performTouchInput { up() }

        // Bounded wait on the second event itself; a timeout falls through to the assertion, which names what ran.
        runCatching { compose.waitUntil(ASYNC_TIMEOUT_MS) { events.size >= 2 } }
        assertEquals("voice events for one hold", listOf("start", "release"), events)
        compose.onNode(hasText("Recording · release to send")).assertDoesNotExist()
    }

    @Test
    fun swipingABubbleRightQuotesIt() {
        show()

        compose.onNodeWithTag(ConversationTags.message("call")).performTouchInput { swipeRight() }

        compose.waitForIdle()
        assertEquals("reply targets", listOf("call"), replies)
        compose.onNodeWithText("Replying to Mara Okafor").assertIsDisplayed()
        compose.onNodeWithContentDescription("Cancel reply").performClick()
        compose.onNode(hasText("Replying to Mara Okafor")).assertDoesNotExist()
    }

    /**
     * MSGR-11.18-ANDROID: only a text row can be replied to — a voice, view-once or Unsupported row has no text to quote,
     * so swiping it starts no reply.
     */
    @Test
    fun swipingAPlaceholderOrUnsupportedRowQuotesNothing() {
        val placeholders =
            ConversationFixture.messages("mara", self).filter {
                it.kind == MessageKind.Voice || it.kind == MessageKind.ViewOnce
            }
        val unsupported =
            MessageRow(
                id = "unsupported",
                conversationId = "mara",
                senderAci = ConversationFixture.MARA_ACI,
                sentAt = ConversationFixture.at(14, 20),
                status = MessageStatus.Delivered,
                kind = MessageKind.Unsupported,
            )
        show(seeded(messages = placeholders + unsupported))

        listOf("voice", "viewOnce", "unsupported").forEach {
            compose.onNodeWithTag(ConversationTags.message(it)).performTouchInput { swipeRight() }
        }

        compose.waitForIdle()
        assertEquals("reply targets", emptyList<String>(), replies)
        compose.onNode(hasText("Replying to", substring = true)).assertDoesNotExist()
    }

    /**
     * MSGR-11.18-ANDROID review nit: a full page arriving into an empty screen must not read as "oldest reached"
     * before the list has measured it (that loaded a second page on open). Only scrolling the oldest row into view
     * asks for older history.
     */
    @Test
    fun aPageArrivingOnOpenAsksForNoOlderHistoryUntilTheOldestRowIsScrolledTo() {
        val page =
            List(100) { i ->
                MessageRow(
                    id = "m$i",
                    conversationId = "mara",
                    senderAci = ConversationFixture.MARA_ACI,
                    sentAt = ConversationFixture.at(10, 0) + i * 60_000L,
                    body = "message $i",
                    status = MessageStatus.Delivered,
                )
            }
        var reachedOldest = 0
        var state by mutableStateOf(seeded(messages = emptyList()))
        compose.setContent {
            val actions =
                object : ConversationActions {
                    override fun onBack() = Unit

                    override fun onComposerChange(text: String) = Unit

                    override fun onSend() = Unit

                    override fun onReply(message: MessageRow) = Unit

                    override fun onCancelReply() = Unit

                    override fun onRetry(message: MessageRow) = Unit

                    override fun onReachedOldest() {
                        reachedOldest++
                    }
                }
            MsgrTheme { ConversationScreen(state, ComposerState(), actions, ConversationFormat(ZoneOffset.UTC)) }
        }
        compose.waitForIdle()

        state = seeded(messages = page)
        compose.waitForIdle()
        assertEquals("older-page requests on open", 0, reachedOldest)

        compose.onNodeWithTag(ConversationTags.LIST).performScrollToNode(hasText("message 0"))
        compose.waitUntil(timeoutMillis = 5_000) { reachedOldest == 1 }
    }

    @Test
    fun aFailedMessageSaysSoAndATapRetriesIt() {
        val failed =
            MessageRow(
                id = "failed",
                conversationId = "mara",
                senderAci = self,
                sentAt = ConversationFixture.at(14, 10),
                body = "This one did not go",
                status = MessageStatus.Failed,
            )
        show(seeded(messages = listOf(failed)))

        compose.onNodeWithText("Not sent · tap to retry").assertIsDisplayed().performClick()

        compose.waitForIdle()
        assertEquals("retried", listOf("failed"), retries)
    }
}

/**
 * The conversation destination over a real msgr.db on a registered device: opened from the chat list, it shows the
 * seeded conversation and holds FLAG_SECURE, which is released again on the way back to the chat list.
 */
@RunWith(AndroidJUnit4::class)
class ConversationRouteTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshMsgrDbRule())
            .around(FreshSettingsRule())
            .around(compose)

    private fun Activity.secure(): Boolean = (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0

    /**
     * The seeded row on a cold launch, in two named steps so a timeout says which one stalled (MSGR-11.62-ANDROID):
     * first the activity is up (the "Chats" heading), then the chat list's first msgr.db emission puts the row in the
     * tree. Each step waits the shared [ASYNC_TIMEOUT_MS] bound every launch test uses; no wider bound, because the one
     * recorded 10 s miss here has no proven cause (docs/evidence/msgr-2-11-android.md section 6,
     * docs/evidence/msgr-11-62-android.md). A repeat of that miss fails on the row step, naming the msgr.db emission.
     */
    private fun awaitSeededRow() {
        compose.awaitNode(heading("Chats"))
        compose.awaitNode(chatRow("mara"))
    }

    @Test
    fun openingTheSeededConversationShowsItUnderFlagSecure() {
        seedConversationFixture()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            awaitSeededRow()
            compose.onNode(chatRow("mara")).performClick()

            compose.awaitNode(hasTestTag(ConversationTags.ROOT))
            compose.awaitNode(hasText("Disappears after 1 week"))
            compose.awaitNode(hasText("Call me when you're free"))
            compose.onNode(heading("Mara Okafor")).assertIsDisplayed()
            compose.scrollListToNode(ConversationTags.LIST, hasText("You set disappearing messages to 1 week"))
            compose.onNode(hasText("You set disappearing messages to 1 week")).assertIsDisplayed()
            var secure = false
            scenario.onActivity { secure = it.secure() }
            assertEquals("conversation: FLAG_SECURE", true, secure)

            compose.onNode(hasContentDescription("Back to chats")).performClick()
            compose.awaitNode(chatRow("mara"))
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                var stillSecure = true
                scenario.onActivity { stillSecure = it.secure() }
                !stillSecure
            }
            compose.onNode(hasTestTag(ChatListTags.CONVERSATION)).assertDoesNotExist()
        }
    }

    /**
     * MSGR-3.10-ANDROID AC3 over the real msgr.db: a message stored into ANOTHER conversation bumps the same change
     * counter (so the open list re-emits an equal window) yet does not move the open conversation's scroll. A later
     * status change on the row being read is the signal that every earlier write has reached the screen.
     */
    @Test
    fun aMessageForAnotherConversationDoesNotMoveTheOpenOne() {
        seedConversationFixture()
        val sentinel = outgoing("sentinel", ConversationFixture.at(13, 51), "Sentinel row", MessageStatus.Sent)
        // Enough newer rows that the sentinel, near the oldest end, is far from the bottom.
        val newer = List(40) { i -> outgoing("n$i", ConversationFixture.at(15, i), "Newer row $i", MessageStatus.Read) }
        store { messages -> (newer + sentinel).forEach { messages.insertMessage(it, incoming = false) } }
        val other = ConversationFixture.conversation("other").copy(peerAci = OTHER_ACI, title = "Theo Lane")
        seedConversations(other)

        ActivityScenario.launch(MainActivity::class.java).use {
            awaitSeededRow()
            compose.onNode(chatRow("mara")).performClick()
            compose.awaitNode(hasText("Newer row 39"))
            compose.scrollListToNode(ConversationTags.LIST, hasText("Sentinel row"))
            compose.onNode(hasText("Sentinel row")).assertIsDisplayed()
            compose.onNode(hasText("Newer row 39")).assertDoesNotExist()

            val elsewhere =
                MessageRow(
                    id = "elsewhere",
                    conversationId = other.id,
                    senderAci = OTHER_ACI,
                    sentAt = ConversationFixture.at(16, 0),
                    body = "Message for another chat",
                    status = MessageStatus.Read,
                )
            store { messages -> messages.insertMessage(elsewhere, incoming = false) }
            store { messages -> messages.advanceStatus("sentinel", MessageStatus.Delivered) }
            compose.awaitNode(hasText("Delivered", substring = true))

            compose.onNode(hasText("Sentinel row")).assertIsDisplayed()
            compose.onNode(hasText("Newer row 39")).assertDoesNotExist()
            compose.onNode(hasText("Message for another chat")).assertDoesNotExist()
        }
    }

    private fun outgoing(
        id: String,
        sentAt: Long,
        body: String,
        status: MessageStatus,
    ) = MessageRow(
        id = id,
        conversationId = "mara",
        senderAci = SERVED_ACI,
        sentAt = sentAt,
        body = body,
        status = status,
    )

    /** Runs [block] on the app's own MessageDao, on the single-writer dispatcher, as production writes do. */
    private fun store(block: (MessageDao) -> Unit) = runBlocking {
        withContext(MsgrDb.dispatcher) { block(MsgrDb.get(targetContext()).messages) }
    }

    private companion object {
        const val OTHER_ACI = "00000000-0000-4000-8000-0000000000b1"
    }
}
