package app.msgr.android

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.notify.InAppBannerTags
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-19.1-ANDROID AC3 on a device, every message over the fake relay and decrypted on this device: a muted direct
 * chat (ConversationDao's muted flag) never shows a banner; a muted group shows none for a message that does not
 * mention this user and one for a message that does. The group joins through the relay ([RelayGroup]: the admin's
 * groupKey, checked against GET /groups/{id}, and its SenderKeyDistributionMessage, both 1:1 PQXDH), then each group
 * text is a sender-key ciphertext tagged with the group id, opened by GroupReceiver's GroupCipher, which also derives
 * the mention from the decrypted `mentions`. Each "no banner" waits on the delivery's own signal — the chat-list
 * preview showing the new text — and is made non-vacuous by a banner the same launch does show.
 */
@RunWith(AndroidJUnit4::class)
class InAppBannerMuteTest {
    private val tenants = RelayGroup(GROUP, TENANTS_UNION, admin = Peer())
    private val mailbox = MailboxServer(routes = tenants::route)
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
    fun aMutedDirectChatShowsNoBannerWhileAnUnmutedOneDoes() {
        seedDirectChat(MARA, mara, "Mara Okafor", muted = true)
        seedDirectChat(DAD, dad, "Dad")
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow(MARA))
            val muted = uniqueText("muted")

            mailbox.deliverFrom(mara, muted)

            compose.awaitNode(hasText(muted, substring = true))
            assertEquals("banners for the muted chat", 0, compose.bannerCount())
            assertEquals("notifications", emptyList<String>(), messageNotifications())

            val unmuted = uniqueText("unmuted")
            mailbox.deliverFrom(dad, unmuted)
            compose.awaitBanner()
            compose.assertBanner("Dad", unmuted)
        }
    }

    @Test
    fun aMutedGroupShowsNoBannerUnlessTheMessageMentionsThisUser() {
        seedConversations(
            ConversationRow(id = GROUP, kind = ConversationKind.Group, title = TENANTS_UNION, muted = true),
        )
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow(GROUP))
            // The groupKey (checked against the relay's GET /groups/{id}) and the admin's sender key, both relayed.
            tenants.join(mailbox)
            assertEquals(
                "the group chat is still muted after the relayed groupKey",
                true,
                storedConversations().single { it.id == GROUP }.muted,
            )
            val plain = uniqueText("plain")

            tenants.deliver(mailbox, plain, mentionsSelf = false)

            compose.awaitNode(hasText(plain, substring = true))
            assertEquals("banners for a muted group's plain message", 0, compose.bannerCount())

            val mention = uniqueText("mention")
            tenants.deliver(mailbox, mention, mentionsSelf = true)

            compose.awaitBanner()
            compose.assertBanner(TENANTS_UNION, mention)
            assertEquals("notifications", emptyList<String>(), messageNotifications())
            compose.onNodeWithTag(InAppBannerTags.DISMISS).performClick()
            compose.awaitNoBanner()
        }
    }

    private companion object {
        const val MARA = "c-mara"
        const val DAD = "c-dad"
        const val GROUP = "6e7f3a10-5b2c-4d8e-9f01-2a3b4c5d6e7f"
        const val TENANTS_UNION = "Tenants Union"
    }
}
