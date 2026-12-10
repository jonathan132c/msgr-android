package app.msgr.android

import android.util.Base64
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.privacy.PrivacyTags
import app.msgr.core.profile.AvatarChange
import app.msgr.core.profile.ProfileFlags
import app.msgr.core.profile.PublishResult
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-33.6-ANDROID, the SIGNAL end to end (a handler is proven by its own tests; this proves its input arrives), over a
 * local relay that keeps a stored flag when a PUT omits it ([ProfileRelayRule], as MSGR-33.2-SERVER does).
 *
 * Reading: client A — :core's publisher in a second identity — publishes its profile and then a flag; the app's own
 * ProfileRuntime fetches it with the key A shared, stores it in msgr.db, and the chat list's dot for A appears for true,
 * disappears for false, for a flag the relay later tampers with or drops, and comes back — each without leaving the
 * screen. The dot only shows under MsgrNavHost's provider, so a build that never provides it goes red here.
 *
 * Publishing: the app, a primary device, sends a PUT /v1/profile at launch whose flagsCiphertext opens (with its own
 * profile key) to true, and Privacy's real "Block screenshots" switch then sends one that opens to false, and to true
 * again — the relay's own recording, not a stand-in for it.
 */
@RunWith(AndroidJUnit4::class)
class ProfileScreenshotFlagFlowTest {
    private val relay = ProfileRelayRule()
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(relay)
            .around(FreshMsgrDbRule())
            .around(FreshSettingsRule())
            .around(FreshAvatarsRule())
            .around(compose)

    private val ada = ProfileClientA(relay, ADA)
    private var conversationId = ""

    @Before
    fun seedConversation() {
        conversationId = runBlocking { conversationDao().createOrOpenDirect(ADA) }
    }

    private fun runtime(): MessagingRuntime = checkNotNull(runBlocking { Messaging.get(targetContext()) }) { "no runtime" }

    private fun fetchAda() = runtime().profiles.fetch(ADA)

    private fun flagPuts() = relay.seen.filter { it.isFlagPublish }

    /** What a PUT's flagsCiphertext opens to under the app's own profile key. */
    private fun opensTo(put: SeenRequest): Boolean? {
        val sealed = Base64.decode(JSONObject(String(put.body)).getString("flagsCiphertext"), Base64.NO_WRAP)
        return ProfileFlags.open(onMsgrDb { it.profiles.selfProfileKey() }, sealed)
    }

    @Test
    fun aPeersFlagServedByTheRelayShowsAndClearsTheDotLiveWithoutReopeningTheScreen() {
        assertEquals("A's publish", PublishResult.Published, ada.publish(AvatarChange.Keep))
        assertEquals("A's flag", PublishResult.Published, ada.publishFlags(true))
        assertTrue("B stored A's key as new", onMsgrDb { it.profiles.setContactProfileKey(ADA, ada.profileKey) })
        val dot = ChatListTags.screenshotDot(conversationId)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow(conversationId))

            fetchAda()
            compose.awaitDot(dot)
            compose.assertDotAtTopLeft("relay true", dot, ChatListTags.avatar(conversationId))

            assertEquals("A's flag false", PublishResult.Published, ada.publishFlags(false))
            fetchAda()
            compose.awaitNoDot(dot)

            assertEquals("A's flag true again", PublishResult.Published, ada.publishFlags(true))
            fetchAda()
            compose.awaitDot(dot)

            // The relay serves a flag this key does not open: unreadable, so the stale true is cleared.
            val tampered = ProfileFlags.seal(ada.profileKey, true)
            tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 1).toByte()
            relay.flags[ADA] = Base64.encodeToString(tampered, Base64.NO_WRAP)
            fetchAda()
            compose.awaitNoDot(dot)

            assertEquals("A's flag true once more", PublishResult.Published, ada.publishFlags(true))
            fetchAda()
            compose.awaitDot(dot)

            // The relay drops the flag altogether: absent, so none.
            relay.flags.remove(ADA)
            fetchAda()
            compose.awaitNoDot(dot)
        }
    }

    @Test
    fun theAppPublishesItsFlagAtLaunchAndEachTimeBlockScreenshotsChanges() {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(ASYNC_TIMEOUT_MS) { flagPuts().isNotEmpty() }
            assertEquals("the launch publish, screenshots allowed by default", true, opensTo(flagPuts().first()))
            compose.openPrivacy()

            compose.tapPrivacyRow(PrivacyTags.BLOCK_SCREENSHOTS)
            compose.waitUntil(ASYNC_TIMEOUT_MS) { flagPuts().size >= 2 }
            assertEquals("Block screenshots switched on", false, opensTo(flagPuts()[1]))

            compose.tapPrivacyRow(PrivacyTags.BLOCK_SCREENSHOTS)
            compose.waitUntil(ASYNC_TIMEOUT_MS) { flagPuts().size >= 3 }
            assertEquals("Block screenshots switched off again", true, opensTo(flagPuts()[2]))
            assertEquals("the relay's stored flag for the app's account", true, storedFlag())
        }
    }

    /** The flag the relay now holds for the app's own account, opened with the app's profile key. */
    private fun storedFlag(): Boolean? {
        val sealed = Base64.decode(checkNotNull(relay.flags[SERVED_ACI]) { "the relay holds no flag" }, Base64.NO_WRAP)
        return ProfileFlags.open(onMsgrDb { it.profiles.selfProfileKey() }, sealed)
    }

    private companion object {
        const val ADA = "0c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5e"
    }
}
