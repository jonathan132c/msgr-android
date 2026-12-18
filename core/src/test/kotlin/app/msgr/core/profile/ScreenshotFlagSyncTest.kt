package app.msgr.core.profile

import app.msgr.core.settings.PrivacySettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onSubscription
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-33.6-ANDROID: [ScreenshotFlagSync.follow] is the primary-only trigger. Unconfined, so each emission is delivered
 * inside the write that caused it and no wait is needed.
 */
class ScreenshotFlagSyncTest {
    private val privacy = MutableStateFlow(PrivacySettings())
    private val reported = mutableListOf<Boolean>()

    @Suppress("InjectDispatcher") // deliberate: Unconfined makes the follower synchronous with each write
    private fun <T> scoped(block: (CoroutineScope) -> T): T {
        val scope = CoroutineScope(Dispatchers.Unconfined + Job())
        return try {
            block(scope)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `the primary reports at start and on each change, once per distinct value`() = scoped { scope ->
        ScreenshotFlagSync.follow(privacy, 1, { reported += it }, scope)

        privacy.value = privacy.value.copy(blockScreenshots = true)
        privacy.value = privacy.value.copy(blockScreenshots = true, readReceipts = false)
        privacy.value = privacy.value.copy(blockScreenshots = false)

        assertEquals(listOf(false, true, false), reported, "reported values")
    }

    @Test
    fun `a linked device never even collects the settings`() = scoped { scope ->
        var subscriptions = 0
        val counting = privacy.onSubscription { subscriptions++ }

        val job = ScreenshotFlagSync.follow(counting, 2, { reported += it }, scope)
        privacy.value = privacy.value.copy(blockScreenshots = true)

        assertEquals(0, subscriptions, "subscriptions by a linked device")
        assertEquals(emptyList<Boolean>(), reported, "a linked device reported")
        assertEquals(true, job.isCompleted, "the linked follower's job is already over")
    }
}
