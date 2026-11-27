package app.msgr.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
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
import kotlin.math.abs

/**
 * MSGR-11.192-ANDROID: wherever seven 44dp bar targets fit inside the sheet's 16dp insets, the reaction bar lines up
 * with the 16dp menu rows — the first quick emoji starts where the Pin row starts and "More reactions" ends where it
 * ends. The stateless [MessageMenu] is laid out [WIDE_WIDTH] wide on any device; [ReactionBarNarrowTest] keeps the
 * 320dp fallback (4dp) honest.
 */
@RunWith(AndroidJUnit4::class)
class ReactionBarAlignmentTest {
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
                Box(modifier = Modifier.width(WIDE_WIDTH).fillMaxHeight().testTag(SCREEN)) {
                    MessageMenu(MessageMenuState(target, canEdit = false, pinned = false), actions)
                }
            }
        }
    }

    @Test
    fun onA360dpScreenTheReactionBarLinesUpWithTheMenuRows() {
        show()
        val screen = compose.onNode(hasTestTag(SCREEN)).getUnclippedBoundsInRoot()
        // Precondition, loudly: the menu really is laid out at the wide width this test measures.
        assertTrue(
            "screen $screen is not ${WIDE_WIDTH.value}dp wide",
            ((screen.right - screen.left) - WIDE_WIDTH).value in -1f..1f,
        )
        val pin = targetContext().getString(R.string.conversation_pin)
        val row =
            compose
                .onNode(
                    hasText(pin) and hasClickAction() and hasAnyAncestor(hasTestTag(ConversationTags.MESSAGE_MENU)),
                ).getUnclippedBoundsInRoot()
        val first = compose.barTarget(QUICK_EMOJI.first()).getUnclippedBoundsInRoot()
        val more = compose.barTarget(null).getUnclippedBoundsInRoot()

        assertAligned("first quick emoji left ${first.left} vs Pin row left ${row.left}", first.left, row.left)
        assertAligned("More reactions right ${more.right} vs Pin row right ${row.right}", more.right, row.right)
        compose.assertBarTargetsFit()
    }

    @Test
    fun onA360dpScreenAQuickEmojiStillReportsItsReaction() {
        show()
        compose.barTarget(LAUGH).performClick()
        compose.waitForIdle()
        assertEquals("reactions reported", listOf<String?>(LAUGH), reacted)
    }

    private fun assertAligned(
        what: String,
        actual: Dp,
        expected: Dp,
    ) {
        assertTrue(what, abs((actual - expected).value) <= ALIGN_SLACK_DP)
    }

    private companion object {
        /** A common small phone: 360 - 2 x 16 = 328dp, room for the bar's 308dp at the menu rows' inset. */
        val WIDE_WIDTH = 360.dp

        const val ALIGN_SLACK_DP = 0.5f

        /** U+1F602, the bar's third emoji. */
        const val LAUGH = "😂"

        const val SCREEN = "wide-screen"
    }
}
