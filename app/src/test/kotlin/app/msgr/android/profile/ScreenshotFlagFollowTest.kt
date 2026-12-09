package app.msgr.android.profile

import app.msgr.android.messaging.followMessagingSettings
import app.msgr.core.attachments.BlobTransport
import app.msgr.core.profile.AvatarSlot
import app.msgr.core.profile.FetchedProfile
import app.msgr.core.profile.InMemoryProfileStore
import app.msgr.core.profile.ProfileClient
import app.msgr.core.profile.ProfileFlags
import app.msgr.core.profile.ProfilePublisher
import app.msgr.core.profile.ProfileResult
import app.msgr.core.profile.ProfileUpload
import app.msgr.core.profile.ScreenshotFlagSync
import app.msgr.core.settings.SettingKeys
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * MSGR-33.6-ANDROID's production binding on the JVM: [followMessagingSettings] — the very call Messaging.build
 * makes — feeds [ScreenshotFlagSync] (what ProfileRuntime.followScreenshotFlag runs). The flag it publishes is the
 * STORED Block screenshots setting read through the ONE shared settings subscription (MSGR-11.137-ANDROID), never a
 * second collection of the table and never a pessimistic default; a linked device publishes nothing. Waits are on
 * the client's own PUT.
 */
// deliberate: the follower and the publish run on real threads, as in production
@Suppress("InjectDispatcher")
class ScreenshotFlagFollowTest {
    /** The settings table as a map re-emitted on every write; [collections] counts how often it is collected. */
    private class MapStorage(
        initial: Map<String, String?> = emptyMap(),
    ) : SettingsStorage {
        val rows = MutableStateFlow(initial)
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

    /** A profile client that only queues what PUT /profile was asked to send. */
    private class QueueClient : ProfileClient {
        val puts = LinkedBlockingQueue<ProfileUpload>()

        override fun put(upload: ProfileUpload): ProfileResult<Unit> {
            puts.put(upload)
            return ProfileResult.Success(Unit)
        }

        override fun get(aci: String): ProfileResult<FetchedProfile?> = ProfileResult.Success(null)

        override fun avatarUploadUrl(contentLength: Long): ProfileResult<AvatarSlot> = error("no avatar slot")
    }

    /** The flag publish touches no object store; any use is a failure. */
    private object NoBlobs : BlobTransport {
        override fun put(
            url: String,
            headers: Map<String, String>,
            contentLength: Long,
            open: () -> InputStream,
        ): Int = error("the flag publish never uses the object store")

        override fun get(
            url: String,
            sink: OutputStream,
        ): Int = error("the flag publish never uses the object store")
    }

    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.Default)
    private val client = QueueClient()
    private val store = InMemoryProfileStore()

    /**
     * Loads libsignal's native HKDF before any timed wait: on a fresh test JVM the first call extracts and links the
     * native library, which alone can outlast [WAIT_MS], so the first test's launch PUT used to miss its window.
     */
    @BeforeEach
    fun loadNativeCrypto() {
        ProfileFlags.seal(store.selfProfileKey(), true)
    }

    @AfterEach
    fun stop() {
        runBlocking { withTimeout(WAIT_MS) { job.cancelAndJoin() } }
    }

    private fun sync(deviceId: Int): ScreenshotFlagSync {
        val publisher = ProfilePublisher(client, NoBlobs, store, SELF)
        return ScreenshotFlagSync(publisher, deviceId, io = Dispatchers.IO)
    }

    private fun nextFlag(what: String): Boolean? {
        val upload = checkNotNull(client.puts.poll(WAIT_MS, TimeUnit.MILLISECONDS)) { "no PUT /profile for: $what" }
        return ProfileFlags.open(store.selfProfileKey(), checkNotNull(upload.flagsCiphertext) { "PUT lacked the flag" })
    }

    @Test
    fun `the first publish is the STORED setting, read through the one shared subscription`() {
        val storage = MapStorage(mapOf(SettingKeys.BLOCK_SCREENSHOTS to "true"))
        val settings = Settings(storage)

        val prefs = runBlocking { withTimeout(WAIT_MS) { followMessagingSettings(settings, scope) } }
        scope.launch { sync(deviceId = 1).follow(prefs.screenshotsAllowed) }

        assertEquals(false, nextFlag("the launch publish"), "the launch flag with block_screenshots stored on")
        assertEquals(1, storage.collections.get(), "collections of the settings table with the follower attached")
    }

    @Test
    fun `each change of Block screenshots reaches the next PUT without a second subscription`() {
        val storage = MapStorage()
        val settings = Settings(storage)
        val prefs = runBlocking { withTimeout(WAIT_MS) { followMessagingSettings(settings, scope) } }
        scope.launch { sync(deviceId = 1).follow(prefs.screenshotsAllowed) }
        assertEquals(true, nextFlag("the launch publish"), "launch with the default (screenshots allowed)")

        for (blocked in listOf(true, false, true)) {
            runBlocking { settings.setBlockScreenshots(blocked) }

            assertEquals(!blocked, nextFlag("block_screenshots=$blocked"), "flag after block_screenshots=$blocked")
            assertEquals(1, storage.collections.get(), "collections after block_screenshots=$blocked")
        }
    }

    @Test
    fun `a linked device publishes nothing, whatever the setting does`() {
        val storage = MapStorage()
        val settings = Settings(storage)
        val prefs = runBlocking { withTimeout(WAIT_MS) { followMessagingSettings(settings, scope) } }

        // follow() returns at once on a linked device; one that collected anyway would hit this timeout.
        runBlocking { withTimeout(WAIT_MS) { sync(deviceId = 2).follow(prefs.screenshotsAllowed) } }
        runBlocking { settings.setBlockScreenshots(true) }

        assertTrue(client.puts.isEmpty(), "a linked device PUT ${client.puts.size} profile(s)")
    }

    private companion object {
        const val SELF = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val WAIT_MS = 5_000L
    }
}
