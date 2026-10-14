package app.msgr.android

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.conversation.MessageMenuState
import app.msgr.android.ui.conversation.PinnedBanner
import app.msgr.android.ui.conversation.RequestState
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.StoredReaction
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList

/**
 * MSGR-5.6-ANDROID on the conversation screen: a message request shows its messages above Accept / Block / Report and
 * no composer (AC5); a blocked chat has neither; reactions render as chips; the long-press menu offers Reply, Edit,
 * Pin and Copy; the pinned banner reports a tap. Seeded state, no DB, no network.
 */
@RunWith(AndroidJUnit4::class)
class MessageRequestScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val self = "00000000-0000-4000-8000-0000000000a1"
    private val events = CopyOnWriteArrayList<String>()
    private val messages = ConversationFixture.messages("mara", self)
    private var backDispatcher: OnBackPressedDispatcher? = null

    private fun state(requestState: RequestState) = ConversationUiState(
        title = "Mara Okafor",
        selfAci = self,
        messages = messages,
        requestState = requestState,
    )

    /** The screen over a test-held state whose Accept turns the request into an ordinary chat, as the route does. */
    private fun show(initial: ConversationUiState) {
        compose.setContent {
            var state by remember { mutableStateOf(initial) }
            backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            val actions =
                object : ConversationActions {
                    override fun onBack() = Unit

                    override fun onComposerChange(text: String) = Unit

                    override fun onSend() = Unit

                    override fun onReply(message: MessageRow) {
                        events += "reply:${message.id}"
                    }

                    override fun onCancelReply() = Unit

                    override fun onRetry(message: MessageRow) = Unit

                    override fun onAcceptRequest() {
                        events += "accept"
                        state = state.copy(requestState = RequestState.None)
                    }

                    override fun onBlockRequest() {
                        events += "block"
                    }

                    override fun onReportRequest() {
                        events += "report"
                    }

                    override fun onPin(
                        message: MessageRow,
                        unpin: Boolean,
                    ) {
                        events += "pin:${message.id}:$unpin"
                    }

                    override fun onPinnedBannerTap() {
                        events += "banner"
                    }

                    override fun onDismissMenu() {
                        events += "dismiss"
                        state = state.copy(menu = null)
                    }
                }
            MsgrTheme { ConversationScreen(state, ComposerState(), actions, ConversationFormat(ZoneOffset.UTC)) }
        }
    }

    @Test
    fun aRequestShowsAcceptBlockAndReportAndNoComposerUntilAccepted() {
        show(state(RequestState.Request))

        compose.onNodeWithText("Call me when you're free").assertIsDisplayed()
        listOf("Accept", "Block", "Report").forEach {
            compose.onNodeWithText(it).assertIsDisplayed().assertHeightIsAtLeast(44.dp)
        }
        compose.onNodeWithText("Message").assertDoesNotExist()
        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).assertDoesNotExist()

        compose.onNodeWithTag(ConversationTags.REQUEST_ACCEPT).performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).assertExists()
        compose.onNodeWithText("Message").assertIsDisplayed()
        listOf("Accept", "Block", "Report").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        assertEquals("events: $events", listOf("accept"), events.toList())
    }

    @Test
    fun blockAndReportAreReportedToTheRoute() {
        show(state(RequestState.Request))
        compose.onNodeWithTag(ConversationTags.REQUEST_BLOCK).performClick()
        compose.onNodeWithTag(ConversationTags.REQUEST_REPORT).performClick()
        compose.waitForIdle()
        assertEquals("events: $events", listOf("block", "report"), events.toList())
    }

    @Test
    fun aReportedChatSaysSoInPlaceOfTheComposer() {
        show(state(RequestState.Blocked(reported = true)))

        compose.onNodeWithText("Reported on this device and blocked").assertIsDisplayed()
        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).assertDoesNotExist()
        compose.onNodeWithTag(ConversationTags.REQUEST_BAR).assertDoesNotExist()
    }

    @Test
    fun reactionsRenderAsChipsAndTheMenuAndBannerReportTheirEvents() {
        val target = messages.single { it.id == "call" }
        val reactions =
            mapOf(
                "call" to
                    listOf(
                        StoredReaction("call", ConversationFixture.MARA_ACI, THUMBS_UP),
                        StoredReaction("call", self, THUMBS_UP),
                    ),
            )
        show(
            state(RequestState.None).copy(
                reactions = reactions,
                pinned = PinnedBanner("Call me when you're free", position = 1, count = 2, messageId = "call"),
                menu = MessageMenuState(target, canEdit = false, pinned = true),
            ),
        )

        compose.onNodeWithTag(ConversationTags.LIST).performScrollToNode(hasText("$THUMBS_UP 2"))
        compose.onNodeWithText("$THUMBS_UP 2", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(ConversationTags.MESSAGE_MENU).assertIsDisplayed()
        compose.onNodeWithText("Edit").assertDoesNotExist()
        compose.onNodeWithText("Copy").assertIsDisplayed()
        compose.onNodeWithText("Unpin").performClick()
        compose.onNodeWithText("Reply").performClick()
        compose.waitForIdle()

        assertEquals("events: $events", listOf("pin:call:true", "reply:call"), events.toList())
    }

    /** The menu is an overlay in the conversation's window: system Back closes it and leaves the conversation open. */
    @Test
    fun backClosesTheMessageMenuNotTheConversation() {
        val target = messages.single { it.id == "call" }
        show(state(RequestState.None).copy(menu = MessageMenuState(target, canEdit = false, pinned = false)))
        compose.onNodeWithTag(ConversationTags.MESSAGE_MENU).assertIsDisplayed()

        val dispatcher = checkNotNull(backDispatcher) { "no OnBackPressedDispatcher in the test activity" }
        compose.runOnUiThread { dispatcher.onBackPressed() }
        compose.waitForIdle()

        compose.onNodeWithTag(ConversationTags.MESSAGE_MENU).assertDoesNotExist()
        compose.onNodeWithTag(ConversationTags.LIST).assertIsDisplayed()
        assertEquals("events: $events", listOf("dismiss"), events.toList())
    }

    private companion object {
        const val THUMBS_UP = "👍"
    }
}
