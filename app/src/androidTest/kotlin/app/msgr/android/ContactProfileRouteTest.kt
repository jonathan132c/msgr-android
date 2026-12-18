package app.msgr.android

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.contact.ContactProfileTags
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.TimerTags
import app.msgr.android.ui.safety.SafetyNumberTags
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SignalProtocolAddress

/**
 * MSGR-18.1-ANDROID on a device, through the production wiring: MainActivity over the app's real msgr.db and
 * messaging runtime, the chat list's row, the conversation header and the contact profile's rows, with a recording
 * TLS relay standing in for msgr-server. Every step waits on its own node or on the stored value it should change —
 * the muted and blocked flags read back from msgr.db, the verified flag from the identity store, the block request
 * from the relay's recording — never on a sleep.
 */
@RunWith(AndroidJUnit4::class)
class ContactProfileRouteTest {
    private val compose = createEmptyComposeRule()

    /** Answers the block-list writes the way msgr-server does (204); every other request gets the default 404. */
    private val relay =
        TlsRegistrationServer(
            mapOf(
                "PUT $BLOCK_PATH" to MockResponse().setResponseCode(204),
                "DELETE $BLOCK_PATH" to MockResponse().setResponseCode(204),
            ),
        )

    // Same order as SafetyNumberScreenTest: the database is reset before the credentials are seeded, never after. The
    // relay sits inside the credentials rule so its MsgrHttp override wins over the rule's default local relay.
    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(relay)
            .around(FreshSettingsRule())
            .around(compose)

    private val mara = IdentityKeyPair.generate()

    /** Mara's conversation (no timer, so the row starts at Off) and her key on record. */
    private fun seed(withProfile: Boolean = true) {
        seedConversations(ConversationFixture.conversation().copy(expireTimerSeconds = 0))
        runBlocking {
            val db = MsgrDb.get(targetContext())
            db.withStore { it.saveIdentity(SignalProtocolAddress(ConversationFixture.MARA_ACI, 1), mara.publicKey) }
            if (withProfile) {
                withContext(MsgrDb.dispatcher) {
                    db.profiles.setContactProfile(ConversationFixture.MARA_ACI, PROFILE_NAME, null, null, 1L)
                    db.profiles.recordUsername(ConversationFixture.MARA_ACI, USERNAME)
                }
            }
        }
    }

    private fun stored() = storedConversations().single { it.id == "mara" }

    private fun isVerified(): Boolean = runBlocking {
        MsgrDb.get(targetContext()).withStore { it.isVerified(ConversationFixture.MARA_ACI) }
    }

    /** From the chat list into Mara's conversation, then the header's avatar and name block. */
    private fun openProfile() {
        compose.awaitNode(chatRow("mara"))
        compose.onNode(chatRow("mara")).performClick()
        compose.awaitNode(hasTestTag(ConversationTags.OPEN_PROFILE))
        compose.onNodeWithTag(ConversationTags.OPEN_PROFILE).tapHeaderAvatar()
        compose.awaitNode(hasTestTag(ContactProfileTags.ROOT))
    }

    private fun row(
        tag: String,
        text: String,
    ): SemanticsMatcher = hasTestTag(tag) and hasText(text, substring = true)

    private fun top(tag: String): Dp = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot().top

    /** AC1 and the moved entry point: the header opens the contact profile, never Verify safety number itself. */
    @Test
    fun theHeaderOpensTheContactProfileWithTheNameDetailsActionsAndRowsInTheArtboardOrder() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            openProfile()

            compose.onNodeWithTag(SafetyNumberTags.DIGITS).assertDoesNotExist()
            compose.onNodeWithTag(SafetyNumberTags.VERIFIED_SWITCH).assertDoesNotExist()
            compose.awaitNode(row(ContactProfileTags.USERNAME, USERNAME))
            compose.onNode(hasTestTag(ContactProfileTags.TITLE) and hasText(PROFILE_NAME)).assertIsDisplayed()
            compose.onNode(row(ContactProfileTags.PROFILE_NAME, PROFILE_NAME)).assertExists()
            listOf(ContactProfileTags.MESSAGE, ContactProfileTags.VOICE, ContactProfileTags.VIDEO).forEach {
                compose.onNodeWithTag(it).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            }
            val order =
                listOf(
                    ContactProfileTags.AVATAR,
                    ContactProfileTags.TITLE,
                    ContactProfileTags.MESSAGE,
                    ContactProfileTags.PROFILE_NAME,
                    ContactProfileTags.USERNAME,
                    ContactProfileTags.TIMER,
                    // MSGR-33.9-ANDROID: "Require screenshot blocking" sits right below "Disappearing messages".
                    ContactProfileTags.SCREENSHOTS,
                    ContactProfileTags.VERIFY,
                    ContactProfileTags.MUTE,
                    ContactProfileTags.BLOCK,
                )
            val tops = order.map(::top)
            order.zipWithNext().zip(tops.zipWithNext()).forEach { (tags, ys) ->
                val (above, below) = tags
                assertTrue("$above (${ys.first}) is not above $below (${ys.second})", ys.first < ys.second)
            }
        }
    }

    /** AC1's boundary: with no profile name or username known, both rows are absent rather than blank. */
    @Test
    fun withNoProfileNameOrUsernameKnownBothRowsAreHidden() {
        seed(withProfile = false)
        ActivityScenario.launch(MainActivity::class.java).use {
            openProfile()

            compose.awaitNode(hasTestTag(ContactProfileTags.TITLE) and hasText("Mara Okafor"))
            compose.onNodeWithTag(ContactProfileTags.PROFILE_NAME).assertDoesNotExist()
            compose.onNodeWithTag(ContactProfileTags.USERNAME).assertDoesNotExist()
            compose.onNodeWithTag(ContactProfileTags.VERIFY).assertExists()
        }
    }

    /** AC2 and the updated safety-number path: Verify is reached through the profile, and its switch shows on return. */
    @Test
    fun markingVerifiedOnTheVerifyScreenShowsVerifiedAndTheTitleCheckOnReturn() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openProfile()
            compose.awaitNode(row(ContactProfileTags.VERIFY, "Not verified"))
            compose.onNodeWithTag(ContactProfileTags.VERIFIED_CHECK).assertDoesNotExist()

            compose.onNodeWithTag(ContactProfileTags.VERIFY).performScrollTo().performClick()
            compose.awaitNode(hasTestTag(SafetyNumberTags.DIGITS))
            compose.awaitNode(hasTestTag(SafetyNumberTags.VERIFIED_SWITCH) and isEnabled())
            compose.onNodeWithTag(SafetyNumberTags.VERIFIED_SWITCH).performScrollTo().performClick()
            compose.waitUntil(ASYNC_TIMEOUT_MS) { isVerified() }
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }

            compose.awaitNode(row(ContactProfileTags.VERIFY, "Verified") and !hasText("Not verified", substring = true))
            compose.awaitNode(hasTestTag(ContactProfileTags.VERIFIED_CHECK))
            assertTrue("the identity store's verified flag", isVerified())
        }
    }

    /** AC3: Mute flips the STORED flag (and back), and a 1-week pick on the Timer screen shows on return. */
    @Test
    fun muteFlipsTheStoredFlagAndA1WeekTimerPickReads1WeekOnReturn() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openProfile()
            compose.awaitNode(row(ContactProfileTags.MUTE, "Off"))
            assertFalse("Mara starts muted", stored().muted)

            compose.onNodeWithTag(ContactProfileTags.MUTE).performScrollTo().performClick()
            compose.waitUntil(ASYNC_TIMEOUT_MS) { stored().muted }
            compose.awaitNode(row(ContactProfileTags.MUTE, "On"))
            compose.onNodeWithTag(ContactProfileTags.MUTE).performClick()
            compose.waitUntil(ASYNC_TIMEOUT_MS) { !stored().muted }
            compose.awaitNode(row(ContactProfileTags.MUTE, "Off"))

            compose.onNode(row(ContactProfileTags.TIMER, "Off")).assertExists()
            compose.onNodeWithTag(ContactProfileTags.TIMER).performScrollTo().performClick()
            val week = hasTestTag(TimerTags.option(WEEK))
            compose.awaitNode(week and isEnabled())
            compose.onNode(week).performScrollTo().performClick()
            compose.awaitNode(week and isSelected())
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }

            compose.awaitNode(row(ContactProfileTags.TIMER, "1 week"))
            assertEquals("stored timer", WEEK, stored().expireTimerSeconds)
        }
    }

    /**
     * AC4 against the recording relay: Cancel sends nothing and blocks nothing; confirming sends exactly one PUT
     * /v1/accounts/blocks/{aci} through the existing block flow, stores the flag and relabels the button; Unblock
     * sends the DELETE and restores the label.
     */
    @Test
    fun blockAfterConfirmingGoesThroughTheExistingFlowAndTheButtonReadsUnblock() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            openProfile()
            compose.awaitNode(row(ContactProfileTags.BLOCK, "Block Mara"))
            compose.onNodeWithTag(ContactProfileTags.BLOCK).assertHeightIsAtLeast(48.dp)

            compose.onNodeWithTag(ContactProfileTags.BLOCK).performScrollTo().performClick()
            compose.awaitNode(hasTestTag(ContactProfileTags.BLOCK_CANCEL))
            compose.onNodeWithTag(ContactProfileTags.BLOCK_CANCEL).performClick()
            compose.waitForIdle()
            assertEquals("requests after Cancel", 0, blockRequests("PUT"))
            assertFalse("blocked after Cancel", stored().blocked)

            compose.onNodeWithTag(ContactProfileTags.BLOCK).performScrollTo().performClick()
            compose.awaitNode(hasTestTag(ContactProfileTags.BLOCK_CONFIRM))
            compose.onNodeWithTag(ContactProfileTags.BLOCK_CONFIRM).assertHeightIsAtLeast(48.dp).performClick()
            compose.waitUntil(ASYNC_TIMEOUT_MS) { stored().blocked }
            compose.awaitNode(row(ContactProfileTags.BLOCK, "Unblock Mara"))
            assertEquals("block requests", 1, blockRequests("PUT"))

            compose.onNodeWithTag(ContactProfileTags.BLOCK).performScrollTo().performClick()
            compose.waitUntil(ASYNC_TIMEOUT_MS) { !stored().blocked }
            compose.awaitNode(row(ContactProfileTags.BLOCK, "Block Mara"))
            assertEquals("unblock requests", 1, blockRequests("DELETE"))
            assertEquals("block requests after Unblock", 1, blockRequests("PUT"))
        }
    }

    private fun blockRequests(method: String): Int = relay.recorded.count { it.method == method && it.path == "/v1$BLOCK_PATH" }

    private companion object {
        const val PROFILE_NAME = "Mara Okafor"
        const val USERNAME = "mara.42"
        const val WEEK = 604_800
        const val BLOCK_PATH = "/accounts/blocks/${ConversationFixture.MARA_ACI}"
    }
}
