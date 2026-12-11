package app.msgr.android

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.device.MsgrSettingsStore
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * MSGR-31.7-ANDROID, the SIGNAL behind AC2: the unit tests prove what the fetch does with an answer, this proves the
 * answer is ever asked for. Launching MainActivity (a registered device, so a credential exists) must make MsgrApp's
 * foreground observer send GET /v1/config with the device's Basic credential to the relay, and the relay's
 * `media.hdDefault: true` must then be stored in the local settings. Each wait is on the effect itself — the relay's
 * own record of the request, then the stored value — bounded and named, never a sleep. Red with the observer's
 * registration line removed from MsgrApp: no request arrives within the bound.
 */
@RunWith(AndroidJUnit4::class)
class CameraHdDefaultLaunchTest {
    private val relay =
        MailboxServer { request ->
            if (request.method == "GET" && request.path == "/v1/config") {
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"media":{"hdDefault":true}}""")
            } else {
                null
            }
        }

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(relay)
            .around(FreshSettingsRule())

    @Test
    fun launchingTheAppFetchesTheConfigWithTheDeviceCredentialAndStoresTheHdDefault() {
        assertNull("a stored default before any launch", MsgrSettingsStore.get(targetContext()).mediaHdDefault())
        awaitProcessBackground()

        ActivityScenario.launch(MainActivity::class.java).use {
            val asked = relay.awaitReceived { it.startsWith("GET /v1/config") }
            assertTrue("no GET /v1/config reached the relay within $ASYNC_TIMEOUT_MS ms: ${relay.received}", asked)
            val request = relay.received.first { it.startsWith("GET /v1/config") }
            // OkHttp's Headers.toString redacts the value ("authorization: ██"), so the header's presence is the proof.
            val credential = request.lowercase().lines().any { it.startsWith("authorization:") }
            assertTrue("the request carried no device credential: $request", credential)

            val deadline = System.currentTimeMillis() + ASYNC_TIMEOUT_MS
            while (storedDefault() != true && System.currentTimeMillis() < deadline) Thread.sleep(POLL_MS)
            val stored = storedDefault()
            assertTrue("the fetched default was not stored within $ASYNC_TIMEOUT_MS ms: $stored", stored == true)
        }
    }

    /**
     * The trigger is the PROCESS foreground (ProcessLifecycleOwner ON_START), and ON_STOP is dispatched only 700 ms after
     * the previous test class's activity stopped. Launched inside that window, MainActivity starts no new foreground and
     * nothing is asked for. Waits for the process's own ON_STOP (bounded, named) so this launch is a real foreground.
     */
    private fun awaitProcessBackground() {
        val stopped = CountDownLatch(1)
        val observer =
            object : DefaultLifecycleObserver {
                override fun onStop(owner: LifecycleOwner) = stopped.countDown()
            }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var foreground = false
        instrumentation.runOnMainSync {
            val lifecycle = ProcessLifecycleOwner.get().lifecycle
            foreground = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            if (foreground) lifecycle.addObserver(observer)
        }
        if (!foreground) return
        val left = stopped.await(ASYNC_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        instrumentation.runOnMainSync { ProcessLifecycleOwner.get().lifecycle.removeObserver(observer) }
        assertTrue("the process did not leave the foreground within $ASYNC_TIMEOUT_MS ms before the launch", left)
    }

    private fun storedDefault(): Boolean? = MsgrSettingsStore.get(targetContext()).mediaHdDefault()

    private companion object {
        const val POLL_MS = 50L
    }
}
