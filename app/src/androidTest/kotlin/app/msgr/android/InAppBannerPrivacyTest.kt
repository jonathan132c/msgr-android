package app.msgr.android

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.privacy.AppLockController
import app.msgr.android.ui.privacy.PrivacyTags
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-19.1-ANDROID AC5 on a device over the fake relay: with notification previews off the banner is titled with the
 * conversation's name and reads "New message", and the delivered text appears in NO property of any node of the
 * banner's semantics subtree (texts, content descriptions — "Open <name>" included — and state descriptions); with the
 * app lock requiring authentication no banner is shown, the lock view is what is on screen, and nothing is posted.
 */
@RunWith(AndroidJUnit4::class)
class InAppBannerPrivacyTest {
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
            // The fake device prompt refuses, so the lock view stays up until the test unlocks.
            .around(AppLockRule())
            .around(banner)
            .around(compose)

    private val mara = Peer()
    private val newMessage = targetContext().getString(R.string.notification_new_message)

    @Test
    fun previewsOffShowTheNameAndNewMessageAndTheTextIsNowhereInTheBanner() {
        seedDirectChat(MARA, mara, "Mara Okafor")
        runBlocking { msgrDb().privacy.setNotificationPreviews(false) }
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow(MARA))
            val body = uniqueText("secret")

            mailbox.deliverFrom(mara, body)

            compose.awaitBanner()
            compose.assertBanner("Mara Okafor", newMessage)
            val strings = compose.bannerStrings()
            assertTrue("the banner's semantics carry nothing: $strings", strings.isNotEmpty())
            val leaked = strings.filter { body in it }
            assertEquals("message text in the banner's semantics: $leaked", emptyList<String>(), leaked)
        }
    }

    @Test
    fun withTheAppLockRequiringAuthenticationNoBannerIsShown() {
        seedDirectChat(MARA, mara, "Mara Okafor")
        runBlocking { msgrDb().privacy.setAppLock(true) }
        ActivityScenario.launch(MainActivity::class.java).use {
            // The first app_lock value locks at once (AppLock.onFirstSetting): the lock view replaces the shell.
            compose.awaitNode(hasTestTag(PrivacyTags.LOCK_VIEW))
            val body = uniqueText("locked")

            mailbox.deliverFrom(mara, body)

            // The delivery's own signal: the message was decrypted and stored in Mara's chat.
            assertEquals("chat the message landed in", MARA, conversationOf(mara).first)
            compose.waitForIdle()
            assertEquals("banners over the lock view", 0, compose.bannerCount())
            compose.onNode(hasTestTag(PrivacyTags.LOCK_VIEW)).assertExists()
            assertEquals("notifications while locked and resumed", emptyList<String>(), messageNotifications())

            // Non-vacuous: once unlocked (as a successful device prompt does), the same launch shows the next banner.
            compose.runOnIdle { AppLockController.lock.onAuthSucceeded() }
            compose.awaitNode(chatRow(MARA))
            val after = uniqueText("unlocked")
            mailbox.deliverFrom(mara, after)
            compose.awaitBanner()
            compose.assertBanner("Mara Okafor", after)
        }
    }

    private companion object {
        const val MARA = "c-mara"
    }
}
