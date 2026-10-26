package app.msgr.android

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.privacy.AppLockController
import app.msgr.android.ui.call.CallTags
import app.msgr.android.ui.calls.CallsTags
import app.msgr.android.ui.privacy.PrivacyTags
import app.msgr.core.calls.CallState
import app.msgr.core.calls.TurnClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-8.7-ANDROID, return to call: while the production runtime's call rings, the shell's banner is on top of every
 * tab — laid out above the tab's own content — and survives the app going to the background and back; tapping it
 * shows THAT call (same callId, still ringing) without a new start: no TURN fetch, so no offer. An explicit end (the
 * peer's hangup) removes it, as does the app lock, which also hides the Calls tab. The call screen it opens is
 * FLAG_SECURE even with Block screenshots off.
 */
@RunWith(AndroidJUnit4::class)
class ReturnToCallBannerTest {
    private val compose = createEmptyComposeRule()
    private val relay = TlsRegistrationServer(emptyMap())

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(relay)
            .around(AppLockRule())
            .around(FreshMsgrDbRule())
            .around(FreshSettingsRule())
            .around(NoCallLeftRule())
            .around(compose)

    private val banner = hasTestTag(CallsTags.RETURN_BANNER)

    private fun turnRequests(): Int = relay.recorded.count { it.path.orEmpty().endsWith(TurnClient.TURN_PATH) }

    /**
     * Rings this device with [CALL_ID] from Mara through the production runtime, and waits for the banner. Mara's
     * conversation is seeded first unless [seeded] says a test already stored it (a second upsert would replace it).
     */
    private fun ring(seeded: Boolean = false) {
        if (!seeded) seedConversations(CallsFixture.mara)
        callRuntime().receive(CallsFixture.MARA_ACI, callOffer(CALL_ID))
        compose.awaitNode(banner)
    }

    /** The banner's bottom edge is at or above the top of the tab's heading: it is laid out, not drawn over. */
    private fun assertBannerAbove(title: String) {
        val bannerBounds = compose.onNode(banner).fetchSemanticsNode().boundsInRoot
        val headingBounds = compose.onNode(heading(title)).fetchSemanticsNode().boundsInRoot
        assertTrue(
            "banner $bannerBounds overlaps the $title heading $headingBounds",
            bannerBounds.bottom <= headingBounds.top,
        )
    }

    @Test
    fun theBannerFollowsTabsAndBackgroundAndReturnsToTheSameCallWithoutANewOffer() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.awaitNode(heading("Chats"))
            ring()
            assertBannerAbove("Chats")

            compose.openCalls()
            compose.awaitNode(banner)
            assertBannerAbove("Calls")
            compose.onNode(tabNode("Settings")).performClick()
            compose.awaitNode(heading("Settings"))
            compose.awaitNode(banner)
            assertBannerAbove("Settings")

            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            compose.awaitNode(banner)

            val before = callRuntime().state.value.call
            compose.onNode(banner).performClick()

            compose.awaitNode(hasTestTag(CallTags.TITLE))
            compose.awaitGone(banner)
            val after = callRuntime().state.value.call
            assertEquals("the call returned to", before.callId, after.callId)
            assertEquals("its state", CallState.IncomingRinging, after.state)
            assertEquals("its start", before.startedAt, after.startedAt)
            assertEquals("TURN fetches (a new start would make one)", 0, turnRequests())
            // The flag is set from the call screen's effect after its first frame: wait for it, bounded.
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                var secure = false
                scenario.onActivity { secure = it.isWindowSecure() }
                secure
            }
        }
    }

    @Test
    fun thePeersHangupRemovesTheBanner() {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(heading("Chats"))
            ring()

            callRuntime().receive(CallsFixture.MARA_ACI, callHangup(CALL_ID))

            compose.awaitGone(banner)
            assertEquals("state after the hangup", CallState.Ended, callRuntime().state.value.call.state)
        }
    }

    @Test
    fun theAppLockHidesTheBannerAndTheCallsTab() {
        seedCalls(CallsFixture.history(System.currentTimeMillis() - HOUR_MS), CallsFixture.mara, CallsFixture.ines)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.openCalls()
            compose.awaitNode(hasTestTag(CallsTags.LIST))
            ring(seeded = true)
            compose.onNode(hasTestTag(CallsTags.LIST)).assertExists()

            AppLockController.lock.lockNow()

            compose.awaitNode(hasTestTag(PrivacyTags.LOCK_VIEW))
            compose.awaitGone(banner)
            compose.onNode(hasTestTag(CallsTags.LIST)).assertDoesNotExist()
            compose.onNode(heading("Calls")).assertDoesNotExist()
        }
    }

    private companion object {
        const val CALL_ID = "2c3d4e5f-6a7b-4c8d-9e0f-1a2b3c4d5e6f"
    }
}
