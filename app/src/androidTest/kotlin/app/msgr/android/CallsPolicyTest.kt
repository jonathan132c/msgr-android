package app.msgr.android

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.calls.CallsTags
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.core.calls.CallOutcome
import app.msgr.core.calls.CallRecord
import app.msgr.core.calls.TurnClient
import app.msgr.core.chatlist.ConversationRow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.state.IdentityKeyStore.Direction

/**
 * MSGR-8.7-ANDROID, the Calls tab keeps the existing security policy: a blocked contact's and a message request's rows
 * have their callbacks disabled (the conversation header's one rule, CallPolicy) and a tap on them starts nothing,
 * while an ordinary contact's are enabled; a callback to a peer whose changed safety number is unaccepted opens its
 * conversation instead of calling; with Block screenshots on, the Calls tab is FLAG_SECURE like every shell screen.
 * (App lock and the always-secure call screen: ReturnToCallBannerTest; call permissions: CallsPermissionTest.)
 */
@RunWith(AndroidJUnit4::class)
class CallsPolicyTest {
    private val compose = createEmptyComposeRule()
    private val relay = TlsRegistrationServer(emptyMap())

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(relay)
            .around(FreshMsgrDbRule())
            .around(FreshSettingsRule())
            .around(compose)

    private val blocked = CallsFixture.mara.copy(blocked = true)
    private val request = CallsFixture.ines.copy(request = true)
    private val open = CallsFixture.mara.copy(id = "zoe", peerAci = ZOE_ACI, title = "Zoe Park")
    private val at = System.currentTimeMillis() - HOUR_MS

    private fun missed(
        conversation: ConversationRow,
        callId: String,
        offset: Long,
    ) = CallsFixture.Seeded(
        conversation,
        outgoing = false,
        CallRecord(CallOutcome.Missed, false, callId = callId),
        at + offset,
    )

    private val calls =
        listOf(missed(blocked, "blocked", 0), missed(request, "request", 1_000), missed(open, "open", 2_000))

    private fun turnRequests(): Int = relay.recorded.count { it.path.orEmpty().endsWith(TurnClient.TURN_PATH) }

    @Test
    fun blockedAndRequestRowsCannotCallBackAndAnOrdinaryRowCan() {
        grantCallPermissions()
        seedCalls(calls, blocked, request, open)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.openCalls()
            calls.forEach { compose.awaitNode(hasTestTag(CallsTags.row(it.rowId))) }

            listOf(calls[0], calls[1]).forEach { refused ->
                compose.onNode(hasTestTag(CallsTags.voice(refused.rowId))).assertIsNotEnabled()
                compose.onNode(hasTestTag(CallsTags.video(refused.rowId))).assertIsNotEnabled()
                compose.onNode(hasTestTag(CallsTags.voice(refused.rowId))).performClick()
            }
            compose.waitForIdle()
            compose.onNode(heading("Calls")).assertExists()
            assertEquals("TURN fetches after tapping refused callbacks", 0, turnRequests())

            compose.onNode(hasTestTag(CallsTags.voice(calls[2].rowId))).assertIsEnabled()
            compose.onNode(hasTestTag(CallsTags.video(calls[2].rowId))).assertIsEnabled()
        }
    }

    /**
     * A peer whose changed safety number is not yet accepted is not called back: the tap opens that conversation, where
     * the accept gate is, and no call starts (no TURN fetch) — the header's rule. Permissions are held, so the missing
     * fetch is the redirect's doing, not a permission prompt's.
     */
    @Test
    fun aCallbackToAPeerWithAnUnacceptedSafetyNumberOpensItsConversationInstead() {
        grantCallPermissions()
        seedCalls(calls, blocked, request, open)
        val address = SignalProtocolAddress(ZOE_ACI, 1)
        val flagged =
            runBlocking {
                MsgrDb.get(targetContext()).withStore {
                    it.saveIdentity(address, IdentityKeyPair.generate().publicKey)
                    // A changed key accepted for receiving is stored FLAGGED, as a decrypt from Zoe's new install would.
                    it.isTrustedIdentity(address, IdentityKeyPair.generate().publicKey, Direction.RECEIVING)
                    it.isFlagged(ZOE_ACI)
                }
            }
        assertTrue("Zoe's changed key is not flagged", flagged)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.openCalls()
            val voice = CallsTags.voice(calls[2].rowId)
            compose.awaitNode(hasTestTag(voice))
            compose.onNode(hasTestTag(voice)).assertIsEnabled().performClick()

            compose.awaitNode(hasTestTag(ConversationTags.SAFETY_NUMBER_GATE))
            compose.awaitNode(heading("Zoe Park"))
            compose.waitForIdle()
            compose.onNode(heading("Calls")).assertDoesNotExist()
            assertEquals("TURN fetches after the redirected callback", 0, turnRequests())
        }
    }

    @Test
    fun theCallsTabIsSecureWhileBlockScreenshotsIsOn() {
        runBlocking { privacySettings().setBlockScreenshots(true) }
        seedCalls(calls, blocked, request, open)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.openCalls()
            compose.awaitNode(hasTestTag(CallsTags.LIST))
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                var secure = false
                scenario.onActivity { secure = it.isWindowSecure() }
                secure
            }
        }
    }

    private companion object {
        const val ZOE_ACI = "00000000-0000-4000-8000-0000000000d0"
    }
}
