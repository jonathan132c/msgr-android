package app.msgr.android

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.StoredReaction
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset
import kotlin.math.abs

/**
 * MSGR-3.12-ANDROID over the stateless [ConversationScreen] and the 84-row mixed-height fixture: the composer's own
 * resizing (a one-to-five-line draft, the reply bar) and a stand-in keyboard — a spacer under the screen that takes
 * the same height from it a keyboard's inset does — on any device image, soft keyboard or not.
 * Platform text-input sessions are intercepted so the real IME cannot consume a second inset here.
 * [ConversationKeyboardRouteTest] drives the real keyboard over the real route.
 */
@RunWith(AndroidJUnit4::class)
class ConversationKeyboardTest {
    @get:Rule
    val compose = createComposeRule()

    private val self = "00000000-0000-4000-8000-0000000000a1"
    private val seed = mixedHeightMessages("mara", self)

    /** The rows on screen; a send or a receipt appends here, as msgr.db's Flow would on the route. */
    private var messages by mutableStateOf(seed)

    /** Every sixth row carries a reaction chip, one more source of uneven row heights. */
    private val reactions =
        seed
            .filterIndexed { i, _ -> i % 6 == 3 }
            .associate { it.id to listOf(StoredReaction(it.id, ConversationFixture.MARA_ACI, THUMBS_UP)) }

    private var composer by mutableStateOf(ComposerState())
    private var keyboard by mutableStateOf(0.dp)
    private var platformIme: WindowInsets? = null

    @OptIn(ExperimentalComposeUiApi::class)
    private fun show() {
        compose.setContent {
            InterceptPlatformTextInput(interceptor = { _, _ -> awaitCancellation() }) {
                platformIme = WindowInsets.ime
                val actions =
                    object : ConversationActions {
                        override fun onBack() = Unit

                        override fun onComposerChange(text: String) {
                            composer = composer.copy(text = text)
                        }

                        override fun onSend() {
                            messages = messages + row(SENT_ID, self, composer.text, MessageStatus.Sending)
                            composer = ComposerState()
                        }

                        override fun onReply(message: MessageRow) {
                            composer = composer.copy(replyTo = message)
                        }

                        override fun onCancelReply() {
                            composer = composer.copy(replyTo = null)
                        }

                        override fun onRetry(message: MessageRow) = Unit
                    }
                val state = ConversationUiState(title = "Mara Okafor", selfAci = self, messages = messages, reactions = reactions)
                MsgrTheme {
                    Column(modifier = Modifier.fillMaxSize()) {
                        ConversationScreen(state, composer, actions, ConversationFormat(ZoneOffset.UTC), Modifier.weight(1f))
                        Spacer(modifier = Modifier.fillMaxWidth().height(keyboard).testTag(STAND_IN_KEYBOARD))
                    }
                }
            }
        }
        compose.awaitNode(hasTestTag(ConversationTags.message(MIXED_NEWEST)))
        compose.waitForIdle()
        val screen = compose.requireSpan(ConversationTags.ROOT, "sizing the stand-in keyboard")
        keyboardHeight = with(compose.density) { (screen.height * KEYBOARD_SHARE).toDp() }
    }

    /** A phone keyboard's share of this device's screen, measured once the screen is laid out. */
    private var keyboardHeight = 0.dp

    /** Scrolls up to "Row 40" and returns the reference message the resizes must keep in place. */
    private fun readHistory(): Reference {
        compose.onNodeWithTag(ConversationTags.LIST).performScrollToNode(hasText(MIXED_HISTORY_TEXT))
        compose.waitForIdle()
        assertEquals("newest fully visible while reading history", false, compose.messageFullyInList(MIXED_NEWEST))
        return compose.captureReference()
    }

    private fun field(label: String): Span = compose.requireSpan(ConversationTags.COMPOSER_FIELD, label)

    private fun assertNewestAboveComposer(label: String) {
        val keyboardTop = compose.requireSpan(STAND_IN_KEYBOARD, label).top
        compose.assertNewestAboveComposer(MIXED_NEWEST, field(label), keyboardTop, label)
    }

    /** Replaces the draft with [lines] lines of text and returns the field's laid-out height in pixels. */
    private fun draft(lines: Int): Float {
        val text = List(lines) { "Draft line ${it + 1}" }.joinToString("\n")
        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).performTextReplacement(text)
        compose.waitForIdle()
        val span = field("$lines-line draft")
        return span.bottom - span.top
    }

    /** AC1 with a stand-in keyboard: shown and hidden three times at the newest message. */
    @Test
    fun aKeyboardShownAndHiddenRepeatedlyAtTheNewestMessageKeepsTheLastBubbleAboveTheComposer() {
        show()
        assertNewestAboveComposer("before any keyboard")

        repeat(ROUNDS) { round ->
            keyboard = keyboardHeight
            compose.waitForIdle()
            assertNewestAboveComposer("stand-in keyboard shown, round ${round + 1}")
            keyboard = 0.dp
            compose.waitForIdle()
            assertNewestAboveComposer("stand-in keyboard hidden, round ${round + 1}")
        }
    }

    /** AC2 with a stand-in keyboard: shown and hidden three times while reading history. */
    @Test
    fun aKeyboardShownAndHiddenWhileReadingHistoryKeepsTheReferenceMessageInPlace() {
        show()
        val reference = readHistory()

        repeat(ROUNDS) { round ->
            keyboard = keyboardHeight
            compose.waitForIdle()
            compose.assertReferenceHeld(reference, MIXED_NEWEST, "stand-in keyboard shown, round ${round + 1}")
            keyboard = 0.dp
            compose.waitForIdle()
            compose.assertReferenceHeld(reference, MIXED_NEWEST, "stand-in keyboard hidden, round ${round + 1}")
        }
    }

    /** AC2: swiping a message to reply raises the reply bar, "Cancel reply" removes it; the reference stays put. */
    @Test
    fun aReplyBarAddedAndCancelledWhileReadingHistoryKeepsTheReferenceMessageInPlace() {
        show()
        val reference = readHistory()

        compose.swipeToReply(reference.id)
        compose.awaitNode(hasText(REPLYING_TO, substring = true))
        compose.waitForIdle()
        assertEquals("reply target", reference.id, composer.replyTo?.id)
        compose.assertReferenceHeld(reference, MIXED_NEWEST, "reply bar added")

        compose.onNodeWithContentDescription("Cancel reply").performClick()
        compose.waitForIdle()
        compose.onNode(hasText(REPLYING_TO, substring = true)).assertDoesNotExist()
        compose.assertReferenceHeld(reference, MIXED_NEWEST, "reply bar cancelled")
    }

    /**
     * AC2: a draft growing from one line to five (and a sixth and seventh, which the field scrolls instead of growing
     * for), then shrinking back and clearing, keeps the reference in place. Red before MSGR-3.12-ANDROID: the field was
     * single-line at a fixed 44dp, so a draft could not resize the composer at all (recorded pre-change run, emulator
     * and command: docs/evidence/msgr-3-12-android.md).
     */
    @Test
    fun aDraftGrowingToFiveLinesAndShrinkingWhileReadingHistoryKeepsTheReferenceMessageInPlace() {
        show()
        val reference = readHistory()
        val heights = mutableMapOf<Int, Float>()

        listOf(1, 2, 3, 4, 5, 7, 3, 1).forEach { lines ->
            heights[lines] = draft(lines)
            compose.assertReferenceHeld(reference, MIXED_NEWEST, "$lines-line draft")
        }
        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).performTextReplacement("")
        compose.waitForIdle()
        compose.assertReferenceHeld(reference, MIXED_NEWEST, "draft cleared")

        val one = heights.getValue(1)
        val five = heights.getValue(5)
        assertTrue("a five-line draft resizes the composer field (1 line ${one}px, 5 lines ${five}px)", five > one)
    }

    /**
     * The composer itself (MSGR-3.12-ANDROID): at least 44dp for one line, taller for each line up to five, no taller
     * for seven, back to the one-line height when the draft shrinks — and, following the latest messages, the newest
     * bubble stays above it throughout.
     */
    @Test
    fun aDraftGrowsTheComposerFromOneToFiveLinesThenStops() {
        show()
        val minimum = with(compose.density) { 44.dp.toPx() }
        val heights = (1..5).map { lines -> draft(lines).also { assertNewestAboveComposer("$lines-line draft") } }

        assertTrue("one-line field height ${heights[0]}px is under 44dp (${minimum}px)", heights[0] >= minimum - SUBPIXEL)
        heights.zipWithNext().forEachIndexed { i, (shorter, taller) ->
            assertTrue("${i + 2}-line draft (${taller}px) not taller than ${i + 1} lines (${shorter}px)", taller > shorter)
        }
        val seven = draft(7)
        assertNewestAboveComposer("7-line draft")
        assertTrue("7-line draft (${seven}px) grew past the 5-line cap (${heights[4]}px)", abs(seven - heights[4]) <= 1f)
        val back = draft(1)
        assertTrue("shrunk back to one line: ${back}px, first one-line ${heights[0]}px", abs(back - heights[0]) <= 1f)
        assertNewestAboveComposer("shrunk back to one line")
    }

    /** A row appended after the fixture's newest, one minute later per id, as a send or a receipt would add it. */
    private fun row(
        id: String,
        sender: String,
        body: String,
        status: MessageStatus,
    ): MessageRow = MessageRow(
        id = id,
        conversationId = "mara",
        senderAci = sender,
        sentAt = seed.last().sentAt + (messages.size - seed.size + 1) * 60_000L,
        body = body,
        status = status,
    )

    /** Waits (bounded, named) for the scroll to bring [id] fully into view, then asserts it clears the composer. */
    private fun awaitNewestAboveComposer(
        id: String,
        label: String,
    ) {
        runCatching { compose.waitUntil(ASYNC_TIMEOUT_MS) { compose.messageFullyInList(id) } }
        compose.waitForIdle()
        assertEquals("stand-in fixture must not also open the platform keyboard", 0, platformIme?.getBottom(compose.density))
        val visible = compose.messageFullyInList(id)
        val geometry = if (visible) "" else failureGeometry(id)
        assertEquals("$label: message $id fully visible in the list$geometry", true, visible)
        val keyboardTop = compose.requireSpan(STAND_IN_KEYBOARD, label).top
        compose.assertNewestAboveComposer(id, field(label), keyboardTop, label)
    }

    /** Reads geometry only after the original bounded visibility failure; never changes its predicate. */
    private fun failureGeometry(id: String): String = runCatching {
        "; row=${compose.spanOf(ConversationTags.message(id))}; list=${compose.spanOf(ConversationTags.LIST)}; " +
            "field=${compose.spanOf(ConversationTags.COMPOSER_FIELD)}; keyboard=${compose.spanOf(STAND_IN_KEYBOARD)}; " +
            "root=${compose.spanOf(ConversationTags.ROOT)}; density=${compose.density.density}; " +
            "platformImeBottomPx=${platformIme?.getBottom(compose.density)}"
    }.getOrElse { "; geometry unavailable: ${it::class.simpleName}" }

    /**
     * MSGR-3.10-ANDROID's send half kept alongside MSGR-3.12-ANDROID, with MSGR-21.4-ANDROID's receive half: while
     * reading history with the keyboard up and a grown draft, a received message leaves the reference message in place
     * and shows the "1 new message" pill instead of scrolling; a message then sent still scrolls the list to the new
     * newest bubble, which settles fully above the (multi-line) composer and the keyboard. The resize anchoring must not
     * swallow the send auto-scroll.
     */
    @Test
    fun sendingOrReceivingWithTheKeyboardUpAndAGrownDraftStillScrollsToTheNewMessageAboveTheComposer() {
        show()
        keyboard = keyboardHeight
        compose.waitForIdle()
        readHistory()
        draft(3)
        val reference = compose.captureReference()

        messages = messages + row(RECEIVED_ID, ConversationFixture.MARA_ACI, "Row received", MessageStatus.Delivered)
        runCatching { compose.awaitNode(hasTestTag(ConversationTags.NEW_MESSAGES) and hasText("1 new message")) }
        compose.onNode(hasTestTag(ConversationTags.NEW_MESSAGES) and hasText("1 new message")).assertExists()
        compose.assertReferenceHeld(reference, RECEIVED_ID, "received with a 3-line draft and the keyboard up")
        draft(4)
        compose.onNodeWithContentDescription("Send").performClick()
        awaitNewestAboveComposer(SENT_ID, "sent a 4-line draft with the keyboard up")
        assertEquals("draft cleared by the send", "", composer.text)
        compose.onNodeWithTag(ConversationTags.NEW_MESSAGES).assertDoesNotExist()
    }

    private companion object {
        const val RECEIVED_ID = "received"
        const val SENT_ID = "sent"
        const val STAND_IN_KEYBOARD = "test.standInKeyboard"

        /** About the share of a phone's screen a soft keyboard covers. */
        const val KEYBOARD_SHARE = 0.4f
        const val ROUNDS = 3
        const val REPLYING_TO = "Replying to"
        const val THUMBS_UP = "👍"
    }
}
