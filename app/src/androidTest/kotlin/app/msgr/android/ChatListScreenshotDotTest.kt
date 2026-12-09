package app.msgr.android

import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-33.6-ANDROID AC4, the chat list, through the production wiring: MainActivity over the app's real msgr.db, where
 * MsgrNavHost provides the dots from ProfileDao. The peer's flag is written through the production
 * [app.msgr.android.db.ProfileDao.setContactScreenshotsAllowed] — the call ProfileSync's fetch makes — so a row that did
 * not pass its peer's ACI to the shared avatar frame goes red here. Every step waits on its own node, never a sleep.
 */
@RunWith(AndroidJUnit4::class)
class ChatListScreenshotDotTest {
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
    fun aPeerWhoseFlagTurnsTrueGetsTheDotAtTheTopLeftAndLosesItAgainWithoutLeavingTheList() {
        seedConversations(ConversationFixture.conversation())
        val dot = ChatListTags.screenshotDot("mara")
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow("mara"))
            assertFalse("a dot before any flag was stored", compose.dotExists(dot))

            flag(true)
            compose.awaitDot(dot)
            compose.assertDotAtTopLeft("chat list route", dot, ChatListTags.avatar("mara"))

            flag(false)
            compose.awaitNoDot(dot)

            flag(true)
            compose.awaitDot(dot)
            flag(null)
            compose.awaitNoDot(dot)
        }
    }

    @Test
    fun aGroupRowAndNoteToSelfNeverShowTheDotEvenThoughTheOwnAciAndAPeerAreFlagged() {
        val group = ConversationRow(id = "tenants", kind = ConversationKind.Group, title = "Tenants Union")
        seedConversations(ConversationFixture.conversation(), group)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow("mara"))
            flag(true)
            // Once Mara's dot shows, the provided set was built from BOTH sources: this account's own aci is in it
            // (the primary with screenshots allowed), and Note to Self's peer IS the own aci.
            compose.awaitDot(ChatListTags.screenshotDot("mara"))
            compose.waitUntil(ASYNC_TIMEOUT_MS) { storedConversations().any { it.kind == ConversationKind.Self } }
            val note = storedConversations().single { it.kind == ConversationKind.Self }
            compose.awaitNode(chatRow(note.id))

            assertFalse("Note to Self shows the dot", compose.dotExists(ChatListTags.screenshotDot(note.id)))
            assertFalse("a group row shows the dot", compose.dotExists(ChatListTags.screenshotDot("tenants")))
        }
    }
}
