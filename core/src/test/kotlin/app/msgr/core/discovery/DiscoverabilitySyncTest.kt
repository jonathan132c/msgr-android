package app.msgr.core.discovery

import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import app.msgr.core.settings.FindByNumber
import app.msgr.core.settings.SettingKeys
import app.msgr.core.settings.Settings
import app.msgr.core.settings.SettingsStorage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.coroutines.EmptyCoroutineContext

/**
 * MSGR-2.8-ANDROID AC3: with find-by-number off, the discoverability call carries byNumber false — and, over a server
 * that honours the flag ([FakeDiscoveryServer]), the account is absent from a peer's discovery result. The setting is
 * written only after the server accepted it, and a value the server never heard is pushed at the next start.
 */
class DiscoverabilitySyncTest {
    /** The settings table in memory, re-emitted on every write. */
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

    private var now = T0
    private val server = FakeDiscoveryServer({ now })

    private fun peerFinds(e164: String): List<DiscoveredContact> {
        val discovery = ContactDiscovery(DefaultDiscoveryClient(server.transport(PEER)), { now }, { now += it })
        val result = discovery.run(listOf(e164), PEER)
        return (result as DiscoveryRunResult.Done).contacts
    }

    @Test
    fun `turning find-by-number off sends byNumber false and the account drops out of a peer's lookup`() = runBlocking {
        server.register(SELF, SELF_NUMBER)
        val settings = Settings(MapStorage())
        val sync = DiscoverabilitySync(DefaultDiscoveryClient(server.transport(SELF)), settings, EmptyCoroutineContext)
        assertEquals(listOf(DiscoveredContact(SELF, SELF_NUMBER)), peerFinds(SELF_NUMBER), "found before opting out")

        val off = sync.change(FindByNumber.Nobody)

        assertEquals(DiscoverabilityResult.Applied, off, "change -> $off")
        val put = server.calls.single { it.request.path == "/accounts/discoverability" }.request
        val expected = HttpRequest(HttpMethod.PUT, "/accounts/discoverability", """{"byNumber":false}""", true)
        assertEquals(expected, put, "wire")
        assertEquals(FindByNumber.Nobody, settings.findByNumber.first(), "find_by_number")
        assertEquals(FindByNumber.Nobody, settings.findByNumberSynced.first(), "find_by_number_synced")
        now += 120_000
        assertEquals(emptyList<DiscoveredContact>(), peerFinds(SELF_NUMBER), "found after opting out")

        sync.change(FindByNumber.Everyone)
        now += 120_000
        assertEquals(listOf(DiscoveredContact(SELF, SELF_NUMBER)), peerFinds(SELF_NUMBER), "found after opting in")
    }

    @Test
    fun `a refused change leaves the setting unchanged`() = runBlocking {
        val settings = Settings(MapStorage())
        val failing =
            object : HttpTransport {
                override fun execute(request: HttpRequest) = HttpResponse(500, "{}")
            }
        val sync = DiscoverabilitySync(DefaultDiscoveryClient(failing), settings, EmptyCoroutineContext)

        val result = sync.change(FindByNumber.Nobody)

        assertEquals(DiscoverabilityResult.Failed(DiscoveryFailure.Rejected(500)), result, "change -> $result")
        assertEquals(FindByNumber.Everyone, settings.findByNumber.first(), "find_by_number after a failure")
        assertEquals(null, settings.findByNumberSynced.first(), "synced after a failure")
    }

    @Test
    fun `a Nobody chosen before discoverability existed is pushed at start, once`() = runBlocking {
        server.register(SELF, SELF_NUMBER)
        val storage = MapStorage(mapOf(SettingKeys.FIND_BY_NUMBER to FindByNumber.Nobody.stored))
        val client = DefaultDiscoveryClient(server.transport(SELF))
        val sync = DiscoverabilitySync(client, Settings(storage), EmptyCoroutineContext)

        val first = sync.reconcile()
        val second = sync.reconcile()

        assertEquals(DiscoverabilityResult.Applied, first, "first reconcile")
        assertEquals(DiscoverabilityResult.InSync, second, "second reconcile")
        val puts = server.calls.filter { it.request.path == "/accounts/discoverability" }.map { it.request.jsonBody }
        assertEquals(listOf("""{"byNumber":false}"""), puts, "discoverability PUTs")
        assertTrue(peerFinds(SELF_NUMBER).isEmpty(), "the pre-2.8 Nobody account is still discoverable")
    }

    @Test
    fun `a failed reconcile retries at the next start`() = runBlocking {
        val storage = MapStorage(mapOf(SettingKeys.FIND_BY_NUMBER to FindByNumber.Nobody.stored))
        var status = 503
        val transport =
            object : HttpTransport {
                override fun execute(request: HttpRequest) = HttpResponse(status, "{}")
            }
        val sync = DiscoverabilitySync(DefaultDiscoveryClient(transport), Settings(storage), EmptyCoroutineContext)

        val failed = sync.reconcile()
        status = 204
        val retried = sync.reconcile()

        assertEquals(DiscoverabilityResult.Failed(DiscoveryFailure.Rejected(503)), failed, "first start")
        assertEquals(DiscoverabilityResult.Applied, retried, "next start")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val SELF = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val PEER = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        const val SELF_NUMBER = "+15555550100"
    }
}
