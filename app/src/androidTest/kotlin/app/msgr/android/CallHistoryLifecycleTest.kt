package app.msgr.android

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.calls.CallsTags
import app.msgr.core.calls.CallOutcome
import app.msgr.core.calls.CallRecord
import app.msgr.core.calls.CallState
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-8.7-ANDROID, lifecycle to storage: a call driven through the PRODUCTION call runtime (Messaging's CallRuntime,
 * fed signaling exactly as MessagingRuntime feeds it) leaves its history record through the runtime's own finish →
 * storeWork → CallRecord.store wiring into msgr.db. Repeated terminal callbacks — decline twice, hangup, the peer's
 * hangup — leave ONE record; storing it again after msgr.db is reopened (as a restarted process would, with the
 * runtime's in-memory guard gone) is refused; and the Calls tab shows it after an app restart without any reseeding.
 */
@RunWith(AndroidJUnit4::class)
class CallHistoryLifecycleTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshMsgrDbRule())
            .around(FreshSettingsRule())
            .around(NoCallLeftRule())
            .around(compose)

    /** Rings the runtime with [callId] from Mara, then fires every terminal callback it has, twice over. */
    private fun ringThenEndRepeatedly(callId: String) {
        seedConversations(CallsFixture.mara)
        val runtime = callRuntime()
        runtime.receive(CallsFixture.MARA_ACI, callOffer(callId))
        assertEquals("state after the offer", CallState.IncomingRinging, runtime.state.value.call.state)

        runtime.decline()
        runtime.decline()
        runtime.hangup()
        runtime.receive(CallsFixture.MARA_ACI, callHangup(callId))
        assertEquals("state after the callbacks", CallState.Ended, runtime.state.value.call.state)
    }

    @Test
    fun repeatedTerminalCallbacksLeaveOneRecordThatSurvivesReopeningTheStore() {
        ringThenEndRepeatedly(CALL_ID)

        val stored = awaitStoredCallHistory()
        assertEquals("records after the callbacks", 1, stored.size)
        val record = CallRecord.fromBody(stored.single().message.body)
        assertEquals("the record", CallRecord(CallOutcome.Declined, video = false, callId = CALL_ID), record)
        assertEquals("its conversation", CallsFixture.mara.id, stored.single().conversation.id)
        assertEquals("its sender (incoming)", CallsFixture.MARA_ACI, stored.single().message.senderAci)

        // A new process: msgr.db closed and opened afresh, the runtime's finishedCallId gone with the old one.
        closeMsgrDb()
        val again =
            runBlocking {
                withContext(MsgrDb.dispatcher) {
                    val messages = MsgrDb.get(targetContext()).messages
                    CallRecord.store(
                        messages,
                        CallsFixture.MARA_ACI,
                        SERVED_ACI,
                        outgoing = false,
                        checkNotNull(record),
                        System.currentTimeMillis(),
                        System.currentTimeMillis(),
                    )
                }
            }
        assertNull("the same call was stored again after reopening msgr.db", again)
        val reopened = storedCallHistory()
        assertEquals("records after reopening", listOf(stored.single().message.id), reopened.map { it.message.id })
    }

    @Test
    fun theCallsTabShowsTheRecordAfterAnAppRestartWithoutReseeding() {
        ringThenEndRepeatedly(RESTART_CALL_ID)
        val row = awaitStoredCallHistory().single().message.id
        closeMsgrDb()

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.openCalls()
            compose.awaitNode(hasTestTag(CallsTags.row(row)))
            compose
                .onNode(hasTestTag(CallsTags.label(row)), useUnmergedTree = true)
                .assertTextEquals("Declined voice call")
            compose.onNode(hasTestTag(CallsTags.title(row)), useUnmergedTree = true).assertTextEquals("Mara Okafor")

            // The activity recreated (a configuration change, or the system bringing it back): still there.
            scenario.recreate()
            compose.awaitNode(hasTestTag(CallsTags.row(row)))
        }
        assertEquals("records after the restart", 1, storedCallHistory().size)
    }

    private companion object {
        const val CALL_ID = "4a1d2c3b-8e7f-4a6b-9c5d-1e2f3a4b5c6d"
        const val RESTART_CALL_ID = "7b2e3d4c-9f8a-4b7c-8d6e-2f3a4b5c6d7e"
    }
}
