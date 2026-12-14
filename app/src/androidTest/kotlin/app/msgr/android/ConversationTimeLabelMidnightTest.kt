package app.msgr.android

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset

/**
 * MSGR-11.262-ANDROID (nit 3 of MSGR-34.1's review): the day-and-time labels were cut once per `state.clock`, so an
 * idle open conversation kept reading "Today · 23:30" after midnight until something else recomposed it. The screen now
 * re-cuts them when the local day turns. The composition clock is held and only the test moves it; the injected wall
 * clock is a plain variable, so nothing but the screen's own midnight timer can make the label notice it. A control
 * step shows the label does NOT change before the day does, so a label that changed would be told apart from one that
 * changed for an incidental recomposition.
 */
@RunWith(AndroidJUnit4::class)
class ConversationTimeLabelMidnightTest {
    @get:Rule
    val compose = createComposeRule()

    private val self = "00000000-0000-4000-8000-0000000000a1"
    private var now = ConversationFixture.at(23, 59)
    private val actions =
        object : ConversationActions {
            override fun onBack() = Unit

            override fun onComposerChange(text: String) = Unit

            override fun onSend() = Unit

            override fun onReply(message: MessageRow) = Unit

            override fun onCancelReply() = Unit

            override fun onRetry(message: MessageRow) = Unit
        }

    /** One message at 23:30 UTC on the fixture's day D, the screen's clock at D 23:59:00 and held. */
    private fun show() {
        compose.mainClock.autoAdvance = false
        val message =
            MessageRow(
                id = "m0",
                conversationId = "mara",
                senderAci = ConversationFixture.MARA_ACI,
                sentAt = ConversationFixture.at(23, 30),
                body = "Late one",
                status = MessageStatus.Delivered,
            )
        compose.setContent {
            MsgrTheme {
                val state =
                    ConversationUiState(
                        title = "Mara Okafor",
                        selfAci = self,
                        messages = listOf(message),
                        clock = { now },
                    )
                ConversationScreen(state, ComposerState(), actions, ConversationFormat(ZoneOffset.UTC))
            }
        }
        compose.mainClock.advanceTimeBy(SETTLE_MS)
    }

    private fun label(text: String) = compose
        .onNodeWithTag(ConversationTags.timeLabel("m0"), useUnmergedTree = true)
        .assertTextEquals(text)

    @Test
    fun anIdleOpenConversationReadsYesterdayOnceMidnightHasPassed() {
        show()
        label("Today · 23:30")

        // Control: 30 s on, still day D by the clock and by the screen's own timer; nothing may change.
        compose.mainClock.advanceTimeBy(CONTROL_MS)
        label("Today · 23:30")

        // The wall clock crosses midnight (D+1 00:00:30). Nothing else changes: no message, no scroll, no state write.
        now = ConversationFixture.at(23, 59) + 90_000L
        compose.mainClock.advanceTimeBy(DAY_CHECK_MS + SETTLE_MS)
        label("Yesterday · 23:30")
    }

    private companion object {
        const val SETTLE_MS = 1_000L
        const val CONTROL_MS = 30_000L

        /** The screen's longest wait between two reads of the local day. */
        const val DAY_CHECK_MS = 60_000L
    }
}
