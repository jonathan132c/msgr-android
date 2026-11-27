package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.conversation.ConversationRoute
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.theme.MsgrTheme
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-5.23-ANDROID: long-pressing a message opens the reaction bar with each quick emoji at 1.5x the size it rendered
 * at before (15sp -> 22.5sp, measured against the previous rendering), none clipped or overlapping, and tapping an
 * enlarged emoji still attaches that reaction — the chip under the bubble and the row in msgr.db. ConversationRoute
 * over the app's real msgr.db and messaging runtime, as ConversationReactionDismissTest.
 */
@RunWith(AndroidJUnit4::class)
class ConversationReactionScaleTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    // The database is reset before the credentials are seeded, never after (ConversationReactionDismissTest's order).
    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(compose)

    @Before
    fun seed() {
        seedConversationFixture()
    }

    private fun showAndOpenMenu() {
        compose.setContent {
            MsgrTheme {
                ConversationRoute(
                    conversationId = "mara",
                    lifecycle = ProcessLifecycleOwner.get().lifecycle,
                    onBack = {},
                )
            }
        }
        compose.scrollListToNode(ConversationTags.LIST, hasTestTag(ConversationTags.message(CALL)))
        // The route ignores a long press until its runtime has loaded, so the press repeats — bounded — until the
        // menu's own node appears.
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.onNodeWithTag(ConversationTags.message(CALL)).performTouchInput { longClick() }
            compose.waitForIdle()
            compose.onAllNodes(hasTestTag(ConversationTags.MESSAGE_MENU)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun longPressShowsEveryQuickEmojiAtOneAndAHalfTimesItsPreviousSizeUnclippedAndApart() {
        showAndOpenMenu()

        compose.assertQuickEmojiEnlarged()
        compose.assertBarTargetsFit()
    }

    @Test
    fun tappingAnEnlargedEmojiAttachesThatReactionToTheLongPressedMessage() {
        showAndOpenMenu()
        // The flow drives an ENLARGED emoji, not merely some emoji.
        val tapped = compose.emojiText(LAUGH).textLayout().layoutInput.style.fontSize
        assertEquals("tapped emoji size", ENLARGED_EMOJI_SIZE, tapped)

        compose.barTarget(LAUGH).performClick()

        compose.waitUntil(REACTION_TIMEOUT_MS) {
            compose.onAllNodes(
                hasText(LAUGH) and hasAnyAncestor(hasTestTag(ConversationTags.reactions(CALL))),
                useUnmergedTree = true,
            ).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals("stored reaction", listOf(LAUGH), storedOwnReactions())
    }

    /** This account's reactions on [CALL] in msgr.db, read on the single writer. */
    private fun storedOwnReactions(): List<String> = runBlocking {
        withContext(MsgrDb.dispatcher) {
            MsgrDb.get(targetContext()).messages.reactions(listOf(CALL))[CALL].orEmpty()
                .filter { it.authorAci == SERVED_ACI }
                .map { it.emoji }
        }
    }

    private companion object {
        /** Mara's newest message in [ConversationFixture.messages]. */
        const val CALL = "call"

        /** U+1F602, the bar's third emoji. */
        const val LAUGH = "😂"

        /**
         * The chip's bound. The reaction is protocol work (ConversationActionsRuntime.react under the protocol lock),
         * so on a loaded emulator it can queue behind the route's launch pre-key refresh; 10 s was observed to run out
         * there with the reaction view already closed by the tap.
         */
        const val REACTION_TIMEOUT_MS = 30_000L
    }
}
