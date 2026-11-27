package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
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
 * MSGR-5.17-ANDROID: picking an emoji in the long-press reaction view closes the view in the same gesture, on every
 * selection path it offers — a quick-bar emoji, this account's current reaction tapped again (which removes it), and an
 * emoji from the extended picker — while the reaction itself is still applied to msgr.db and shown as the chip under
 * the bubble. ConversationRoute over the app's real msgr.db and messaging runtime; SeededCredentialsRule's local TLS
 * relay answers the reaction's send with 404, which (as in production) happens after the store write.
 *
 * The view is the [ConversationTags.MESSAGE_MENU] overlay, composed only while the route holds an open menu, so its
 * node being gone IS the view closing: there is no exit animation or size change to measure.
 */
@RunWith(AndroidJUnit4::class)
class ConversationReactionDismissTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    // Same order as ConversationAcceptGateTest: the database is reset before the credentials are seeded, never after.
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

    private fun show() {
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
    }

    /**
     * Long-presses Mara's "Call me when you're free" until its menu is open. The route ignores a long press until its
     * messaging runtime has loaded (MessageActionsController.open needs this account's aci), and a press it ignores
     * changes nothing, so the press is repeated — bounded — until the menu's own node appears.
     */
    private fun openMenu() {
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.onNodeWithTag(ConversationTags.message(CALL)).performTouchInput { longClick() }
            compose.waitForIdle()
            compose.onAllNodes(hasTestTag(ConversationTags.MESSAGE_MENU)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /** Taps the emoji button described [description] inside the node tagged [within], then lets the frame settle. */
    private fun tapEmoji(
        description: String,
        within: String = ConversationTags.MESSAGE_MENU,
    ) {
        compose.onNode(hasContentDescription(description) and hasAnyAncestor(hasTestTag(within))).performClick()
        compose.waitForIdle()
    }

    /** A reaction chip under [CALL] reading exactly [text]. */
    private fun chip(text: String): SemanticsMatcher = hasText(text) and underCall

    private val underCall = hasAnyAncestor(hasTestTag(ConversationTags.reactions(CALL)))

    private fun awaitChip(text: String) {
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.onAllNodes(chip(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /** This account's reactions on [CALL] in msgr.db, read on the single writer. */
    private fun storedOwnReactions(): List<String> = runBlocking {
        withContext(MsgrDb.dispatcher) {
            MsgrDb.get(targetContext()).messages.reactions(listOf(CALL))[CALL].orEmpty()
                .filter { it.authorAci == SERVED_ACI }
                .map { it.emoji }
        }
    }

    /**
     * Waits, bounded, until msgr.db holds exactly [expected] as this account's reactions on [CALL]. The reaction is
     * written under the protocol lock (ConversationActionsRuntime.react → Messaging.protocolWork = PreKeySync.mutex),
     * which every launch's pre-key refresh holds while it generates a fresh msgr.db's pool — 12-18 s on the emulator,
     * longer than [ASYNC_TIMEOUT_MS] — so the store write, not the chip, is the signal to wait on first.
     */
    private fun awaitStored(expected: List<String>) {
        compose.waitUntil(LAUNCH_PROTOCOL_WORK_MS) { storedOwnReactions() == expected }
    }

    /**
     * Checked right after the tap's frame settled, with no wait: the close is part of the selection gesture, not
     * something that follows the store write or the send.
     */
    private fun assertMenuClosed(path: String) {
        val open = compose.onAllNodes(hasTestTag(ConversationTags.MESSAGE_MENU)).fetchSemanticsNodes().size
        assertEquals("$path: reaction views still open after the emoji tap", 0, open)
        compose.onNodeWithTag(ConversationTags.EMOJI_PICKER).assertDoesNotExist()
        // The conversation itself stays: the view closed, not the screen.
        compose.onNodeWithTag(ConversationTags.LIST).assertExists()
        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).assertExists()
    }

    @Test
    fun pickingAQuickBarEmojiClosesTheReactionViewAndAppliesTheReaction() {
        show()
        openMenu()

        tapEmoji(reactWith(THUMBS_UP))

        assertMenuClosed("quick bar")
        awaitStored(listOf(THUMBS_UP))
        awaitChip(THUMBS_UP)
        assertEquals("stored reaction", listOf(THUMBS_UP), storedOwnReactions())
    }

    @Test
    fun tappingTheCurrentReactionAgainClosesTheReactionViewAndRemovesTheReaction() {
        runBlocking {
            withContext(MsgrDb.dispatcher) {
                MsgrDb.get(targetContext()).messages.putReaction(CALL, SERVED_ACI, THUMBS_UP)
            }
        }
        show()
        awaitChip(THUMBS_UP)
        openMenu()
        // The open menu marks this account's reaction: its button now removes it.
        val inMenu = hasAnyAncestor(hasTestTag(ConversationTags.MESSAGE_MENU))
        compose.onNode(hasContentDescription(removeReaction()) and inMenu).assertExists()

        tapEmoji(removeReaction())

        assertMenuClosed("remove by re-tap")
        awaitStored(emptyList())
        compose.awaitNoNode(hasTestTag(ConversationTags.reactions(CALL)))
        assertEquals("stored reaction", emptyList<String>(), storedOwnReactions())
    }

    @Test
    fun pickingFromTheExtendedPickerClosesThePickerAndTheReactionView() {
        show()
        openMenu()
        compose.onNode(hasContentDescription(string(R.string.conversation_more_emoji))).performClick()
        compose.awaitNode(hasTestTag(ConversationTags.EMOJI_PICKER))

        // An emoji only the extended picker offers, so the tap is unambiguously the picker's.
        tapEmoji(reactWith(FIRE), within = ConversationTags.EMOJI_PICKER)

        assertMenuClosed("extended picker")
        awaitStored(listOf(FIRE))
        awaitChip(FIRE)
        assertEquals("stored reaction", listOf(FIRE), storedOwnReactions())
    }

    private fun string(
        id: Int,
        vararg args: Any,
    ): String = targetContext().getString(id, *args)

    private fun reactWith(emoji: String): String = string(R.string.conversation_react_with, emoji)

    private fun removeReaction(): String = string(R.string.conversation_remove_reaction)

    private companion object {
        /** Mara's newest message in [ConversationFixture.messages]. */
        const val CALL = "call"
        const val THUMBS_UP = "👍"

        /** Covers the launch pre-key refresh holding the protocol lock (12-18 s observed) plus the reaction's write. */
        const val LAUNCH_PROTOCOL_WORK_MS = 60_000L

        /** U+1F525, in Reactions.ALL past the quick six. */
        val FIRE = String(Character.toChars(0x1F525))
    }
}
