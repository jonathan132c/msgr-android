package app.msgr.android

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.notify.InAppBannerTags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-19.1-ANDROID AC1 and AC2 on a device, through the production path: MainActivity over msgr.db, a peer's PQXDH
 * ciphertext served by the TLS relay stand-in, decrypted on this device by the drain, handed to MessageNotifier with
 * the activity resumed, and drawn by the banner host above the shell. Every wait is bounded and keyed on its own
 * signal (the banner node, the transcript row, the conversation screen), never a sleep; the banner's 4 s life is on a
 * pinned clock so no wait can outlive it.
 */
@RunWith(AndroidJUnit4::class)
class InAppBannerFlowTest {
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

    /**
     * AC1: within 500 ms of the message arriving from the relay, Mara's banner with the text; no notification; a tap
     * opens her chat.
     */
    @Test
    fun onTheChatListAMessageShowsTheBannerInsteadOfANotificationAndATapOpensTheConversation() {
        seedDirectChat(MARA, mara, "Mara Okafor")
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow(MARA))
            mailbox.awaitLaunchPreKeyRefresh()
            val body = uniqueText("coffee")

            // The AC's bound, measured from the relay serving the ciphertext (its arrival on the device) to the banner
            // first composed: the fetch, the decrypt, the store, MessageNotifier and the banner host all inside it.
            val latency = mailbox.deliverMeasuredFrom(mara, body, compose)

            assertTrue(
                "banner shown ${latency.servedToShownMs} ms after the relay served the message " +
                    "(bound $BANNER_WITHIN_MS ms; $latency)",
                latency.servedToShownMs in 0..BANNER_WITHIN_MS,
            )
            compose.assertBanner("Mara Okafor", body)
            assertEquals("message notifications while the banner shows", emptyList<String>(), messageNotifications())

            compose.onNodeWithTag(InAppBannerTags.OPEN).performClick()

            compose.awaitNode(hasTestTag(ConversationTags.ROOT))
            compose.awaitNode(hasText(body))
            compose.awaitNoBanner()
            assertEquals("message notifications after the tap", emptyList<String>(), messageNotifications())
        }
    }

    /** AC2: in Mara's own conversation the message lands in the transcript and no banner shows. */
    @Test
    fun inTheOpenConversationTheMessageLandsInTheTranscriptWithNoBanner() {
        seedDirectChat(MARA, mara, "Mara Okafor")
        seedDirectChat(DAD, dad, "Dad")
        ActivityScenario.launch(MainActivity::class.java).use {
            // Non-vacuous: in this same launch a message from Dad on the chat list does show a banner.
            compose.awaitNode(chatRow(MARA))
            mailbox.deliverFrom(dad, uniqueText("dad"))
            compose.awaitBanner()
            compose.onNodeWithTag(InAppBannerTags.DISMISS).performClick()
            compose.awaitNoBanner()

            compose.onNode(chatRow(MARA)).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.ROOT))
            val body = uniqueText("open-chat")

            mailbox.deliverFrom(mara, body)

            // The delivery's own signal: the message row in Mara's transcript (only the transcript can draw it here).
            compose.awaitNode(hasText(body))
            assertEquals("banners over Mara's own conversation", 0, compose.bannerCount())
            assertTrue("notifications: ${messageNotifications()}", messageNotifications().isEmpty())
        }
    }

    /** AC2: in Dad's conversation, Mara's message shows Mara's banner over it. */
    @Test
    fun inADifferentConversationTheBannerStillShows() {
        seedDirectChat(MARA, mara, "Mara Okafor")
        seedDirectChat(DAD, dad, "Dad")
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow(DAD))
            compose.onNode(chatRow(DAD)).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.ROOT))
            val body = uniqueText("over-dad")

            mailbox.deliverFrom(mara, body)

            compose.awaitBanner()
            compose.assertBanner("Mara Okafor", body)
            compose.onNodeWithTag(ConversationTags.ROOT).assertExists()
        }
    }

    private companion object {
        const val MARA = "c-mara"
        const val DAD = "c-dad"

        /** AC1: the banner is shown within 500 ms of the message's arrival on the device. */
        const val BANNER_WITHIN_MS = 500L
    }
}
