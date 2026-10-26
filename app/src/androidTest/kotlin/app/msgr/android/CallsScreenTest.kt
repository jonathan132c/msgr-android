package app.msgr.android

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.calls.CallsTags
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.core.calls.TurnClient
import app.msgr.core.chatlist.ChatTimeFormatter
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-8.7-ANDROID, the Calls tab over the real shell and msgr.db: seeded history (through CallRecord.store, the
 * runtime's own write) renders every outcome with the resolved peer name, newest first by layout, the time, and a
 * duration only for a call that connected; no history is the empty state; a row opens its conversation; and each
 * callback button invokes the production call runtime exactly once with that row's peer and medium.
 */
@RunWith(AndroidJUnit4::class)
class CallsScreenTest {
    private val compose = createEmptyComposeRule()

    /** The relay for this test: records every request, so a TURN fetch proves CallRuntime.start ran. */
    private val relay = TlsRegistrationServer(emptyMap())

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(relay)
            .around(FreshMsgrDbRule())
            .around(FreshSettingsRule())
            .around(compose)

    private val base = System.currentTimeMillis() - 2 * HOUR_MS
    private val history = CallsFixture.history(base)

    private fun seed() = seedCalls(history, CallsFixture.mara, CallsFixture.ines)

    private fun seeded(callId: String) = history.single { it.record.callId == callId }

    private fun turnRequests(): Int = relay.recorded.count { it.path.orEmpty().endsWith(TurnClient.TURN_PATH) }

    @Test
    fun theHistoryShowsEveryOutcomeNewestFirstWithPeerTimeAndDuration() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.openCalls()
            compose.awaitNode(hasTestTag(CallsTags.LIST))
            val newestFirst = history.sortedByDescending { it.startedAt }.map { CallsTags.row(it.rowId) }
            compose.waitUntil(ASYNC_TIMEOUT_MS) { compose.tagsTopToBottom(ROW_PREFIX).size == history.size }
            assertEquals("rows top to bottom", newestFirst, compose.tagsTopToBottom(ROW_PREFIX))

            val formatter = ChatTimeFormatter()
            val expected =
                mapOf(
                    "missed" to ("Mara Okafor" to "Missed voice call"),
                    "declined" to ("Mara Okafor" to "Declined video call"),
                    "in-voice" to ("Ines Duarte" to "Incoming voice call"),
                    "out-video" to ("Mara Okafor" to "Outgoing video call"),
                    "unanswered" to ("Ines Duarte" to "Unanswered voice call"),
                )
            expected.forEach { (callId, line) ->
                val row = seeded(callId).rowId
                compose.onNode(hasTestTag(CallsTags.title(row)), useUnmergedTree = true).assertTextEquals(line.first)
                compose.onNode(hasTestTag(CallsTags.label(row)), useUnmergedTree = true).assertTextEquals(line.second)
                val time = formatter.format(seeded(callId).startedAt)
                compose.onNode(hasTestTag(CallsTags.time(row)), useUnmergedTree = true).assertTextEquals(time)
            }
            // Only a call that connected has a duration.
            compose
                .onNode(hasTestTag(CallsTags.duration(seeded("in-voice").rowId)), useUnmergedTree = true)
                .assertTextEquals("1:05")
            compose
                .onNode(hasTestTag(CallsTags.duration(seeded("out-video").rowId)), useUnmergedTree = true)
                .assertTextEquals("0:42")
            listOf("missed", "declined", "unanswered").forEach { callId ->
                compose
                    .onNode(hasTestTag(CallsTags.duration(seeded(callId).rowId)), useUnmergedTree = true)
                    .assertDoesNotExist()
            }
            // The callback buttons meet the 44dp touch target.
            compose
                .onNode(hasTestTag(CallsTags.voice(seeded("missed").rowId)))
                .assertHeightIsAtLeast(44.dp)
                .assertWidthIsAtLeast(44.dp)
        }
    }

    @Test
    fun noHistoryShowsTheEmptyStateAndNoRows() {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.openCalls()
            compose.awaitNode(hasTestTag(CallsTags.EMPTY))
            compose.onNode(hasTestTag(CallsTags.EMPTY)).assertExists()
            assertEquals("row nodes", 0, compose.onAllNodes(hasTestTagPrefix(ROW_PREFIX)).fetchSemanticsNodes().size)
            compose.onNode(hasTestTag(CallsTags.LIST)).assertDoesNotExist()
        }
    }

    @Test
    fun openingARowNavigatesToItsConversation() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.openCalls()
            val row = seeded("in-voice").rowId
            compose.awaitNode(hasTestTag(CallsTags.open(row)))
            compose.onNode(hasTestTag(CallsTags.open(row))).performClick()

            compose.awaitNode(hasTestTag(ConversationTags.ROOT))
            compose.awaitNode(heading("Ines Duarte"))
            compose.onNode(heading("Calls")).assertDoesNotExist()
        }
    }

    @Test
    fun theVoiceCallbackStartsTheRuntimeOnceForThatRowsPeer() = callBack(video = false)

    @Test
    fun theVideoCallbackStartsTheRuntimeOnceForThatRowsPeer() = callBack(video = true)

    /**
     * Taps a callback on Mara's outgoing video row — not the newest row, which is Ines's — and follows the production
     * path: CallLaunch → the call screen → CallRuntime.start. The local relay answers GET /calling/turn with 404, so
     * the start ends there (no offer can be made), after it has recorded the callee and the medium: exactly one TURN
     * fetch proves start ran exactly once.
     */
    private fun callBack(video: Boolean) {
        grantCallPermissions()
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.openCalls()
            val row = seeded("out-video").rowId
            val button = if (video) CallsTags.video(row) else CallsTags.voice(row)
            compose.awaitNode(hasTestTag(button))
            assertEquals("TURN fetches before the tap", 0, turnRequests())

            compose.onNode(hasTestTag(button)).performClick()

            compose.waitUntil(ASYNC_TIMEOUT_MS) { turnRequests() >= 1 }
            val view = callRuntime().state.value
            assertEquals("the callee", "Mara Okafor", view.peerTitle)
            assertEquals("the medium", video, view.cameraOn)
            // The failed start closes the call screen; back on the Calls tab, still one start.
            compose.awaitNode(heading("Calls"))
            compose.waitForIdle()
            assertEquals("TURN fetches (CallRuntime.start runs)", 1, turnRequests())
        }
    }

    private companion object {
        const val ROW_PREFIX = "calls.row."
    }
}
