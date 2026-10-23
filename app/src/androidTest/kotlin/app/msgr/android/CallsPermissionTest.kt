package app.msgr.android

import android.Manifest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.call.CallTags
import app.msgr.android.ui.calls.CallsTags
import app.msgr.core.calls.CallOutcome
import app.msgr.core.calls.CallRecord
import app.msgr.core.calls.TurnClient
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-8.7-ANDROID, a Calls-tab callback keeps the existing call-permission behavior: starting from the Calls tab with
 * the microphone (and camera) not yet granted, the callback opens the call screen, which asks for exactly what the
 * call needs before anything is placed. Denied, no call starts (no TURN fetch) and the screen closes back to the
 * Calls tab; allowed, the call is placed once, like a callback with the permissions already held (CallsScreenTest).
 */
@RunWith(AndroidJUnit4::class)
class CallsPermissionTest {
    private val compose = createEmptyComposeRule()
    private val relay = TlsRegistrationServer(emptyMap())
    private val prompt = CallPermissionPromptRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(relay)
            .around(FreshMsgrDbRule())
            .around(FreshSettingsRule())
            .around(prompt)
            .around(compose)

    private val call =
        CallsFixture.Seeded(
            CallsFixture.mara,
            outgoing = false,
            CallRecord(CallOutcome.Missed, false, callId = "permission"),
            System.currentTimeMillis() - HOUR_MS,
        )

    private fun turnRequests(): Int = relay.recorded.count { it.path.orEmpty().endsWith(TurnClient.TURN_PATH) }

    /** Opens the Calls tab, taps [call]'s callback and waits (bounded) for the call screen's permission request. */
    private fun tapCallbackAndAwaitThePrompt(video: Boolean) {
        seedCalls(listOf(call), CallsFixture.mara)
        compose.openCalls()
        val button = if (video) CallsTags.video(call.rowId) else CallsTags.voice(call.rowId)
        compose.awaitNode(hasTestTag(button))
        assertEquals("permission requests before the tap", 0, prompt.requests.size)

        compose.onNode(hasTestTag(button)).performClick()

        compose.waitUntil(ASYNC_TIMEOUT_MS) { prompt.requests.isNotEmpty() }
    }

    @Test
    fun aDeniedMicrophoneStartsNoCallAndTheCallScreenClosesBackToTheCallsTab() {
        ActivityScenario.launch(MainActivity::class.java).use {
            tapCallbackAndAwaitThePrompt(video = false)
            assertEquals("asked for", listOf(listOf(Manifest.permission.RECORD_AUDIO)), prompt.requests.toList())

            compose.awaitCallsTabAfterTheCallScreen()
            compose.waitForIdle()
            assertEquals("TURN fetches after the denial (no call placed)", 0, turnRequests())
            assertEquals("permission requests", 1, prompt.requests.size)
        }
    }

    @Test
    fun aDeniedVideoCallbackAsksForTheMicrophoneAndCameraAndStartsNoCall() {
        ActivityScenario.launch(MainActivity::class.java).use {
            tapCallbackAndAwaitThePrompt(video = true)
            assertEquals(
                "asked for",
                listOf(listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)),
                prompt.requests.toList(),
            )

            compose.awaitCallsTabAfterTheCallScreen()
            compose.waitForIdle()
            assertEquals("TURN fetches after the denial (no call placed)", 0, turnRequests())
        }
    }

    /**
     * Allowed at the prompt: the call is placed for that row's peer and medium. The relay answers GET /calling/turn
     * with 404, so the start ends after its one TURN fetch, the signal that CallRuntime.start ran exactly once.
     */
    @Test
    fun anAllowedPromptPlacesTheCallbackOnce() {
        prompt.grantOnAsk = true
        ActivityScenario.launch(MainActivity::class.java).use {
            tapCallbackAndAwaitThePrompt(video = true)

            compose.waitUntil(ASYNC_TIMEOUT_MS) { turnRequests() >= 1 }
            val view = callRuntime().state.value
            assertEquals("the callee", "Mara Okafor", view.peerTitle)
            assertEquals("the medium", true, view.cameraOn)
            compose.awaitCallsTabAfterTheCallScreen()
            compose.waitForIdle()
            assertEquals("TURN fetches (CallRuntime.start runs once)", 1, turnRequests())
            assertEquals("permission requests", 1, prompt.requests.size)
        }
    }

    /** Waits (bounded) until the call screen is gone and the Calls tab is back: the screen's own close. */
    private fun ComposeTestRule.awaitCallsTabAfterTheCallScreen() = waitUntil(ASYNC_TIMEOUT_MS) {
        onAllNodes(hasTestTag(CallTags.TITLE)).fetchSemanticsNodes().isEmpty() &&
            onAllNodes(heading("Calls")).fetchSemanticsNodes().isNotEmpty()
    }
}
