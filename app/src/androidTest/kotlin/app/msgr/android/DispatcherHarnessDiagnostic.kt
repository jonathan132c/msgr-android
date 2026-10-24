package app.msgr.android

import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
abstract class DispatcherHarnessDiagnostic(private val queued: Boolean) {
    @get:Rule
    val compose = createEmptyComposeRule(
        effectContext = if (queued) StandardTestDispatcher() else EmptyCoroutineContext,
    )

    private fun trace(event: String) = Log.i("DispatcherHarness", "queued=$queued $event")

    @Test
    fun minimalCompositionWithoutSecureWindow() {
        val watchdog = Executors.newSingleThreadScheduledExecutor()
        val dump = watchdog.schedule({
            trace("WATCHDOG real-time 45 seconds; no Compose clocks or state changed")
            Thread.getAllStackTraces().forEach { (thread, frames) ->
                trace("THREAD ${thread.name} state=${thread.state}")
                frames.forEach { trace("  at $it") }
            }
        }, 45, TimeUnit.SECONDS)
        try {
            trace("before ActivityScenario.launch")
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                trace("after launch; before onActivity")
                scenario.onActivity { activity ->
                    trace("before setContent")
                    activity.setContent {
                        BasicText("ready", Modifier.testTag("dispatcher-ready"))
                    }
                    trace("after setContent")
                }
                trace("after onActivity; before waitForIdle/root discovery")
                compose.waitForIdle()
                trace("after waitForIdle; before root assertion")
                compose.onNodeWithTag("dispatcher-ready").assertExists()
                trace("root assertion passed; before activity close")
            }
            trace("after activity close")
        } finally {
            dump.cancel(false)
            watchdog.shutdownNow()
        }
    }
}

@RunWith(AndroidJUnit4::class)
class DefaultDispatcherHarnessDiagnostic : DispatcherHarnessDiagnostic(false)

@RunWith(AndroidJUnit4::class)
class QueuedDispatcherHarnessDiagnostic : DispatcherHarnessDiagnostic(true)
