package app.msgr.core.calls

import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import app.msgr.core.settings.Settings
import app.msgr.core.settings.SettingsStorage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

/**
 * MSGR-8.2-ANDROID AC3: TURN credentials over a recording fake transport and a pinned clock, and the ICE config built
 * from always_relay_calls. The transport's request log is the proof of how many GET /calling/turn were made.
 */
class TurnClientTest {
    private var now = T0
    private val clock = { now }
    private val requests = mutableListOf<HttpRequest>()
    private val replies = ArrayDeque<() -> HttpResponse>()
    private val transport =
        object : HttpTransport {
            override fun execute(request: HttpRequest): HttpResponse {
                requests += request
                return replies.removeFirstOrNull()?.invoke() ?: HttpResponse(200, TURN_REPLY)
            }
        }
    private val storage = MemoryStorage()
    private val settings = Settings(storage)
    private val turn = TurnClient(transport, clock)
    private val ice = CallIce(turn, settings)

    private fun config(): IceConfig {
        val result = runBlocking { ice.forCall() }
        return (result as? IceConfigResult.Ready)?.config ?: error("no ICE config: $result")
    }

    @Test
    fun `always relay on gives RELAY and exactly the returned uris`() {
        runBlocking { settings.setAlwaysRelayCalls(true) }

        val config = config()

        assertEquals(IceTransportPolicy.Relay, config.transportPolicy, "transport policy with always_relay_calls on")
        assertEquals(listOf(TURN_URI, TURNS_URI), config.uris, "ICE server uris")
        assertEquals(USERNAME to PASSWORD, config.username to config.password, "credentials")
        assertTrue(config.relayed, "a RELAY config does not read as relayed")
        assertEquals(listOf(HttpRequest(HttpMethod.GET, "/calling/turn", null, authenticated = true)), requests)
    }

    @Test
    fun `always relay off gives ALL`() {
        runBlocking { settings.setAlwaysRelayCalls(false) }

        val config = config()

        assertEquals(IceTransportPolicy.All, config.transportPolicy, "transport policy with always_relay_calls off")
        assertFalse(config.relayed, "an ALL config reads as relayed")
    }

    @Test
    fun `the default setting is off, so a fresh install uses ALL`() {
        assertEquals(IceTransportPolicy.All, config().transportPolicy, "transport policy with no stored setting")
    }

    @Test
    fun `a call 30 s later reuses the credential, and one at ttl minus 59 s fetches again`() {
        config()
        assertEquals(1, requests.size, "first call made ${requests.size} GETs")

        now = T0 + 30_000
        config()
        assertEquals(1, requests.size, "a call 30 s later made ${requests.size} GETs in all")

        now = T0 + (TTL_SECONDS - 61) * 1_000
        config()
        assertEquals(1, requests.size, "a call at ttl - 61 s made ${requests.size} GETs in all")

        now = T0 + (TTL_SECONDS - 59) * 1_000
        config()
        assertEquals(2, requests.size, "a call at ttl - 59 s made ${requests.size} GETs in all")
        val allTurnGets = requests.all { it.path == TurnClient.TURN_PATH && it.method == HttpMethod.GET }
        assertTrue(allTurnGets, "requests $requests")
    }

    @Test
    fun `failures are typed and never cached`() {
        replies += { throw IOException("offline") }
        replies += { HttpResponse(503, """{"error":{"code":"UNAVAILABLE"}}""") }
        replies += { HttpResponse(200, """{"username":"u","password":"p","uris":[],"ttl":3600}""") }
        replies += { HttpResponse(401, "{}") }

        assertEquals(TurnFailure.NetworkUnavailable, turn.credentials(), "offline")
        assertEquals(TurnFailure.Unavailable, turn.credentials(), "503")
        assertEquals(TurnFailure.InvalidResponse, turn.credentials(), "no uris")
        assertEquals(TurnFailure.Unauthorized, turn.credentials(), "401")
        assertTrue(turn.credentials() is TurnResult.Success, "the next good reply was not used")
        assertEquals(5, requests.size, "a failure was cached: ${requests.size} requests")
    }

    @Test
    fun `no credential reaches toString`() {
        val config = config()

        val printed = "$config ${(turn.credentials() as TurnResult.Success).credentials}"
        assertFalse(PASSWORD in printed || USERNAME in printed, "printed: $printed")
    }

    private class MemoryStorage : SettingsStorage {
        private val rows = MutableStateFlow<Map<String, String?>>(emptyMap())
        override val values: Flow<Map<String, String?>> = rows

        override suspend fun put(
            key: String,
            value: String,
        ) {
            rows.value = rows.value + (key to value)
        }
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val TTL_SECONDS = 3_600L
        const val USERNAME = "1700003600:2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val PASSWORD = "c2VjcmV0LWhtYWMtcGFzc3dvcmQ="
        const val TURN_URI = "turn:turn.msgr.test:3478?transport=udp"
        const val TURNS_URI = "turns:turn.msgr.test:5349?transport=tcp"
        const val TURN_REPLY =
            """{"username":"$USERNAME","password":"$PASSWORD","uris":["$TURN_URI","$TURNS_URI"],"ttl":$TTL_SECONDS}"""
    }
}
