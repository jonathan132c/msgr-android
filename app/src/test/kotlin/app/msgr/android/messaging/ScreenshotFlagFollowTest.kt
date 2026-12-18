package app.msgr.android.messaging

import app.msgr.core.settings.Settings
import app.msgr.core.settings.SettingsStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * MSGR-33.6-ANDROID AC2's trigger: the runtime's settings follower hands Block screenshots to the publisher on the
 * primary device at launch and on every change, a linked device never, over the production
 * [followMessagingSettings] and a real [Settings] whose storage re-emits on each write like msgr.db's SettingsDao.
 * Each step waits on the callback's
 * own signal (a queue the callback fills), never a sleep, so a follower that cached its first read, or one that skipped
 * the launch call, goes red.
 */
class ScreenshotFlagFollowTest {
    private class MapStorage : SettingsStorage {
        val rows = MutableStateFlow<Map<String, String?>>(emptyMap())
        val collections = AtomicInteger()
        override val values: Flow<Map<String, String?>> =
            flow {
                collections.incrementAndGet()
                emitAll(rows)
            }

        override suspend fun put(
            key: String,
            value: String,
        ) = rows.update { it + (key to value) }
    }

    private val followerJob = SupervisorJob()
    private val scope = CoroutineScope(followerJob + Dispatchers.Default)
    private val storage = MapStorage()
    private val settings = Settings(storage)
    private val seen = LinkedBlockingQueue<Boolean>()

    @AfterEach
    fun stopFollowing() {
        runBlocking { withTimeout(BOUND_MS) { followerJob.cancelAndJoin() } }
    }

    private fun follow(deviceId: Int) = runBlocking {
        withTimeout(BOUND_MS) { followMessagingSettings(settings, scope, deviceId) { seen.put(it) } }
    }

    private fun next(): Boolean? = seen.poll(BOUND_MS, TimeUnit.MILLISECONDS)

    @Test
    fun `the primary device reports the stored value at launch and every toggle after it, on one subscription`() {
        follow(deviceId = 1)

        assertEquals(false, next(), "launch: Block screenshots defaults off")
        runBlocking { settings.setBlockScreenshots(true) }
        assertEquals(true, next(), "switched on")
        runBlocking { settings.setBlockScreenshots(false) }
        assertEquals(false, next(), "switched off again")
        assertEquals(1, storage.collections.get(), "collections of the settings table")
    }

    @Test
    fun `a stored on value is what the launch reports, not a default`() {
        runBlocking { settings.setBlockScreenshots(true) }

        follow(deviceId = 1)

        assertEquals(true, next(), "launch with Block screenshots stored on")
    }

    @Test
    fun `a write that does not change the value reports nothing new`() {
        follow(deviceId = 1)
        assertEquals(false, next(), "launch")

        runBlocking {
            settings.setBlockScreenshots(false)
            settings.setBlockScreenshots(true)
        }

        assertEquals(true, next(), "the one real change")
        assertNull(seen.poll(), "a repeated value was reported twice: $seen")
    }

    @Test
    fun `a linked device is never told, at launch or on a toggle`() {
        follow(deviceId = 2)
        runBlocking { settings.setBlockScreenshots(true) }

        // The primary cases above prove a callback arrives within the bound; here it must not: a short negative wait.
        assertNull(seen.poll(ABSENCE_MS, TimeUnit.MILLISECONDS), "a linked device reported ${seen.toList()}")
    }

    private companion object {
        /** How long the absence of a callback is observed; a correct build cannot end it early. */
        const val ABSENCE_MS = 500L

        /** A generous bound on a signal that must arrive; a failure names the step instead of hanging. */
        const val BOUND_MS = 5_000L
    }
}
