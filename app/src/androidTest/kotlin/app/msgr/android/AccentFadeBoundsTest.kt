package app.msgr.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.conversation.MessageItem
import app.msgr.android.ui.theme.DarkPalette
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.paletteFor
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset
import kotlin.math.floor

/**
 * MSGR-27.14-ANDROID review: [accentFadeBounds] leaves out only OUTGOING bubbles (the light accent fade passes through
 * #0F1315), so a received bubble stays inside the light-mode "no dark background" scan. A light-theme received and a
 * sent bubble each get a painted #0F1315 block at their centre; the block in the received bubble must be counted in
 * full and the one in the sent bubble not at all, in both layout directions. Red against the exclusion of every
 * bubble, which counted neither block.
 */
@RunWith(AndroidJUnit4::class)
class AccentFadeBoundsTest {
    @get:Rule
    val compose = createComposeRule()

    private val self = "00000000-0000-4000-8000-0000000000a1"
    private val format = ConversationFormat(ZoneOffset.UTC)
    private val dark = DarkPalette.background
    private var direction by mutableStateOf(LayoutDirection.Ltr)
    private var blocks by mutableStateOf(emptyList<Rect>())

    private val actions =
        object : ConversationActions {
            override fun onBack() = Unit

            override fun onComposerChange(text: String) = Unit

            override fun onSend() = Unit

            override fun onReply(message: MessageRow) = Unit

            override fun onCancelReply() = Unit

            override fun onRetry(message: MessageRow) = Unit
        }

    private fun row(
        id: String,
        sender: String,
    ) = MessageRow(
        id = id,
        conversationId = "mara",
        senderAci = sender,
        sentAt = ConversationFixture.at(14, 10),
        body = "A message long enough to give its bubble room",
        status = MessageStatus.Read,
    )

    private val received = row(RECEIVED, ConversationFixture.MARA_ACI)
    private val sent = row(SENT, self)

    private fun show() {
        val state = ConversationUiState(title = "Mara", selfAci = self, messages = listOf(received, sent))
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                MsgrTheme(dark = false) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(paletteFor(false).background)
                            .drawWithContent {
                                drawContent()
                                blocks.forEach { drawRect(dark, it.topLeft, it.size) }
                            },
                    ) {
                        Column {
                            MessageItem(received, state, format, actions)
                            MessageItem(sent, state, format, actions)
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    /** A whole-pixel [BLOCK_PX] square at the centre of the bubble [id], in root px. */
    private fun blockIn(id: String): Rect {
        val bubble =
            compose.onNodeWithTag(ConversationTags.bubble(id), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(
            "bubble $id wider and taller than the block: $bubble",
            bubble.width > BLOCK_PX * 2 && bubble.height > BLOCK_PX * 2,
        )
        val topLeft = Offset(floor(bubble.center.x) - BLOCK_PX / 2, floor(bubble.center.y) - BLOCK_PX / 2)
        return Rect(topLeft, Size(BLOCK_PX, BLOCK_PX))
    }

    @Test
    fun darkPaintInAReceivedBubbleIsCountedAndInASentBubbleIsNot() {
        show()
        LayoutDirection.entries.forEach { layoutDirection ->
            compose.runOnIdle {
                direction = layoutDirection
                blocks = emptyList()
            }
            compose.waitForIdle()
            val inReceived = blockIn(RECEIVED)
            val inSent = blockIn(SENT)
            compose.runOnIdle { blocks = listOf(inReceived, inSent) }
            compose.waitForIdle()
            val found = compose.onRoot().captureToImage().argbOutside(dark.toArgb(), compose.accentFadeBounds())
            assertEquals(
                "$layoutDirection: #0F1315 outside the accent-fade bounds is exactly the received bubble's block ($found)",
                (BLOCK_PX * BLOCK_PX).toInt(),
                found.count,
            )
        }
    }

    private companion object {
        const val RECEIVED = "recv"
        const val SENT = "sent"
        const val BLOCK_PX = 12f
    }
}
