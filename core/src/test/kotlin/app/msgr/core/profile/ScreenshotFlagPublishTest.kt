package app.msgr.core.profile

import app.msgr.core.messaging.SettingsMessagingPrefs
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import app.msgr.core.settings.Settings
import app.msgr.core.settings.SettingsStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * MSGR-33.6-ANDROID AC2: the Block screenshots setting, through the real [Settings] write path and
 * [SettingsMessagingPrefs], becomes a PUT /profile whose flagsCiphertext opens to `screenshotsAllowed` = the setting
 * switched OFF → true, switched ON → false, over [FakeProfileServer] (which keeps a stored flag when a PUT omits it, as
 * MSGR-33.2-SERVER does). Every wait is on the effect's own signal — the relay's recorded PUT — bounded and named.
 */
// deliberate: the follower runs on real threads here, and a wait names the PUT it is for
@Suppress("InjectDispatcher")
class ScreenshotFlagPublishTest {
    private val server = FakeProfileServer()
    private val store = InMemoryProfileStore()
    private val tap = Tap(server.transport(SELF))
    private val log = EventLog()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private class MapStorage(
        initial: Map<String, String?> = emptyMap(),
    ) : SettingsStorage {
        val rows = MutableStateFlow(initial)
        override val values: Flow<Map<String, String?>> = rows

        override suspend fun put(
            key: String,
            value: String,
        ) = rows.update { it + (key to value) }
    }

    /** One armed PUT that stops at the relay until released: the window a race needs. */
    private class Gate {
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
    }

    /** The relay seen from this account: each PUT is queued once the relay handled it; one can be failed or gated. */
    private class Tap(
        private val inner: HttpTransport,
    ) : HttpTransport {
        val puts = LinkedBlockingQueue<HttpRequest>()

        @Volatile var failPuts = 0
        private val gate = AtomicReference<Gate?>()

        fun arm(): Gate = Gate().also { gate.set(it) }

        override fun execute(request: HttpRequest): HttpResponse {
            val isPut = request.method == HttpMethod.PUT
            if (isPut) {
                gate.getAndSet(null)?.let {
                    it.reached.countDown()
                    check(it.release.await(WAIT_S, TimeUnit.SECONDS)) { "the gated PUT was never released" }
                }
            }
            if (isPut && failPuts > 0) {
                failPuts--
                return HttpResponse(HTTP_BAD_REQUEST, "{}").also { puts.put(request) }
            }
            return inner.execute(request).also { if (isPut) puts.put(request) }
        }
    }

    @AfterEach
    fun stop() {
        scope.cancel()
    }

    private fun publisher() = ProfilePublisher(DefaultProfileClient(tap, SELF), server.blobs(), store, SELF, null, log)

    private fun follow(
        settings: Settings,
        deviceId: Int = 1,
    ): ScreenshotFlagSync {
        val prefs = runBlocking { SettingsMessagingPrefs.follow(settings, scope) }
        val sync = ScreenshotFlagSync(publisher(), deviceId, log, Dispatchers.IO)
        scope.launch { sync.follow(prefs.screenshotsAllowed) }
        return sync
    }

    /** The next PUT /profile the relay handled; fails by name when none arrives in time. */
    private fun nextPut(what: String): String {
        val put = checkNotNull(tap.puts.poll(WAIT_S, TimeUnit.SECONDS)) { "no PUT /profile arrived for: $what" }
        return checkNotNull(put.jsonBody)
    }

    private fun flagOf(body: String): Boolean? {
        val sealed = (Json.parseToJsonElement(body) as JsonObject)["flagsCiphertext"]?.jsonPrimitive?.content
        return sealed?.let { ProfileFlags.open(store.selfProfileKey(), Base64.getDecoder().decode(it)) }
    }

    private fun textOf(
        body: String,
        member: String,
        field: ProfileField,
    ): String? {
        val encoded = (Json.parseToJsonElement(body) as JsonObject).getValue(member).jsonPrimitive.content
        val sealed = Base64.getDecoder().decode(encoded)
        return (ProfileCipher.decryptText(store.selfProfileKey(), SELF, field, sealed) as? ProfileDecrypt.Text)?.value
    }

    private fun keysOf(body: String): Set<String> = (Json.parseToJsonElement(body) as JsonObject).keys

    @Test
    fun `at launch with screenshots allowed one PUT carries a flag that opens to true and the stored profile`() {
        store.setSelfProfile(SelfProfile("Rowan", "Coffee first.", "avatars/$SELF/AAAAAAAAAAAAAAAAAAAAAA"))

        follow(Settings(MapStorage()))
        val body = nextPut("the launch publish")

        assertEquals(true, flagOf(body), "the flag at launch with block_screenshots off")
        assertEquals("Rowan", textOf(body, "nameCiphertext", ProfileField.Name), "name")
        assertEquals("Coffee first.", textOf(body, "aboutCiphertext", ProfileField.About), "about")
        assertEquals(
            setOf("nameCiphertext", "aboutCiphertext", "avatarKey", "flagsCiphertext"),
            keysOf(body),
            "keys of $body",
        )
        assertEquals(SelfProfile("Rowan", "Coffee first.", "avatars/$SELF/AAAAAAAAAAAAAAAAAAAAAA"), store.selfProfile())
        assertTrue(tap.puts.isEmpty(), "a second PUT followed the launch publish")
    }

    @Test
    fun `at launch with screenshots blocked the flag opens to false`() {
        store.setSelfProfile(SelfProfile("Rowan", "", null))

        follow(Settings(MapStorage(mapOf("block_screenshots" to "true"))))

        assertEquals(false, flagOf(nextPut("the launch publish")), "the flag at launch with block_screenshots on")
    }

    @Test
    fun `switching Block screenshots on sends false, and off again sends true`() {
        store.setSelfProfile(SelfProfile("Rowan", "", null))
        val settings = Settings(MapStorage())
        follow(settings)
        assertEquals(true, flagOf(nextPut("the launch publish")), "launch")

        runBlocking { settings.setBlockScreenshots(true) }
        assertEquals(false, flagOf(nextPut("switched on")), "after Block screenshots on")

        runBlocking { settings.setBlockScreenshots(false) }
        assertEquals(true, flagOf(nextPut("switched off")), "after Block screenshots off again")
    }

    @Test
    fun `a linked device never writes the flag, whatever the setting does`() {
        val settings = Settings(MapStorage())
        val prefs = runBlocking { SettingsMessagingPrefs.follow(settings, scope) }
        val sync = ScreenshotFlagSync(publisher(), deviceId = 2, io = Dispatchers.IO)

        // follow() returns at once on a linked device; a follower that collected anyway would hit the timeout here.
        runBlocking { withTimeout(WAIT_S * 1_000) { sync.follow(prefs.screenshotsAllowed) } }
        runBlocking {
            settings.setBlockScreenshots(true)
            settings.setBlockScreenshots(false)
        }

        assertTrue(tap.puts.isEmpty(), "a linked device sent ${tap.puts.size} PUT(s)")
        assertEquals(0, server.calls.size, "a linked device reached the relay")
    }

    @Test
    fun `a name publish never carries the flag key, so the relay keeps the stored flag`() {
        store.setSelfProfile(SelfProfile("Rowan", "", null))
        follow(Settings(MapStorage()))
        nextPut("the launch publish")
        val stored = checkNotNull(server.flags[SELF]) { "the relay stored no flag" }

        val published = publisher().publish("Rowan Ó", "Hello")
        val nameBody = nextPut("the name publish")

        assertEquals(PublishResult.Published, published, "the name publish")
        assertEquals(setOf("nameCiphertext", "aboutCiphertext"), keysOf(nameBody), "name publish keys: $nameBody")
        assertEquals(stored, server.flags[SELF], "the relay's stored flag after a name-only PUT")
        assertEquals("Rowan Ó", textOf(nameBody, "nameCiphertext", ProfileField.Name), "the name that went out")
    }

    @Test
    fun `with no published profile the flag still goes out, with an empty name and about and no avatar`() {
        follow(Settings(MapStorage()))
        val body = nextPut("the launch publish")

        assertEquals(true, flagOf(body), "the flag with no SelfProfile")
        assertEquals("", textOf(body, "nameCiphertext", ProfileField.Name), "name")
        assertEquals("", textOf(body, "aboutCiphertext", ProfileField.About), "about")
        assertEquals(setOf("nameCiphertext", "aboutCiphertext", "flagsCiphertext"), keysOf(body), "keys of $body")
        assertEquals(null, store.selfProfile(), "publishing the flag must not invent a local profile")
    }

    @Test
    fun `a failed PUT is logged and retried by the next change without ending the follower`() {
        store.setSelfProfile(SelfProfile("Rowan", "", null))
        tap.failPuts = 1
        val settings = Settings(MapStorage())
        follow(settings)
        nextPut("the failed launch publish")

        runBlocking { settings.setBlockScreenshots(true) }

        assertEquals(false, flagOf(nextPut("the change after the failure")), "the retry")
        assertTrue("profile_flags_publish_failed" in log.events, "events ${log.events}")
    }

    @Test
    fun `a name publish racing a flags publish never leaves the old name on the relay`() {
        store.setSelfProfile(SelfProfile("Old", "about", null))
        val publisher = publisher()
        val gate = tap.arm()
        val flagsThread = thread { publisher.publishFlags(true) }
        check(gate.reached.await(WAIT_S, TimeUnit.SECONDS)) { "the flags PUT never reached the relay" }

        val nameThread = thread { publisher.publish("New", "about") }
        // Either the name publish ran to the end (nothing serialized it) or it is parked behind the flags publish.
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_S)
        while (nameThread.state == Thread.State.NEW || nameThread.state == Thread.State.RUNNABLE) {
            check(System.nanoTime() < deadline) { "the name publish neither finished nor waited" }
            Thread.yield()
        }
        gate.release.countDown()
        flagsThread.join(WAIT_S * 1_000)
        nameThread.join(WAIT_S * 1_000)

        val onRelay = checkNotNull(server.profiles[SELF]) { "the relay holds no profile" }
        assertEquals("New", textOf(onRelay, "nameCiphertext", ProfileField.Name), "the name the relay ended with")
        val storedFlag = Base64.getDecoder().decode(checkNotNull(server.flags[SELF]) { "the relay lost the flag" })
        assertEquals(true, ProfileFlags.open(store.selfProfileKey(), storedFlag), "the flag the relay ended with")
        assertEquals("New", store.selfProfile()?.name, "the local name")
    }

    private companion object {
        const val SELF = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val WAIT_S = 5L
        const val HTTP_BAD_REQUEST = 400
    }
}
