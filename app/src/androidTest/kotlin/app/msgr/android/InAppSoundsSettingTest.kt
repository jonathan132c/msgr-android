package app.msgr.android

import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isOff
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.messaging.Messaging
import app.msgr.android.notify.MessageSounds
import app.msgr.android.ui.privacy.PrivacyTags
import app.msgr.core.settings.SettingKeys
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-20.4-ANDROID over MainActivity and a fresh msgr.db. AC1: the In-app sounds switch reads on on a fresh install;
 * turned off from the Privacy screen it is still off after the activity is gone and msgr.db closed and reopened, as a
 * new process sees it (the value lives in the SQLCipher settings table). And the production binding end to end: with
 * the chat list showing, a peer's message decrypted on this device plays no tone while the switch is off, and — in the
 * same process, no relaunch — the next one plays message_incoming once after it is turned back on. Every step waits on
 * its own signal (the stored row, the runtime build, the follower's value, the drain's return), never a sleep.
 */
@RunWith(AndroidJUnit4::class)
class InAppSoundsSettingTest {
    private val mailbox = MailboxServer()
    private val sounds = RecordingSoundsRule(soundsEnabled = MessageSounds::inAppSoundsOn)
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(mailbox)
            .around(FreshSettingsRule())
            .around(InAppBannerRule())
            .around(sounds)
            .around(compose)

    private val mara = Peer()

    @Test
    fun aFreshInstallReadsOnAndTurnedOffItIsStillOffAfterARelaunch() {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.openPrivacy()
            compose.awaitNode(hasTestTag(PrivacyTags.IN_APP_SOUNDS) and isEnabled())
            assertEquals("stored row on a fresh install", null, storedRow())
            compose.onNode(hasTestTag(PrivacyTags.IN_APP_SOUNDS)).performScrollTo().assertIsOn()

            compose.tapPrivacyRow(PrivacyTags.IN_APP_SOUNDS)

            // The write's own signal: the row in msgr.db's settings table, then the switch drawn from it.
            compose.waitUntil(ASYNC_TIMEOUT_MS) { storedRow() == "false" }
            compose.awaitNode(hasTestTag(PrivacyTags.IN_APP_SOUNDS) and isOff())
        }

        // The restart: the activity is gone and msgr.db closed, so the next launch reopens it as a new process would.
        closeMsgrDb()
        val reread = runBlocking { msgrDb().privacy.privacy.first().inAppSounds }
        assertFalse("in_app_sounds after reopening msgr.db: $reread", reread)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.openPrivacy()
            compose.awaitNode(hasTestTag(PrivacyTags.IN_APP_SOUNDS) and isEnabled())
            compose.onNode(hasTestTag(PrivacyTags.IN_APP_SOUNDS)).performScrollTo().assertIsOff()
        }
    }

    @Test
    fun offSilencesAnArrivalOnTheChatListAndBackOnTheNextArrivalPlaysOnceWithoutARelaunch() {
        seedDirectChat(MARA, mara, "Mara Okafor")
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow(MARA))
            // The completion signal of the runtime build, which follows msgr.db's in_app_sounds (Messaging.build).
            assertNotNull("no messaging runtime", runBlocking { Messaging.get(targetContext()) })

            runBlocking { privacySettings().setInAppSounds(false) }
            compose.waitUntil(ASYNC_TIMEOUT_MS) { !MessageSounds.inAppSoundsOn() }
            mailbox.deliverFrom(mara, uniqueText("sounds-off"))

            assertEquals("incoming tones with the switch off", 0, sounds.incoming.get())

            runBlocking { privacySettings().setInAppSounds(true) }
            compose.waitUntil(ASYNC_TIMEOUT_MS) { MessageSounds.inAppSoundsOn() }
            // Past the incoming window, so only the switch could silence the next arrival.
            sounds.time.addAndGet(WINDOW_PASSED_MS)
            mailbox.deliverFrom(mara, uniqueText("sounds-on"))

            assertEquals("incoming tones after turning it back on", 1, sounds.incoming.get())
            assertEquals("outgoing tones", 0, sounds.outgoing.get())
            assertEquals("the stored row after turning it back on", "true", storedRow())
        }
    }

    /** msgr.db's stored in_app_sounds row, or null while none was ever written. */
    private fun storedRow(): String? = runBlocking {
        msgrDb().settings.values.first()[SettingKeys.IN_APP_SOUNDS]
    }

    private companion object {
        const val MARA = "c-mara"

        /** Moves the pinned clock past the incoming window. */
        const val WINDOW_PASSED_MS = 5_000L
    }
}
