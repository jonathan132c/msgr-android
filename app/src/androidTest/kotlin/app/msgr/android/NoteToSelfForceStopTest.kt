package app.msgr.android

import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.MsgrSettingsStore
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.registration.DeviceCredentials
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-3.20-ANDROID AC1's "persists across an app restart" over a REAL `am force-stop` (NoteToSelfFlowTest proves the
 * rest in one process, where Messaging, OutboxRunner and every other singleton survive its activity relaunch).
 * scripts/device/force_stop_relaunch.py drives the halves from the host, `am force-stop app.msgr.android` between:
 *
 * 1. `stage` — a registered, onboarded account on a fresh msgr.db opens Note to Self from the chat list, sends a text,
 *    waits for the stored row to be Sent and its "HH:mm · Sent" bubble, publishes its pid, then holds the conversation
 *    open until the host force-stops this very process. Nothing is cleared.
 * 2. `verify` — in the new process (a different pid): Chats shows the one Note to Self row with the text as its preview,
 *    read from msgr.db by this process; opening it shows the same message with its Sent meta line; the stored row is
 *    still Sent; and nothing re-sent it (no PUT /messages reached this process's relay).
 *
 * Each half runs only under `-e msgr.forceStop <half>`; the gate's ordinary instrumented phase skips both. Both relays
 * are local TLS servers answering 404, so no real host is reached; every wait is on a node or stored row, bounded.
 */
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class)
class NoteToSelfForceStopTest {
    // Queue background state resumptions; the main test clock drains composition before activity teardown.
    private val compose = createEmptyComposeRule(effectContext = StandardTestDispatcher())
    private val stageRelay = TlsRegistrationServer(emptyMap())
    private val verifyRelay = TlsRegistrationServer(emptyMap())

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(ForceStopPhaseRule())
            .around(CleanupAfterVerifyRule(pidFile()))
            .around(PhaseRelayRule(stage = stageRelay, verify = verifyRelay))
            .around(AppLockRule())
            .around(compose)

    private val noteToSelf: SemanticsMatcher = hasText(ChatListFormat.NOTE_TO_SELF)

    private fun await(
        signal: String,
        matcher: SemanticsMatcher,
    ) {
        try {
            compose.awaitNode(matcher)
        } catch (timeout: ComposeTimeoutException) {
            throw AssertionError("$signal not shown within $ASYNC_TIMEOUT_MS ms", timeout)
        }
    }

    private fun selfRows(): List<ConversationRow> = storedConversations().filter { it.kind == ConversationKind.Self }

    private fun storedMessages(id: String): List<MessageRow> = runBlocking {
        MsgrDb.get(targetContext()).messages.observeMessages(id, MESSAGE_LIMIT).first()
    }

    /** The message row of [id] holding [body] and the outgoing meta line "HH:mm · Sent". */
    private fun sentBubble(
        id: String,
        body: String,
    ): SemanticsMatcher = hasTestTag(ConversationTags.message(id)) and
        hasAnyDescendant(hasTextMatching(Regex("""\d\d:\d\d · Sent"""))) and
        hasAnyDescendant(hasText(body, substring = true))

    @Test
    fun stage() {
        credentialStore().clear()
        credentialStore().save(
            DeviceCredentials(SERVED_ACI, 1, "seeded-device-password"),
            seededIdentity.serialize(),
            4242,
        )
        check(credentialStore().markOnboardingComplete()) { "onboarding flag not committed" }
        MsgrSettingsStore.get(targetContext()).clearForTest()
        runBlocking { withContext(MsgrDb.dispatcher) { MsgrDb.deleteForTest(targetContext()) } }
        pidFile().delete()
        val sendLabel = targetContext().getString(R.string.conversation_send)
        ActivityScenario.launch(MainActivity::class.java).use {
            await("Chats", heading("Chats"))
            await("Note to Self row", noteToSelf)
            val row = checkNotNull(selfRows().singleOrNull()) { "not one kind-self row: ${storedConversations()}" }
            compose.onNode(chatRow(row.id) and noteToSelf).performClick()
            await("composer", hasTestTag(ConversationTags.COMPOSER_FIELD))
            compose.onNode(hasTestTag(ConversationTags.COMPOSER_FIELD)).performTextInput(BODY)
            await("send button", hasContentDescription(sendLabel) and hasClickAction())
            compose.onNode(hasContentDescription(sendLabel) and hasClickAction()).performClick()
            // The outbox's first attempt is due 1 s after enqueue, but this is the first process on a cold-booted,
            // freshly cleared emulator (first msgr.db open, first pre-key generation under the protocol lock), so the
            // wait on the stored row's own status is bounded more loosely; a timeout names what was stored.
            try {
                compose.waitUntil(SEND_TIMEOUT_MS) {
                    storedMessages(row.id).any { it.body == BODY && it.status == MessageStatus.Sent }
                }
            } catch (timeout: ComposeTimeoutException) {
                throw AssertionError("not Sent within $SEND_TIMEOUT_MS ms: ${storedMessages(row.id)}", timeout)
            }
            val sent = storedMessages(row.id).single { it.body == BODY }
            await("Sent bubble before the force-stop", sentBubble(sent.id, BODY))
            // The host reads this pid, checks `pidof` lists it, and force-stops the app with the conversation open.
            publishPidAndAwaitForceStop(pidFile())
        }
    }

    @Test
    fun verify() {
        stagedPidOfAnotherProcess(pidFile())
        ActivityScenario.launch(MainActivity::class.java).use {
            await("Chats after force-stop and relaunch", heading("Chats"))
            val row = checkNotNull(selfRows().singleOrNull()) { "not one kind-self row after the force-stop: ${storedConversations()}" }
            await("Note to Self row previewing the text", chatRow(row.id) and noteToSelf and hasText(BODY))
            assertEquals("the chat-list row's stored preview after the force-stop", BODY, row.previewText)
            val stored = storedMessages(row.id).single { it.body == BODY }
            assertEquals("stored status after the force-stop: $stored", MessageStatus.Sent, stored.status)
            assertEquals("sender", SERVED_ACI, stored.senderAci)

            compose.onNode(chatRow(row.id) and noteToSelf).performClick()
            await("Sent bubble after the force-stop", sentBubble(stored.id, BODY))
        }
        val resent = verifyRelay.recorded.filter { it.method == "PUT" && it.path.orEmpty().startsWith("/v1/messages") }
        assertEquals("message sends after the relaunch", emptyList<String>(), resent.map { "${it.method} ${it.path}" })
    }

    private companion object {
        const val BODY = "Pick up the dry cleaning before Friday"
        const val MESSAGE_LIMIT = 50
        const val SEND_TIMEOUT_MS = 60_000L

        fun pidFile() = forceStopPidFile("msgr-3-20-force-stop.pid")
    }
}
