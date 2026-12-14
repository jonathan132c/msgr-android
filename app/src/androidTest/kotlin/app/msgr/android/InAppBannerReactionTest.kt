package app.msgr.android

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.notify.InAppBannerController
import app.msgr.android.ui.conversation.ConversationTags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-19.4-ANDROID AC3 on a device: MainActivity over msgr.db, open on Dad's chat; Mara's reaction to a text this
 * account sent her, served by the TLS relay stand-in as ciphertext and decrypted by the drain, raises the in-app
 * banner with the same title and "<name> reacted to your message" (MSGR-5.25-ANDROID; the test emoji has no verb of
 * its own) a backgrounded app would post — after grouped messages
 * from Mara as their latest text, keeping their count (MSGR-11.203-ANDROID) — and no notification.
 * With Mara's own chat on top it raises nothing. The banner's 4 s life is on InAppBannerRule's pinned clock, so no
 * wait can outlive it; every wait is on its own signal (the node, the drain's return), never a sleep.
 */
@RunWith(AndroidJUnit4::class)
class InAppBannerReactionTest {
    private val mailbox = MailboxServer()
    private val banner = InAppBannerRule()
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(mailbox)
            .around(FreshSettingsRule())
            .around(banner)
            .around(compose)

    private val mara = Peer()
    private val dad = Peer()

    @Test
    fun onAnotherChatAReactionUpdatesTheGroupedMessageBannerWithTheSameTitleAndTextAsTheNotification() {
        seedDirectChat(MARA_CHAT, mara, MARA)
        seedDirectChat(DAD_CHAT, dad, "Dad")
        val mine = seedMessage(MARA_CHAT)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow(DAD_CHAT))
            compose.onNode(chatRow(DAD_CHAT)).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.ROOT))
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                InAppBannerController.state.screen.topConversationId == DAD_CHAT
            }

            mailbox.deliverFrom(mara, "first message")
            compose.awaitBanner()
            val second = "second message"
            mailbox.deliverFrom(mara, second)
            val grouped =
                targetContext().resources.getQuantityString(R.plurals.in_app_banner_count_latest, 2, 2, second)
            awaitBannerBody(grouped)
            compose.assertBanner(MARA, grouped)

            mailbox.drainFrom(mara, reactionTo(mine))

            // MSGR-11.203-ANDROID: the reaction is the latest text; the banner still stands for Mara's two messages.
            val reaction =
                targetContext().resources.getQuantityString(
                    R.plurals.in_app_banner_count_latest,
                    2,
                    2,
                    "$MARA reacted to your message",
                )
            awaitBannerBody(reaction)
            compose.assertBanner(MARA, reaction)
            assertEquals("message notifications while the banner shows", emptyList<String>(), messageNotifications())
        }
    }

    /**
     * AC3's "same title" where the chat's display title is not the profile name: Mara's chat is titled by the
     * nickname this account gave her, so the banner — like the notification — is titled with her profile name.
     */
    @Test
    fun inANicknameTitledChatTheBannerIsTitledWithTheReactorsProfileName() {
        seedDirectChat(MARA_CHAT, mara, MARA)
        seedDirectChat(DAD_CHAT, dad, "Dad")
        storeProfileNameAndNickname(mara, MARA, MARA_NICKNAME)
        assertEquals("the chat's stored title", MARA_NICKNAME, storedTitle(MARA_CHAT))
        val mine = seedMessage(MARA_CHAT)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow(DAD_CHAT))
            compose.onNode(chatRow(DAD_CHAT)).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.ROOT))
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                InAppBannerController.state.screen.topConversationId == DAD_CHAT
            }

            mailbox.drainFrom(mara, reactionTo(mine))

            compose.awaitBanner()
            compose.assertBanner(MARA, "$MARA reacted to your message")
        }
    }

    @Test
    fun inTheReactedChatNoBannerShows() {
        seedDirectChat(MARA_CHAT, mara, MARA)
        val mine = seedMessage(MARA_CHAT)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow(MARA_CHAT))
            compose.onNode(chatRow(MARA_CHAT)).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.ROOT))
            // The host's own report of the chat on top — what the banner gate reads — not just the screen drawn.
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                InAppBannerController.state.screen.topConversationId == MARA_CHAT
            }

            // The drain returns only after MessageNotifier handled the decrypted reaction.
            mailbox.drainFrom(mara, reactionTo(mine))

            assertEquals("the reaction was not applied", listOf(mara.aci), storedReactions(mine.id).map { it.authorAci })
            assertNull("banner offered over Mara's own chat", InAppBannerController.state.banner.value)
            assertEquals("banners over Mara's own chat", 0, compose.bannerCount())
            assertEquals("message notifications", emptyList<String>(), messageNotifications())
        }
    }

    private fun awaitBannerBody(body: String) {
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            runCatching { compose.bannerTexts().lastOrNull() == body }.getOrDefault(false)
        }
    }

    private companion object {
        const val MARA_CHAT = "c-mara"
        const val DAD_CHAT = "c-dad"
        const val MARA = "Mara Okafor"
        const val MARA_NICKNAME = "Coach M"
    }
}
