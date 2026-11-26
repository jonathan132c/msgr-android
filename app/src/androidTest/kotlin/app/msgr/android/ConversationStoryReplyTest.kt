package app.msgr.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.StoredStoryQuote
import app.msgr.core.messaging.StoryQuoteKind
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset

/**
 * MSGR-23.5-ANDROID's rendered conversation rows (AC1, AC2, AC5) on the stateless screen: the sender's reply bubble
 * carries the quote block "Story · First tomatoes of the year. Bring a bag Saturday.", the author's copy "Your story ·
 * …" until the story's expiry on the screen's clock and "Story no longer available" from it, and both story reaction
 * system rows read as the ticket words them.
 */
@RunWith(AndroidJUnit4::class)
class ConversationStoryReplyTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theSendersReplyShowsTheStoryQuoteBlockAboveItsBody() {
        val quote = StoredStoryQuote(MARA, STORY_AT, StoryQuoteKind.Text, TOMATOES, EXPIRES_AT)
        show(listOf(row("reply", SELF, "Count me in", quote)), now = STORY_AT + 60_000)

        compose.onNode(hasTestTag(ConversationTags.storyQuote("reply")), useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Story · $TOMATOES").assertExists()
        compose.onNodeWithText("Count me in").assertExists()
    }

    @Test
    fun theAuthorsCopyShowsYourStoryUntilExpiryThenStoryNoLongerAvailable() {
        val quote = StoredStoryQuote(SELF, STORY_AT, StoryQuoteKind.Text, "Rally at noon", EXPIRES_AT)
        val rows = listOf(row("reply", MARA, "Count me in", quote))
        var now = EXPIRES_AT - 1
        show(rows, clock = { now })
        compose.onNodeWithText("Your story · Rally at noon").assertExists()

        compose.runOnIdle { now = EXPIRES_AT }
        show(rows, clock = { now }, again = true)

        compose.onNodeWithText("Story no longer available").assertExists()
        compose.onNodeWithText("Your story · Rally at noon").assertDoesNotExist()
    }

    /** Review round 1: an open conversation with no new emission still turns the quote at the story's expiry. */
    @Test
    fun anOpenConversationShowsStoryNoLongerAvailableAtExpiryWithoutANewEmission() {
        val quote = StoredStoryQuote(SELF, STORY_AT, StoryQuoteKind.Text, "Rally at noon", EXPIRES_AT)
        // The screen's clock runs with the test's main clock, which also drives the quote's effect delay.
        val start = compose.mainClock.currentTime
        val clock = { EXPIRES_AT - WAIT_MS + (compose.mainClock.currentTime - start) }
        show(listOf(row("reply", MARA, "Count me in", quote)), clock = clock)
        compose.onNodeWithText("Your story · Rally at noon").assertExists()

        compose.mainClock.advanceTimeBy(WAIT_MS + FRAME_MS)

        compose.onNodeWithText("Story no longer available").assertExists()
        compose.onNodeWithText("Your story · Rally at noon").assertDoesNotExist()
    }

    @Test
    fun bothStoryReactionRowsReadAsTheTicketWordsThem() {
        val sent = row("sent", SELF, HEART, kind = MessageKind.StoryReaction)
        val received = row("received", MARA, HEART, kind = MessageKind.StoryReaction, sentAt = STORY_AT + 1)
        show(listOf(sent, received), now = STORY_AT)

        compose.onNodeWithTag(ConversationTags.message("sent"))
            .assertTextEquals("You reacted ❤️ to Mara Okafor's story")
        compose.onNodeWithTag(ConversationTags.message("received"))
            .assertTextEquals("Mara Okafor reacted ❤️ to your story")
    }

    /** Replaces the shown state, as a new conversation emission would. */
    private var replace: ((ConversationUiState) -> Unit)? = null

    private fun show(
        messages: List<MessageRow>,
        now: Long = STORY_AT,
        clock: () -> Long = { now },
        again: Boolean = false,
    ) {
        val state = ConversationUiState(title = "Mara Okafor", selfAci = SELF, messages = messages, clock = clock)
        if (again) {
            // An unequal state (a new clock instance) recomposes the bubble, which re-reads the clock as a fresh
            // conversation emission would.
            compose.runOnIdle { checkNotNull(replace)(state.copy(clock = { clock() })) }
            compose.waitForIdle()
            return
        }
        compose.setContent {
            var current by remember { mutableStateOf(state) }
            replace = { current = it }
            MsgrTheme { ConversationScreen(current, ComposerState(), NoActions, ConversationFormat(ZoneOffset.UTC)) }
        }
    }

    private fun row(
        id: String,
        sender: String,
        body: String,
        quote: StoredStoryQuote? = null,
        kind: MessageKind = MessageKind.Text,
        sentAt: Long = STORY_AT + 30_000,
    ) = MessageRow(
        id = id,
        conversationId = "c",
        senderAci = sender,
        sentAt = sentAt,
        body = body,
        status = if (sender == SELF) MessageStatus.Sent else MessageStatus.Delivered,
        kind = kind,
        storyQuote = quote,
    )

    private object NoActions : ConversationActions {
        override fun onBack() = Unit

        override fun onComposerChange(text: String) = Unit

        override fun onSend() = Unit

        override fun onReply(message: MessageRow) = Unit

        override fun onCancelReply() = Unit

        override fun onRetry(message: MessageRow) = Unit
    }

    private companion object {
        const val SELF = "00000000-0000-4000-8000-0000000000a1"
        const val MARA = "00000000-0000-4000-8000-0000000000b2"
        const val STORY_AT = 1_767_303_000_000L
        const val EXPIRES_AT = STORY_AT + 24L * 60 * 60 * 1000
        const val HEART = "❤️"
        const val WAIT_MS = 60_000L
        const val FRAME_MS = 100L
    }
}
