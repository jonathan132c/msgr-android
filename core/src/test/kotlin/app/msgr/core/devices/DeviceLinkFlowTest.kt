package app.msgr.core.devices

import app.msgr.core.messaging.RecordingLogger
import app.msgr.core.profile.ProfileKey
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.ecc.ECKeyPair
import java.io.IOException
import java.util.Base64

/**
 * The phone's link flow (MSGR-7.2-ANDROID AC3) over a recording fake transport: POST /devices/link-code, then PUT
 * /provisioning/abc123 carrying an envelope the new device opens to the minted code; a 409 on the code is LimitReached
 * with no provisioning call at all.
 */
class DeviceLinkFlowTest {
    /** Answers "<METHOD> <path>" from [routes] (404 otherwise) and records every request in order. */
    private class RecordingTransport(
        private val routes: Map<String, () -> HttpResponse>,
    ) : HttpTransport {
        val requests = mutableListOf<HttpRequest>()

        override fun execute(request: HttpRequest): HttpResponse {
            requests += request
            return routes["${request.method} ${request.path}"]?.invoke() ?: HttpResponse(404, "{}")
        }
    }

    private val newDevice = ECKeyPair.generate()
    private val identity = IdentityKeyPair.generate()
    private val target = ProvisioningTarget("abc123", newDevice.publicKey.serialize())
    private val secrets = AccountSecrets(ACI, identity.serialize(), ProfileKey.generate())
    private val logger = RecordingLogger()

    @Test
    fun `the flow is POST link-code then PUT provisioning carrying the sealed envelope`() {
        val transport =
            RecordingTransport(
                mapOf(
                    "POST /devices/link-code" to { HttpResponse(200, """{"linkCode":"$CODE"}""") },
                    "PUT /provisioning/abc123" to { HttpResponse(204, "") },
                ),
            )

        val result = DeviceLinker(DefaultDevicesClient(transport), logger).link(target, secrets)

        assertEquals(LinkResult.Linked, result, "result")
        val calls = transport.requests.map { "${it.method} ${it.path}" }
        assertEquals(listOf("POST /devices/link-code", "PUT /provisioning/abc123"), calls, "calls")
        assertTrue(transport.requests.all { it.authenticated }, "a linking call went out without the device credential")
        val body = DevicesJson.decodeFromString<ProvisioningBody>(checkNotNull(transport.requests[1].jsonBody))
        val opened = checkNotNull(ProvisioningEnvelope.open(newDevice.privateKey, body)) { "envelope did not open" }
        val document = Json.parseToJsonElement(String(opened, Charsets.UTF_8)).jsonObject
        assertEquals(CODE, document["linkCode"]?.jsonPrimitive?.content, "linkCode in the envelope")
        val keyPair = Base64.getDecoder().decode(document["identityKeyPair"]?.jsonPrimitive?.content)
        assertArrayEquals(identity.serialize(), keyPair, "identityKeyPair in the envelope")
    }

    @Test
    fun `a 409 on link-code is LimitReached and nothing is provisioned`() {
        val transport =
            RecordingTransport(
                mapOf(
                    "POST /devices/link-code" to { HttpResponse(409, """{"error":{"code":"DEVICE_LIMIT"}}""") },
                    "PUT /provisioning/abc123" to { HttpResponse(204, "") },
                ),
            )

        val result = DeviceLinker(DefaultDevicesClient(transport), logger).link(target, secrets)

        assertEquals(LinkResult.LimitReached, result, "result")
        val calls = transport.requests.map { "${it.method} ${it.path}" }
        assertEquals(listOf("POST /devices/link-code"), calls, "calls")
    }

    @Test
    fun `a gone provisioning socket is a NotFound failure, and no answer at all is NetworkUnavailable`() {
        val gone =
            RecordingTransport(
                mapOf(
                    "POST /devices/link-code" to { HttpResponse(200, """{"linkCode":"$CODE"}""") },
                    "PUT /provisioning/abc123" to { HttpResponse(404, """{"error":{"code":"NOT_FOUND"}}""") },
                ),
            )
        val offline = RecordingTransport(mapOf("POST /devices/link-code" to { throw IOException("offline") }))

        assertEquals(
            LinkResult.Failed(DevicesFailure.NotFound),
            DeviceLinker(DefaultDevicesClient(gone)).link(target, secrets),
            "socket gone",
        )
        assertEquals(
            LinkResult.Failed(DevicesFailure.NetworkUnavailable),
            DeviceLinker(DefaultDevicesClient(offline)).link(target, secrets),
            "offline",
        )
        assertEquals(1, offline.requests.size, "requests while offline: ${offline.requests}")
    }

    @Test
    fun `no address, code or key ever reaches the logger`() {
        val transport =
            RecordingTransport(
                mapOf(
                    "POST /devices/link-code" to { HttpResponse(200, """{"linkCode":"$CODE"}""") },
                    "PUT /provisioning/abc123" to { HttpResponse(204, "") },
                ),
            )

        DeviceLinker(DefaultDevicesClient(transport), logger).link(target, secrets)

        val logged = logger.lines.joinToString("\n")
        assertEquals(listOf("msgr.devices link_provisioned"), logger.lines, "log lines")
        listOf("abc123", CODE, ACI).forEach { assertFalse(logged.contains(it), "the log carries $it: $logged") }
    }

    @Test
    fun `closing AccountSecrets after a link zeroes its copy of the key pair and refuses another use`() {
        val transport =
            RecordingTransport(
                mapOf(
                    "POST /devices/link-code" to { HttpResponse(200, """{"linkCode":"$CODE"}""") },
                    "PUT /provisioning/abc123" to { HttpResponse(204, "") },
                ),
            )
        val buffer = identity.serialize()
        val held = AccountSecrets(ACI, buffer, null)
        buffer.fill(0)

        val result = held.use { DeviceLinker(DefaultDevicesClient(transport)).link(target, it) }

        assertEquals(LinkResult.Linked, result, "result")
        assertTrue(held.isZeroed(), "AccountSecrets still holds a non-zero key pair after close")
        val refused = assertThrows(IllegalStateException::class.java) { held.withLinkCode(CODE) }
        assertEquals("AccountSecrets used after close", refused.message, "refusal")
    }

    @Test
    fun `the caller's own buffer zeroed after construction leaves the held copy intact until close`() {
        val buffer = identity.serialize()
        val held = AccountSecrets(ACI, buffer, null)
        buffer.fill(0)

        assertFalse(held.isZeroed(), "AccountSecrets shares the caller's buffer instead of copying it")
        val document = held.withLinkCode(CODE).use { String(ProvisioningEnvelope.plaintext(it), Charsets.UTF_8) }
        val keyPair = Json.parseToJsonElement(document).jsonObject["identityKeyPair"]?.jsonPrimitive?.content
        assertArrayEquals(identity.serialize(), Base64.getDecoder().decode(keyPair), "identityKeyPair in the plaintext")
        held.close()
        assertTrue(held.isZeroed(), "AccountSecrets still holds a non-zero key pair after close")
    }

    @Test
    fun `ProvisioningSecrets close zeroes its copy, and building the plaintext does not consume it`() {
        val provisioning = ProvisioningSecrets(ACI, identity.serialize(), CODE)

        ProvisioningEnvelope.plaintext(provisioning)

        assertFalse(provisioning.isZeroed(), "plaintext() zeroed the secrets' own copy, not just its read copy")
        assertArrayEquals(identity.serialize(), provisioning.identityKeyPair, "key pair after plaintext()")
        provisioning.close()
        assertTrue(provisioning.isZeroed(), "ProvisioningSecrets still holds a non-zero key pair after close")
        val after = provisioning.identityKeyPair
        assertTrue(after.all { it == 0.toByte() }, "key pair read after close: ${after.toList()}")
    }

    private companion object {
        const val ACI = "00000000-0000-4000-8000-000000000001"
        const val CODE = "Zm9vYmFyYmF6cXV4cXV1eHF1dXhxdXV4cXV1eHF1dXg"
    }
}
