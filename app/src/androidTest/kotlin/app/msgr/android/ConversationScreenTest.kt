package app.msgr.android

import android.app.Activity
import android.view.WindowManager
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.time.ZoneOffset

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
                }
            MsgrTheme { ConversationScreen(state, composer, actions, ConversationFormat(ZoneOffset.UTC)) }
        }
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

    /** The state the auto-scroll tests push new values into, as the route's Flow would (MSGR-3.10-ANDROID). */
    private var live by mutableStateOf(seeded(emptyList()))

    /** [count] text rows from Mara, ids "[prefix]0".."[prefix]N", one minute apart from [startHour]:00. */
    private fun page(
        prefix: String,
        count: Int,
        startHour: Int,
    ): List<MessageRow> = List(count) { i ->
        MessageRow(
            id = "$prefix$i",
            conversationId = "mara",
            senderAci = ConversationFixture.MARA_ACI,
            sentAt = ConversationFixture.at(startHour, 0) + i * 60_000L,
            body = "$prefix message $i",
            status = MessageStatus.Delivered,
        )
    }

    /**
     * [live] on screen, scrolled far up to "m message 5", with a composer whose Send appends an outgoing row to [live]
     * the way the route's send surfaces through msgr.db's Flow.
     */
    private fun showLiveScrolledAway(peerTyping: Boolean) {
        live = seeded(messages = page("m", 60, startHour = 10)).copy(peerTyping = peerTyping)
        compose.setContent {
            var composer by remember { mutableStateOf(ComposerState()) }
            val actions =
                object : ConversationActions {
                    override fun onBack() = Unit

                    override fun onComposerChange(text: String) {
                        composer = composer.copy(text = text)
                    }

                    override fun onSend() {
                        val outgoing =
                            MessageRow(
                                id = "sent",
                                conversationId = "mara",
                                senderAci = self,
                                sentAt = ConversationFixture.at(12, 0),
                                body = composer.text,
                                status = MessageStatus.Sending,
                            )
                        live = live.copy(messages = live.messages + outgoing)
                        composer = ComposerState()
                    }

                    override fun onReply(message: MessageRow) = Unit

                    override fun onCancelReply() = Unit

                    override fun onRetry(message: MessageRow) = Unit
                }
            MsgrTheme { ConversationScreen(live, composer, actions, ConversationFormat(ZoneOffset.UTC)) }
        }
        compose.onNodeWithTag(ConversationTags.LIST).performScrollToNode(hasText("m message 5"))
        compose.onNodeWithText("m message 5").assertIsDisplayed()
        assertEquals("newest row fully visible before any new message", false, fullyInList("m59"))
    }

    /**
     * True when message [id]'s row lies wholly inside the list's viewport. Unclipped position + size, because a
     * semantics node's boundsInRoot is clipped to the list and would call a half-hidden bubble "inside".
     */
    private fun fullyInList(id: String): Boolean {
        val row =
            compose
                .onAllNodesWithTag(ConversationTags.message(id))
                .fetchSemanticsNodes()
                .singleOrNull() ?: return false
        val list = compose.onNodeWithTag(ConversationTags.LIST).fetchSemanticsNode()
        val top = row.positionInRoot.y
        val listTop = list.positionInRoot.y
        return top >= listTop && top + row.size.height <= listTop + list.size.height
    }

    /** Waits (bounded) for the animated scroll to bring message [id] fully into view, naming it on a timeout. */
    private fun awaitFullyInList(id: String) {
        runCatching { compose.waitUntil(ASYNC_TIMEOUT_MS) { fullyInList(id) } }
        assertEquals("message $id fully visible in the list", true, fullyInList(id))
    }

    /** MSGR-3.10-ANDROID AC1: sending from far up the history scrolls the new message fully into view at the bottom. */
    @Test
    fun sendingWhileScrolledAwayScrollsTheSentMessageFullyIntoView() {
        showLiveScrolledAway(peerTyping = false)

        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).performTextInput("On my way")
        compose.onNodeWithContentDescription("Send").performClick()

        awaitFullyInList("sent")
        assertEquals("newest row", "sent", live.messages.last().id)
        compose.onNode(hasText("m message 5")).assertDoesNotExist()
    }

    /** MSGR-3.10-ANDROID AC2: a message from the peer scrolls it fully into view at the bottom. */
    @Test
    fun receivingWhileScrolledAwayScrollsTheNewMessageFullyIntoView() {
        showLiveScrolledAway(peerTyping = false)

        live = live.copy(messages = live.messages + page("in", 1, startHour = 12))

        awaitFullyInList("in0")
        compose.onNode(hasText("m message 5")).assertDoesNotExist()
    }

    /** AC2 with the typing row shown: it is the list's bottom item, and the newest message is fully visible above it. */
    @Test
    fun receivingWhilePeerTypesKeepsTheNewMessageFullyVisibleAboveTheTypingRow() {
        showLiveScrolledAway(peerTyping = true)

        live = live.copy(messages = live.messages + page("in", 1, startHour = 12))

        awaitFullyInList("in0")
        compose.onNodeWithText("Mara is typing").assertIsDisplayed()
    }

    /**
     * MSGR-3.10-ANDROID: the scroll is keyed on the NEWEST message, so an older page arriving or a status change on an
     * existing row (both re-emit a different list) leaves the user where they were reading. Red if the scroll were
     * keyed on the list's size or identity.
     */
    @Test
    fun anOlderPageOrAStatusChangeDoesNotScrollTheList() {
        showLiveScrolledAway(peerTyping = false)

        live = live.copy(messages = page("o", 20, startHour = 8) + live.messages)
        compose.waitForIdle()
        compose.onNodeWithText("m message 5").assertIsDisplayed()
        assertEquals("newest row after an older page", false, fullyInList("m59"))

        live = live.copy(messages = live.messages.map { if (it.id == "m59") it.copy(status = MessageStatus.Read) else it })
        compose.waitForIdle()
        compose.onNodeWithText("m message 5").assertIsDisplayed()
        assertEquals("newest row after a status change", false, fullyInList("m59"))
    }

    /** MSGR-3.10-ANDROID: the newest row expiring (a disappearing message) makes an older row newest; no scroll. */
    @Test
    fun theNewestRowExpiringDoesNotScrollTheList() {
        showLiveScrolledAway(peerTyping = false)

        live = live.copy(messages = live.messages.dropLast(1))
        compose.waitForIdle()

        compose.onNodeWithText("m message 5").assertIsDisplayed()
        assertEquals("new newest row after the old one expired", false, fullyInList("m58"))
    }

    /**
     * MSGR-3.10-ANDROID: the list re-entering composition (back from the timer screen, a rotation) restores its
     * position; the route's empty-then-loaded emission must not scroll it back to the bottom.
     */
    @Test
    fun reEnteringCompositionKeepsTheRestoredPosition() {
        live = seeded(messages = page("m", 60, startHour = 10)).copy(peerTyping = false)
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            // As ConversationRoute: every (re)entry starts from an empty list, then the loaded rows arrive.
            var loaded by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { loaded = true }
            val shown = if (loaded) live else live.copy(messages = emptyList())
            MsgrTheme { ConversationScreen(shown, ComposerState(), noActions, ConversationFormat(ZoneOffset.UTC)) }
        }
        compose.onNodeWithTag(ConversationTags.LIST).performScrollToNode(hasText("m message 5"))
        compose.onNodeWithText("m message 5").assertIsDisplayed()

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        compose.onNodeWithText("m message 5").assertIsDisplayed()
        assertEquals("newest row after re-entering composition", false, fullyInList("m59"))
    }

    private val noActions =
        object : ConversationActions {
            override fun onBack() = Unit

            override fun onComposerChange(text: String) = Unit

            override fun onSend() = Unit

            override fun onReply(message: MessageRow) = Unit

            override fun onCancelReply() = Unit

            override fun onRetry(message: MessageRow) = Unit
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
     * The seeded row on a cold launch: the chat list's first msgr.db emission, which follows the activity's own
     * store and settings opens, so it gets [COLD_LAUNCH_TIMEOUT_MS] rather than the per-step bound — a loaded
     * gate run once missed the 10 s step bound here while the same wait in the next test took about a second.
     */
    private fun awaitSeededRow() = compose.waitUntil(COLD_LAUNCH_TIMEOUT_MS) {
        compose.onAllNodes(chatRow("mara")).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun openingTheSeededConversationShowsItUnderFlagSecure() {
        seedConversationFixture()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.awaitNode(heading("Chats"))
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

        /** Bound for the first msgr.db-backed chat row after a cold activity launch (see awaitSeededRow). */
        const val COLD_LAUNCH_TIMEOUT_MS = 30_000L
    }
}
