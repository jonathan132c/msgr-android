package app.msgr.android

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.safety.SafetyNumberActions
import app.msgr.android.ui.safety.SafetyNumberAvailability
import app.msgr.android.ui.safety.SafetyNumberRoute
import app.msgr.android.ui.safety.SafetyNumberScreen
import app.msgr.android.ui.safety.SafetyNumberTags
import app.msgr.android.ui.safety.SafetyNumberUiState
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.safety.SafetyNumbers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SignalProtocolAddress
import java.util.Base64

/**
 * MSGR-2.6-ANDROID AC2 (and the digits half of AC1) on a device: SafetyNumberRoute over the app's real msgr.db and
 * messaging runtime, with Mara's identity key on record. The camera is replaced through the route's scanner slot,
 * which hands payloads to the same callback ML Kit would. Mara's own code shows the match state; the same code one
 * byte off shows the mismatch state and leaves the verified flag exactly as it was, from either starting value.
 * The route is mounted directly here; how the user reaches it — the contact profile's Verify safety number row since
 * MSGR-18.1-ANDROID, no longer the conversation header — is driven end to end in ContactProfileRouteTest.
 */
@RunWith(AndroidJUnit4::class)
class SafetyNumberScreenTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    // The database is reset BEFORE the credentials are seeded, never after. The previous test's runtime leaves
    // background work (pre-key refresh, outbox, envelope prune) running; when the seeded identity sat in the
    // preferences while the old msgr.db was still open, that work's withStore adopted it into the OLD database and
    // removed it from the preferences, the reset then deleted that database, and this test's msgr.db opened with no
    // identity in key_meta: safetyNumber failed and the digits never appeared (the AC2 flake). Seeded last, the
    // identity can only be adopted into the database this test uses.
    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(compose)

    private val mara = IdentityKeyPair.generate()

    @Volatile
    private var scanned: ((String) -> Unit)? = null

    /** What Mara's phone shows: the code computed with her as the local side. */
    private val marasCode: String by lazy {
        SafetyNumbers.compute(ConversationFixture.MARA_ACI, mara.publicKey, SERVED_ACI, seededIdentity.publicKey).qrPayload
    }

    @Before
    fun seed() {
        seedConversations(ConversationFixture.conversation())
        runBlocking {
            MsgrDb.get(targetContext()).withStore {
                it.saveIdentity(SignalProtocolAddress(ConversationFixture.MARA_ACI, 1), mara.publicKey)
            }
        }
    }

    private fun isVerified(): Boolean = runBlocking {
        MsgrDb.get(targetContext()).withStore { it.isVerified(ConversationFixture.MARA_ACI) }
    }

    private fun setVerified(verified: Boolean) = runBlocking {
        MsgrDb.get(targetContext()).withStore { it.setVerified(ConversationFixture.MARA_ACI, mara.publicKey.serialize(), verified) }
    }

    private fun show(conversationId: String = "mara") {
        compose.setContent {
            MsgrTheme {
                SafetyNumberRoute(
                    conversationId = conversationId,
                    onBack = {},
                    lifecycleOwner = ProcessLifecycleOwner.get(),
                    scanner = { onScanned -> scanned = onScanned },
                )
            }
        }
        if (conversationId == "mara") compose.awaitNode(hasTestTag(SafetyNumberTags.DIGITS))
    }

    /** Taps Scan, waits for the viewfinder slot to be composed, and hands it [payload] as a read QR code. */
    private fun scan(payload: String) {
        scanned = null
        compose.onNodeWithTag(SafetyNumberTags.SCAN).performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { scanned != null }
        val callback = checkNotNull(scanned)
        compose.runOnUiThread { callback(payload) }
    }

    private fun oneByteOff(payload: String): String {
        val bytes = Base64.getDecoder().decode(payload)
        bytes[bytes.lastIndex] = (bytes[bytes.lastIndex].toInt() xor 0x01).toByte()
        return Base64.getEncoder().encodeToString(bytes)
    }

    @Test
    fun theDigitsAreThePinnedComputationInTwelveGroupsUnderFlagSecure() {
        show()

        val expected =
            SafetyNumbers.compute(SERVED_ACI, seededIdentity.publicKey, ConversationFixture.MARA_ACI, mara.publicKey)
        expected.groups.forEachIndexed { index, group ->
            compose.onNodeWithTag(SafetyNumberTags.group(index)).assertTextEquals(group)
        }
        compose.onNodeWithTag(SafetyNumberTags.QR).assertExists()
        compose.onNodeWithTag(SafetyNumberTags.INTRO).assertIsDisplayed()
        var secure = false
        compose.runOnUiThread {
            secure = (compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        }
        assertTrue("the safety-number screen must hold FLAG_SECURE", secure)
    }

    @Test
    fun scanningMarasOwnCodeShowsTheMatchStateAndDoesNotVerify() {
        show()

        scan(marasCode)

        compose.awaitNode(hasTestTag(SafetyNumberTags.MATCH))
        compose.onNodeWithTag(SafetyNumberTags.MISMATCH).assertDoesNotExist()
        assertFalse("a matching scan marked Mara verified", isVerified())
    }

    @Test
    fun aCodeOneByteOffShowsTheMismatchStateAndLeavesUnverifiedUnverified() {
        show()

        scan(oneByteOff(marasCode))

        compose.awaitNode(hasTestTag(SafetyNumberTags.MISMATCH))
        compose.onNodeWithTag(SafetyNumberTags.MATCH).assertDoesNotExist()
        assertFalse("a mismatching scan changed verified (was false)", isVerified())
    }

    @Test
    fun aCodeOneByteOffShowsTheMismatchStateAndLeavesVerifiedVerified() {
        assertTrue("could not seed Mara as verified", setVerified(true))
        show()

        scan(oneByteOff(marasCode))

        compose.awaitNode(hasTestTag(SafetyNumberTags.MISMATCH))
        assertTrue("a mismatching scan changed verified (was true)", isVerified())
    }

    @Test
    fun cancelClosesTheViewfinderAndScanCanBeTappedAgain() {
        show()

        compose.onNodeWithTag(SafetyNumberTags.SCAN).performClick()
        compose.awaitNode(hasTestTag(SafetyNumberTags.SCAN_CANCEL))
        compose.onNodeWithTag(SafetyNumberTags.SCAN).assertDoesNotExist()

        compose.onNodeWithTag(SafetyNumberTags.SCAN_CANCEL).performClick()
        compose.awaitNode(hasTestTag(SafetyNumberTags.SCAN))
        compose.onNodeWithTag(SafetyNumberTags.SCAN_CANCEL).assertDoesNotExist()
        compose.onNodeWithTag(SafetyNumberTags.MATCH).assertDoesNotExist()
        compose.onNodeWithTag(SafetyNumberTags.MISMATCH).assertDoesNotExist()

        scan(marasCode)
        compose.awaitNode(hasTestTag(SafetyNumberTags.MATCH))
    }

    @Test
    fun theSwitchMarksTheKeyVerifiedAndTheChatListDerivesTheBadge() {
        show()
        // MSGR-3.20-ANDROID: the runtime also seeds the account's Note to Self row, which is never verified.
        val mara = { storedConversations().single { it.kind != ConversationKind.Self } }
        assertFalse("Mara starts verified", mara().verified)

        compose.onNodeWithTag(SafetyNumberTags.VERIFIED_SWITCH).performClick()

        compose.waitUntil(ASYNC_TIMEOUT_MS) { isVerified() }
        compose.waitUntil(ASYNC_TIMEOUT_MS) { mara().verified }
    }

    @Test
    fun whileTheNumberIsComputedTheScreenShowsASpinnerNotABlank() {
        // The stateless screen in its Loading state: the route's read is too fast to catch deterministically.
        compose.setContent {
            MsgrTheme {
                SafetyNumberScreen(
                    state = SafetyNumberUiState(title = "Mara Okafor", availability = SafetyNumberAvailability.Loading),
                    actions = NoSafetyNumberActions,
                    scanner = {},
                )
            }
        }

        compose.onNodeWithTag(SafetyNumberTags.LOADING).assertIsDisplayed()
        compose.onNodeWithTag(SafetyNumberTags.INTRO).assertDoesNotExist()
        compose.onNodeWithTag(SafetyNumberTags.UNAVAILABLE).assertDoesNotExist()
        compose.onNodeWithTag(SafetyNumberTags.DIGITS).assertDoesNotExist()
        compose.onNodeWithTag(SafetyNumberTags.SCAN).assertIsNotEnabled()
    }

    @Test
    fun aPeerWithNoKeyOnRecordExplainsThereIsNoNumberYet() {
        seedConversations(ConversationFixture.conversation(STRANGER).copy(peerAci = STRANGER_ACI))

        show(STRANGER)

        compose.awaitNode(hasTestTag(SafetyNumberTags.UNAVAILABLE))
        compose.onNodeWithTag(SafetyNumberTags.INTRO).assertDoesNotExist()
        compose.onNodeWithTag(SafetyNumberTags.LOADING).assertDoesNotExist()
        compose.onNodeWithTag(SafetyNumberTags.DIGITS).assertDoesNotExist()
        compose.onNodeWithTag(SafetyNumberTags.QR).assertDoesNotExist()
        compose.onNodeWithTag(SafetyNumberTags.SCAN).assertIsNotEnabled()
        compose.onNodeWithTag(SafetyNumberTags.VERIFIED_SWITCH).assertIsNotEnabled()
    }

    private object NoSafetyNumberActions : SafetyNumberActions {
        override fun onBack() = Unit

        override fun onScan() = Unit

        override fun onCancelScan() = Unit

        override fun onVerifiedChange(verified: Boolean) = Unit
    }

    private companion object {
        /** A conversation whose peer never wrote: no identity key on record (MSGR-11.23-ANDROID). */
        const val STRANGER = "stranger"
        const val STRANGER_ACI = "00000000-0000-4000-8000-0000000000c3"
    }
}
