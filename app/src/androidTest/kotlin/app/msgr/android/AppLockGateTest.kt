package app.msgr.android

import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.privacy.AppLockGate
import app.msgr.android.ui.privacy.PrivacyTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.privacy.OpenRetry
import app.msgr.core.settings.Settings
import app.msgr.core.settings.SettingsStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * MSGR-11.15-ANDROID: AppLockGate's settings open is retried on a bounded schedule, then the gate shows a
 * could-not-open surface with "Try again" — never the shell — and "Try again" restarts the open. Before the fix the
 * gate retried forever behind a blank surface, so LOCK_OPEN_FAILED never appeared.
 */
@RunWith(AndroidJUnit4::class)
class AppLockGateTest {
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(AppLockRule()).around(compose)

    /** An in-memory settings table, so the opener can succeed without msgr.db. */
    private class MemoryStorage : SettingsStorage {
        override val values = MutableStateFlow<Map<String, String?>>(emptyMap())

        override suspend fun put(
            key: String,
            value: String,
        ) = values.update { it + (key to value) }
    }

    @Volatile private var opens = false

    private val attempts = AtomicInteger()

    @Volatile private var shellComposed = false

    @Test
    fun aPersistentOpenFailureGivesUpWithTryAgainAndNeverShowsTheShell() {
        val settings = Settings(MemoryStorage())
        compose.setContent {
            MsgrTheme {
                AppLockGate(
                    open = {
                        attempts.incrementAndGet()
                        if (opens) settings else null
                    },
                ) {
                    SideEffect { shellComposed = true }
                    Text("shell")
                }
            }
        }

        // The backoff's delays run on the test's virtual clock, which waitUntil advances by only one frame per poll:
        // ~485 frames, which outlast the bound on a slow software-rendered emulator (CI). Advance the whole backoff at
        // once, then wait for the surface, bounded.
        compose.mainClock.advanceTimeBy(TOTAL_BACKOFF_MS)
        compose.waitUntil(GIVE_UP_TIMEOUT_MS) {
            compose.onAllNodes(hasTestTag(PrivacyTags.LOCK_OPEN_FAILED)).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals("opens before giving up: ${attempts.get()}", OpenRetry.MAX_FAILURES, attempts.get())
        assertFalse("the shell was composed while app_lock was unknown", shellComposed)

        opens = true
        compose.onNode(hasTestTag(PrivacyTags.LOCK_RETRY)).performClick()
        compose.awaitNode(hasText("shell"))
        assertEquals(
            "opens after Try again: ${attempts.get()}",
            OpenRetry.MAX_FAILURES + 1,
            attempts.get(),
        )
    }

    private companion object {
        const val GIVE_UP_TIMEOUT_MS = 30_000L

        /** Every wait OpenRetry schedules before giving up (about 7.75 s). */
        val TOTAL_BACKOFF_MS = (1 until OpenRetry.MAX_FAILURES).sumOf { checkNotNull(OpenRetry.delayAfter(it)) }
    }
}
