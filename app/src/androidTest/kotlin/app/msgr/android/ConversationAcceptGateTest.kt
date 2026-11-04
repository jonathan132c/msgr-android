package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.SqlCipherProtocolStore
import app.msgr.android.ui.conversation.ConversationRoute
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.theme.MsgrTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.state.IdentityKeyStore.Direction
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * MSGR-11.23-ANDROID nit 2, on a device: ConversationRoute over the app's real msgr.db and messaging runtime. Mara's
 * key changes (flagged), the accept gate rises, then her key changes AGAIN before the user taps Accept. Accept must
 * name the key the gate was raised for, so acceptIdentity refuses the newer one and the gate stays; with no second
 * change, Accept accepts the flagged key and the composer returns.
 */
@RunWith(AndroidJUnit4::class)
class ConversationAcceptGateTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    // Same order as SafetyNumberScreenTest: the database is reset before the credentials are seeded, never after.
    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(compose)

    private val maraAddress = SignalProtocolAddress(ConversationFixture.MARA_ACI, 1)
    private val firstKey = IdentityKeyPair.generate().publicKey
    private val flaggedKey = IdentityKeyPair.generate().publicKey
    private val newerKey = IdentityKeyPair.generate().publicKey

    /** Counts emissions of the conversation row: acceptNewSafetyNumber bumps it once the store call returned. */
    private val conversationReads = AtomicInteger()
    private val watcher = CoroutineScope(Dispatchers.Default)

    @Before
    fun seed() {
        seedConversations(ConversationFixture.conversation())
        withStore {
            it.saveIdentity(maraAddress, firstKey)
            // A changed key accepted for receiving is stored FLAGGED, as a decrypt from Mara's new install would.
            it.isTrustedIdentity(maraAddress, flaggedKey, Direction.RECEIVING)
        }
        assertTrue("Mara's changed key is not flagged", isFlagged())
        watcher.launch { conversationDao().conversation("mara").collect { conversationReads.incrementAndGet() } }
    }

    @After
    fun stopWatching() = watcher.cancel()

    private fun <T> withStore(block: (SqlCipherProtocolStore) -> T): T = runBlocking {
        MsgrDb.get(targetContext()).withStore(block)
    }

    private fun isFlagged(): Boolean = withStore { it.isFlagged(ConversationFixture.MARA_ACI) }

    private fun keyOnRecord(): ByteArray = withStore { checkNotNull(it.getIdentity(maraAddress)).serialize() }

    /** Where the route navigated (MSGR-18.1-ANDROID): "safety" for Verify safety number, "profile" for the profile. */
    private val opened = CopyOnWriteArrayList<String>()

    private fun show() {
        compose.setContent {
            MsgrTheme {
                ConversationRoute(
                    conversationId = "mara",
                    lifecycle = ProcessLifecycleOwner.get().lifecycle,
                    onBack = {},
                    onOpenSafetyNumber = { opened += "safety" },
                    onOpenContactProfile = { opened += "profile" },
                )
            }
        }
        compose.awaitNode(hasTestTag(ConversationTags.ACCEPT_SAFETY_NUMBER))
    }

    /**
     * MSGR-18.1-ANDROID: the changed-identity banner stays in the conversation, unchanged — its View still opens Verify
     * safety number directly — while the header, which used to open Verify, now opens the contact profile.
     */
    @Test
    fun theBannersViewStillOpensVerifyWhileTheHeaderOpensTheContactProfile() {
        show()

        compose.onNode(hasText("View") and hasClickAction()).performClick()
        compose.waitForIdle()
        assertEquals("after the banner's View", listOf("safety"), opened.toList())

        compose.onNodeWithTag(ConversationTags.OPEN_PROFILE).tapHeaderAvatar()
        compose.waitForIdle()
        assertEquals("after the header", listOf("safety", "profile"), opened.toList())
        assertTrue("opening Verify or the profile accepted Mara's changed key", isFlagged())
        compose.onNodeWithTag(ConversationTags.SAFETY_NUMBER_GATE).assertExists()
    }

    /** Taps Accept and waits for the runtime's own signal that the accept call returned: the conversation re-read. */
    private fun tapAcceptAndAwaitTheStoreCall() {
        val before = conversationReads.get()
        compose.onNodeWithTag(ConversationTags.ACCEPT_SAFETY_NUMBER).performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { conversationReads.get() > before }
    }

    @Test
    fun acceptNamesTheKeyTheGateWasRaisedForSoAKeyThatChangedAgainIsRefused() {
        show()
        // Mara's key changes again while the gate is on screen; nothing in the conversation re-reads it.
        withStore { it.isTrustedIdentity(maraAddress, newerKey, Direction.RECEIVING) }
        assertArrayEquals("the key on record did not move on", newerKey.serialize(), keyOnRecord())

        tapAcceptAndAwaitTheStoreCall()

        assertTrue("a key the user was never shown was accepted", isFlagged())
        compose.onNodeWithTag(ConversationTags.SAFETY_NUMBER_GATE).assertExists()
        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).assertDoesNotExist()
    }

    @Test
    fun acceptingTheKeyTheGateWasRaisedForClearsTheGate() {
        show()

        compose.onNodeWithTag(ConversationTags.ACCEPT_SAFETY_NUMBER).performClick()

        compose.waitUntil(ASYNC_TIMEOUT_MS) { !isFlagged() }
        compose.awaitNode(hasTestTag(ConversationTags.COMPOSER_FIELD))
        assertArrayEquals("the accepted key is not the flagged one", flaggedKey.serialize(), keyOnRecord())
        assertFalse("Mara still flagged after accepting", isFlagged())
    }
}
