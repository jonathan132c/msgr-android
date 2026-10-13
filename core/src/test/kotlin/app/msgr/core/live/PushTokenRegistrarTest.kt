package app.msgr.core.live

import app.msgr.core.keys.PreKeyManager
import app.msgr.core.messaging.RecordingLogger
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import app.msgr.core.store.TofuInMemorySignalProtocolStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.IdentityKeyPair
import java.io.IOException

/** MSGR-3.7-ANDROID: the FCM token is PUT only when it differs from key_meta push_token, and recorded only on 204. */
class PushTokenRegistrarTest {
    private val store = TofuInMemorySignalProtocolStore(IdentityKeyPair.generate(), 1234)
    private val requests = mutableListOf<HttpRequest>()
    private var reply: () -> HttpResponse = { HttpResponse(204, "") }
    private val transport =
        object : HttpTransport {
            override fun execute(request: HttpRequest): HttpResponse {
                requests += request
                return reply()
            }
        }
    private val logger = RecordingLogger()
    private val registrar = PushTokenRegistrar(store, transport, logger)

    @Test
    fun `a new token is PUT as exactly platform fcm and the token, then recorded`() {
        val result = registrar.sync(TOKEN)

        assertEquals(PushSyncResult.Registered, result, "result")
        val put = requests.single()
        assertEquals(HttpMethod.PUT, put.method, "method")
        assertEquals("/accounts/push", put.path, "path")
        assertTrue(put.authenticated, "the push registration was sent unauthenticated")
        assertEquals("""{"platform":"fcm","token":"$TOKEN"}""", put.jsonBody, "body")
        assertEquals(TOKEN, store.readMeta(PreKeyManager.META_PUSH_TOKEN), "key_meta push_token")
    }

    @Test
    fun `the token the server already holds sends nothing`() {
        store.writeMeta(PreKeyManager.META_PUSH_TOKEN, TOKEN)

        val result = registrar.sync(TOKEN)

        assertEquals(PushSyncResult.Unchanged, result, "result")
        assertTrue(requests.isEmpty(), "requests $requests")
    }

    @Test
    fun `a changed token is sent again`() {
        store.writeMeta(PreKeyManager.META_PUSH_TOKEN, "old-token")

        registrar.sync(TOKEN)

        assertEquals(1, requests.size, "requests")
        assertEquals(TOKEN, store.readMeta(PreKeyManager.META_PUSH_TOKEN), "key_meta push_token")
    }

    @Test
    fun `any answer but 204 leaves key_meta alone so the next trigger retries`() {
        reply = { HttpResponse(400, """{"error":{"code":"BAD_REQUEST"}}""") }
        assertEquals(PushSyncResult.Failed(400), registrar.sync(TOKEN), "400 result")
        assertNull(store.readMeta(PreKeyManager.META_PUSH_TOKEN), "key_meta after a 400")

        reply = { throw IOException("offline") }
        assertEquals(PushSyncResult.Failed(null), registrar.sync(TOKEN), "offline result")
        assertNull(store.readMeta(PreKeyManager.META_PUSH_TOKEN), "key_meta after no answer")

        reply = { HttpResponse(204, "") }
        assertEquals(PushSyncResult.Registered, registrar.sync(TOKEN), "retry result")
        assertEquals(3, requests.size, "requests")
        assertTrue(logger.lines.none { TOKEN in it }, "the token reached the log: ${logger.lines}")
    }

    private companion object {
        const val TOKEN = "fcm-token_abc:123.XYZ-9"
    }
}
