package app.msgr.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/**
 * MSGR-33.9-ANDROID AC9 (stateless half): while any of Mara's devices reports being locked out of the chat the screen
 * shows "Mara can't read this chat until they turn on Block screenshots." directly above the composer — measured, not
 * just present — and the composer stays composed and sends. Lifting the flag removes the banner node. (The route half,
 * over msgr.db's screenshot_lock_reports, is the route test of the same ticket.)
 */
@RunWith(AndroidJUnit4::class)
class ConversationScreenshotBannerTest {
    @get:Rule
    val compose = createComposeRule()

    private val sent = CopyOnWriteArrayList<String>()
    private var peerLocked by mutableStateOf(true)

    private fun show() {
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

                    override fun onReply(message: MessageRow) = Unit

                    override fun onCancelReply() = Unit

                    override fun onRetry(message: MessageRow) = Unit
                }
            MsgrTheme {
                ConversationScreen(
                    ConversationUiState(title = "Mara", selfAci = SELF, peerLocked = peerLocked),
                    composer,
                    actions,
                    ConversationFormat(),
                )
            }
        }
    }

    @Test
    fun theBannerSitsDirectlyAboveTheComposerAndTheComposerStillSends() {
        show()

        compose.onNodeWithTag(ConversationTags.SCREENSHOT_BANNER).assertIsDisplayed()
        compose.onNodeWithText("Mara can't read this chat until they turn on Block screenshots.").assertIsDisplayed()
        val banner = compose.onNodeWithTag(ConversationTags.SCREENSHOT_BANNER).getUnclippedBoundsInRoot()
        val field = compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).getUnclippedBoundsInRoot()
        assertTrue(
            "banner bottom ${banner.bottom} is not above the composer field's top ${field.top}",
            banner.bottom <= field.top + TOLERANCE,
        )

        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).performTextInput("on my way")
        compose.onNodeWithContentDescription("Send").performClick()
        compose.waitForIdle()
        assertEquals("sent while the banner shows", listOf("on my way"), sent.toList())
    }

    @Test
    fun theBannerIsGoneOnceThePeerReportsUnlocked() {
        show()

        compose.runOnIdle { peerLocked = false }
        compose.waitForIdle()

        compose.onAllNodes(hasTestTag(ConversationTags.SCREENSHOT_BANNER)).assertCountEquals(0)
        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).assertIsDisplayed()
    }

    private companion object {
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        val TOLERANCE = 0.5.dp
    }
}
