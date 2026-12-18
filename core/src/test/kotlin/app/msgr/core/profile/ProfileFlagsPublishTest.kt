package app.msgr.core.profile

import app.msgr.core.log.Logger
import app.msgr.core.messaging.SettingsMessagingPrefs
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import app.msgr.core.settings.Settings
import app.msgr.core.settings.SettingsStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * MSGR-33.6-ANDROID AC2: Block screenshots off on the primary device sends a PUT /profile whose flagsCiphertext
 * opens to `screenshotsAllowed: true`, on sends one that opens to false. The whole production chain runs — Settings
 * over a storage, the shared privacy follower, [ScreenshotFlagSync], [ProfilePublisher], [DefaultProfileClient] —
 * with only the relay faked ([FakeProfileServer]).
 */
class ProfileFlagsPublishTest {
    private val server = FakeProfileServer()
    private val store = InMemoryProfileStore()

    private class MapStorage : SettingsStorage {
        val rows = MutableStateFlow<Map<String, String?>>(emptyMap())
        override val values: Flow<Map<String, String?>> = rows

        override suspend fun put(
            key: String,
            value: String,
        ) = rows.update { it + (key to value) }
    }

    private fun publisher(
        deviceId: Int,
        prefs: SettingsMessagingPrefs?,
        transport: HttpTransport = server.transport(A),
    ) = ProfilePublisher(
        DefaultProfileClient(transport, A),
        server.blobs(),
        store,
        A,
        { ScreenshotFlagSync.flagFor(deviceId, prefs?.blockScreenshots()) },
    )

    private fun transportOf(handle: (HttpRequest) -> HttpResponse): HttpTransport = object : HttpTransport {
        override fun execute(request: HttpRequest): HttpResponse = handle(request)
    }

    private fun puts(): List<HttpRequest> = server.calls.map { it.request }.filter { it.method == HttpMethod.PUT }

    /** What a PUT's flagsCiphertext opens to under A's profile key; fails the test when the key is missing. */
    private fun opened(put: HttpRequest): Boolean? {
        val json = Json.parseToJsonElement(checkNotNull(put.jsonBody)) as JsonObject
        val flags = checkNotNull(json["flagsCiphertext"]) { "PUT carries no flagsCiphertext: ${put.jsonBody}" }
        return ProfileFlags.open(store.selfProfileKey(), Base64.getDecoder().decode(flags.jsonPrimitive.content))
    }

    private fun seedProfile() = store.setSelfProfile(SelfProfile("Ada Lovelace", "Analytical engines", null))

    /** Unconfined: the follower applies each emission inside the put that caused it, so no wait is needed. */
    @Suppress("InjectDispatcher") // deliberate: Unconfined makes the follower synchronous with each put
    private fun following(block: suspend (CoroutineScope) -> Unit) {
        val scope = CoroutineScope(Dispatchers.Unconfined + Job())
        try {
            runBlocking { block(scope) }
        } finally {
            scope.cancel()
        }
    }

    /** Starts the production chain on [deviceId] over [settings] the way Messaging.build wires it. */
    private suspend fun start(
        settings: Settings,
        deviceId: Int,
        scope: CoroutineScope,
    ): ProfilePublisher {
        val privacy = settings.privacy.stateIn(scope)
        val publisher = publisher(deviceId, SettingsMessagingPrefs.of(privacy))
        ScreenshotFlagSync.follow(privacy, deviceId, { publisher.publishFlags() }, scope)
        return publisher
    }

    @Test
    fun `launch with Block screenshots off puts a true flag, each toggle puts the new value`() = following { scope ->
        seedProfile()
        val settings = Settings(MapStorage())

        start(settings, deviceId = 1, scope)

        assertEquals(listOf(true), puts().map { opened(it) }, "the launch publish")
        settings.setBlockScreenshots(true)
        assertEquals(listOf(true, false), puts().map { opened(it) }, "Block screenshots switched on")
        settings.setBlockScreenshots(false)
        assertEquals(listOf(true, false, true), puts().map { opened(it) }, "Block screenshots switched off again")
    }

    @Test
    fun `a flags put re-seals the stored name and about and keeps the avatar key`() = following { scope ->
        store.setSelfProfile(SelfProfile("Ada Lovelace", "Analytical engines", "avatars/$A/${"A".repeat(22)}"))

        start(Settings(MapStorage()), deviceId = 1, scope)

        val body = Json.parseToJsonElement(checkNotNull(puts().single().jsonBody)) as JsonObject
        assertEquals(
            setOf("nameCiphertext", "aboutCiphertext", "avatarKey", "flagsCiphertext"),
            body.keys,
            "PUT /profile keys",
        )
        val name = Base64.getDecoder().decode(body.getValue("nameCiphertext").jsonPrimitive.content)
        val opened = ProfileCipher.decryptText(store.selfProfileKey(), A, ProfileField.Name, name)
        assertEquals("Ada Lovelace", (opened as ProfileDecrypt.Text).value, "re-sealed name")
    }

    /**
     * Review (PR #210): a name, about or picture changed on another device and never seen by this phone's local row
     * must survive the primary's flags PUT — the texts come from the relay, not from [ProfileStore.selfProfile].
     */
    @Test
    fun `a flags put keeps the name, about and avatar another device published`() = following { scope ->
        seedProfile()
        val tabletAvatar = "avatars/$A/${"T".repeat(22)}"
        val tabletStore = InMemoryProfileStore(store.selfProfileKey())
        tabletStore.setSelfProfile(SelfProfile("Old", "Old", tabletAvatar))
        val tablet =
            ProfilePublisher(DefaultProfileClient(server.transport(A), A), server.blobs(), tabletStore, A, { null })
        assertEquals(PublishResult.Published, tablet.publish("Countess", "Edited on the tablet"), "tablet edit")

        start(Settings(MapStorage()), deviceId = 1, scope)

        val body = Json.parseToJsonElement(checkNotNull(puts().last().jsonBody)) as JsonObject
        assertEquals(2, puts().size, "requests ${puts()}")
        assertEquals("Countess", nameOf(puts().last()), "name re-sealed by the primary's flags PUT")
        val about = Base64.getDecoder().decode(body.getValue("aboutCiphertext").jsonPrimitive.content)
        val openedAbout = ProfileCipher.decryptText(store.selfProfileKey(), A, ProfileField.About, about)
        assertEquals("Edited on the tablet", (openedAbout as ProfileDecrypt.Text).value, "about re-sealed")
        assertEquals(tabletAvatar, body.getValue("avatarKey").jsonPrimitive.content, "avatarKey re-claimed")
        assertEquals(true, opened(puts().last()), "the primary's flag")
    }

    @Test
    fun `a relaunch whose flag the relay already holds sends no PUT`() = following { scope ->
        seedProfile()
        val first = start(Settings(MapStorage()), deviceId = 1, scope)
        assertEquals(1, puts().size, "first launch requests ${puts()}")

        assertEquals(PublishResult.Unchanged, first.publishFlags(), "the same flag again")
        assertEquals(1, puts().size, "requests after an unchanged flag ${puts()}")
    }

    @Test
    fun `a relay profile this key cannot open is never overwritten`() = following { scope ->
        seedProfile()
        val otherKey = InMemoryProfileStore()
        otherKey.setSelfProfile(SelfProfile("Someone", "", null))
        ProfilePublisher(DefaultProfileClient(server.transport(A), A), server.blobs(), otherKey, A, { null })
            .publish("Someone", "")
        val primary = publisher(1, SettingsMessagingPrefs.of(Settings(MapStorage()).privacy.stateIn(scope)))

        assertEquals(PublishResult.Unreadable, primary.publishFlags(), "publishFlags over an unreadable relay profile")
        assertEquals(1, puts().size, "requests ${puts()}")
    }

    @Test
    fun `a linked device never writes the key, on launch, on a toggle or beside a name edit`() = following { scope ->
        seedProfile()
        val settings = Settings(MapStorage())
        val linked = start(settings, deviceId = 2, scope)

        settings.setBlockScreenshots(true)
        val edit = linked.publish("Ada Lovelace", "A new about")

        assertEquals(PublishResult.Published, edit, "linked device's name edit")
        assertEquals(1, puts().size, "requests ${server.calls}")
        assertFalse("flagsCiphertext" in checkNotNull(puts().single().jsonBody), "linked PUT body ${puts().single()}")
        assertEquals(PublishResult.NotPrimary, linked.publishFlags(), "linked publishFlags")
        assertEquals(1, puts().size, "publishFlags on a linked device sent a request")
    }

    @Test
    fun `an omitted flag leaves the stored one in place and GET still serves it`() = following { scope ->
        seedProfile()
        val settings = Settings(MapStorage())
        start(settings, deviceId = 1, scope)
        val linked = publisher(deviceId = 2, prefs = null)

        linked.publish("Ada Lovelace", "Edited on the tablet")

        assertEquals(2, puts().size, "requests ${puts()}")
        val fetched = (DefaultProfileClient(server.transport(B), B).get(A) as ProfileResult.Success).value
        assertEquals(
            true,
            ProfileFlags.open(store.selfProfileKey(), checkNotNull(fetched?.flagsCiphertext) { "flag dropped" }),
            "stored flag after a PUT that omitted it",
        )
    }

    @Test
    fun `before any profile was saved a flags publish is NoProfile and sends nothing`() = following { scope ->
        val settings = Settings(MapStorage())

        val publisher = start(settings, deviceId = 1, scope)
        settings.setBlockScreenshots(true)

        assertEquals(PublishResult.NoProfile, publisher.publishFlags(), "publishFlags without a profile")
        assertTrue(server.calls.isEmpty(), "requests ${server.calls}")
    }

    @Test
    fun `a first publish on the primary carries its current flag`() = following { scope ->
        val settings = Settings(MapStorage())
        settings.setBlockScreenshots(true)
        val publisher = start(settings, deviceId = 1, scope)

        publisher.publish("Ada Lovelace", "")

        assertEquals(listOf(false), puts().map { opened(it) }, "the name publish's flag (blocked -> not allowed)")
    }

    @Test
    fun `a failed flags put reports Failed and stores nothing new`() = following { scope ->
        seedProfile()
        val offline = transportOf { throw java.io.IOException("offline") }
        val publisher = publisher(1, SettingsMessagingPrefs.of(Settings(MapStorage()).privacy.stateIn(scope)), offline)

        val result = publisher.publishFlags()

        assertEquals(PublishResult.Failed(ProfileFailure.NetworkUnavailable), result, "publishFlags offline")
        assertEquals("Ada Lovelace", store.selfProfile()?.name, "self profile after a failed flags put")
    }

    /**
     * A flags re-PUT and a name edit are serialized: while the edit's PUT is in flight (the stored name not yet
     * updated), the flags publish must not read and re-PUT the OLD name over it.
     */
    @Test
    fun `a name edit in flight and a flags publish never put the old name over the new one`() {
        seedProfile()
        val firstPutSent = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val secondPutSent = CountDownLatch(1)
        val delegate = server.transport(A)
        val names = mutableListOf<String>()
        val transport =
            transportOf { request ->
                val response = delegate.execute(request)
                if (request.method == HttpMethod.PUT) {
                    synchronized(names) { names += nameOf(request) }
                    when (synchronized(names) { names.size }) {
                        1 -> {
                            firstPutSent.countDown()
                            check(releaseFirst.await(WAIT_S, TimeUnit.SECONDS)) { "first PUT was never released" }
                        }
                        else -> secondPutSent.countDown()
                    }
                }
                response
            }
        val allowed = AtomicBoolean(true)
        val publisher =
            ProfilePublisher(DefaultProfileClient(transport, A), server.blobs(), store, A, { allowed.get() })

        val edit = thread { publisher.publish("Grace Hopper", "Compilers") }
        check(firstPutSent.await(WAIT_S, TimeUnit.SECONDS)) { "the name edit never reached the relay" }
        // A toggle after the edit's PUT, so the flags publish has a new value to send (an unchanged one sends nothing).
        allowed.set(false)
        val flags = thread { publisher.publishFlags() }
        // The edit's PUT is held before the stored name changes: a flags publish that ran now would send the old name.
        val ranBeforeTheEditFinished = secondPutSent.await(NEGATIVE_WAIT_MS, TimeUnit.MILLISECONDS)
        releaseFirst.countDown()
        edit.join(WAIT_S * 1000)
        flags.join(WAIT_S * 1000)

        assertFalse(ranBeforeTheEditFinished, "the flags publish ran while the name edit was in flight")
        val putNames = synchronized(names) { names.toList() }
        assertEquals(listOf("Grace Hopper", "Grace Hopper"), putNames, "names PUT in order")
        assertEquals("Grace Hopper", store.selfProfile()?.name, "stored name")
    }

    private fun nameOf(request: HttpRequest): String {
        val body = Json.parseToJsonElement(checkNotNull(request.jsonBody)) as JsonObject
        val bytes = Base64.getDecoder().decode(body.getValue("nameCiphertext").jsonPrimitive.content)
        val opened = ProfileCipher.decryptText(store.selfProfileKey(), A, ProfileField.Name, bytes)
        return (opened as ProfileDecrypt.Text).value
    }

    @Test
    fun `the flag value never reaches a log line`() = following { scope ->
        seedProfile()
        val logger = EventLog()
        val lines = logger.events
        val privacy = Settings(MapStorage()).privacy.stateIn(scope)
        val prefs = SettingsMessagingPrefs.of(privacy)
        val publisher =
            ProfilePublisher(
                DefaultProfileClient(server.transport(A), A),
                server.blobs(),
                store,
                A,
                { ScreenshotFlagSync.flagFor(1, prefs.blockScreenshots()) },
                null,
                logger,
            )

        publisher.publishFlags()

        assertEquals(listOf("profile_flags_published"), lines, "log lines")
        assertNull(lines.firstOrNull { "true" in it || "false" in it }, "a log line names the flag value")
    }

    /** Records the event names a publisher logs, whatever the level. */
    private class EventLog : Logger {
        val events = mutableListOf<String>()

        override fun info(
            tag: String,
            event: String,
        ) {
            events += event
        }

        override fun warn(
            tag: String,
            event: String,
        ) {
            events += event
        }

        override fun error(
            tag: String,
            event: String,
            throwable: Throwable,
        ) {
            events += event
        }
    }

    private companion object {
        const val A = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val B = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"

        /** The bound on every wait for a signal that must arrive. */
        const val WAIT_S = 10L

        /** How long the absence of a second request is watched while the first is held; correct code cannot end it. */
        const val NEGATIVE_WAIT_MS = 1_000L
    }
}
