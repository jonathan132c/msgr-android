package app.msgr.android

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.core.chatlist.ConversationKind
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-33.6-ANDROID AC4, the conversation header, through the production wiring: MainActivity over msgr.db opens Mara's
 * chat from the list, where ConversationRoute sets the header's peer ACI for a DIRECT conversation only. The flag is
 * written through the production ProfileDao while the header is open, so the dot must appear and disappear live; Note to
 * Self's header, whose peer is the flagged own account, never shows one.
 */
@RunWith(AndroidJUnit4::class)
class ConversationScreenshotDotTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(compose)

    private fun flag(allowed: Boolean?) = onMsgrDb { it.profiles.setContactScreenshotsAllowed(ConversationFixture.MARA_ACI, allowed) }

    @Test
    fun theHeaderTileOfADirectPeerGetsTheDotWhenTheirFlagTurnsTrueAndLosesItAgain() {
        seedConversations(ConversationFixture.conversation())
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow("mara"))
            compose.onNode(chatRow("mara")).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.OPEN_PROFILE))
            assertFalse("a header dot before any flag", compose.dotExists(ConversationTags.HEADER_SCREENSHOT_DOT))

            flag(true)
            compose.awaitDot(ConversationTags.HEADER_SCREENSHOT_DOT)
            compose.assertDotAtTopLeft("header", ConversationTags.HEADER_SCREENSHOT_DOT, ConversationTags.HEADER_AVATAR)

            flag(false)
            compose.awaitNoDot(ConversationTags.HEADER_SCREENSHOT_DOT)
        }
    }

    @Test
    fun noteToSelfHasNoDotInItsHeaderEvenThoughItsPeerIsTheFlaggedOwnAccount() {
        seedConversations(ConversationFixture.conversation())
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow("mara"))
            flag(true)
            // Mara's dot on the list proves the provided set is built, own aci included, before Note to Self opens.
            compose.awaitDot(ChatListTags.screenshotDot("mara"))
            compose.waitUntil(ASYNC_TIMEOUT_MS) { storedConversations().any { it.kind == ConversationKind.Self } }
            val note = storedConversations().single { it.kind == ConversationKind.Self }
            compose.awaitNode(chatRow(note.id))
            compose.onNode(chatRow(note.id)).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.OPEN_PROFILE))

            assertFalse("Note to Self's header shows the dot", compose.dotExists(ConversationTags.HEADER_SCREENSHOT_DOT))
        }
    }
}
