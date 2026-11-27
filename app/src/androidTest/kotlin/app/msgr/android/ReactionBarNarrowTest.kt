package app.msgr.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.MessageMenu
import app.msgr.android.ui.conversation.MessageMenuState
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.messaging.MessageRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-5.23-ANDROID on a narrow phone, reproducible on ANY device (the MSGR-17.3 pattern): the stateless
 * [MessageMenu] laid out [NARROW_WIDTH] wide — CI's default 320dp emulator — so the gate's Medium Phone run still
 * proves the enlarged reaction bar fits: six 22.5sp emoji and "More reactions", each a 44dp target, none overlapping,
 * all inside the sheet, and a quick emoji still reports its reaction when tapped.
 */
@RunWith(AndroidJUnit4::class)
class ReactionBarNarrowTest {
    @get:Rule
    val compose = createComposeRule()

    private val reacted = mutableListOf<String?>()

    private val target: MessageRow = ConversationFixture.messages("mara", SERVED_ACI).single { it.id == "call" }

    private fun show() {
        val actions =
            object : ConversationActions {
                override fun onBack() = Unit

                override fun onComposerChange(text: String) = Unit

                override fun onSend() = Unit

                override fun onReply(message: MessageRow) = Unit

                override fun onCancelReply() = Unit

                override fun onRetry(message: MessageRow) = Unit

                override fun onReact(
                    message: MessageRow,
                    emoji: String?,
                ) {
                    reacted += emoji
                }
            }
        compose.setContent {
            MsgrTheme {
                Box(modifier = Modifier.width(NARROW_WIDTH).fillMaxHeight().testTag(SCREEN)) {
                    MessageMenu(MessageMenuState(target, canEdit = false, pinned = false), actions)
                }
            }
        }
    }

    @Test
    fun onA320dpScreenTheEnlargedBarKeepsEveryTarget44dpApartAndInsideTheSheet() {
        show()
        val screen = compose.onNode(hasTestTag(SCREEN)).getUnclippedBoundsInRoot()
        // Precondition, loudly: the menu really is laid out at CI's width, so this run measures the narrow layout.
        assertTrue(
            "screen $screen is not ${NARROW_WIDTH.value}dp wide",
            ((screen.right - screen.left) - NARROW_WIDTH).value in -1f..1f,
        )
        val sheet = compose.onNode(hasTestTag(ConversationTags.MESSAGE_MENU)).getUnclippedBoundsInRoot()
        assertTrue("sheet $sheet leaves the screen $screen", sheet.left >= screen.left && sheet.right <= screen.right)

        compose.assertBarTargetsFit()
        compose.assertQuickEmojiEnlarged()
    }

    @Test
    fun onA320dpScreenAnEnlargedQuickEmojiStillReportsItsReaction() {
        show()
        compose.barTarget(LAUGH).performClick()
        compose.waitForIdle()
        assertEquals("reactions reported", listOf<String?>(LAUGH), reacted)
    }

    private companion object {
        /** CI's default emulator (reactivecircus/android-emulator-runner, no profile): 320x640 at 160dpi. */
        val NARROW_WIDTH = 320.dp

        /** U+1F602, the bar's third emoji. */
        const val LAUGH = "😂"

        const val SCREEN = "narrow-screen"
    }
}
