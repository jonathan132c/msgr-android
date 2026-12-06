package app.msgr.core.devices

import app.msgr.core.camera.QrClassification
import app.msgr.core.camera.QrPayload
import app.msgr.core.profile.ProfileKey
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.ecc.ECKeyPair
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

/**
 * MSGR-31.13-ANDROID AC2: a desktop link code scanned by the camera opens the confirm step and sends NOTHING; only
 * "Link this device" ([LinkConfirmation.confirm]) sends the link — exactly one POST /devices/link-code + PUT
 * /provisioning/{address} — and a second tap while it runs sends nothing more. The relay is a recording fake transport.
 */
class CameraLinkConfirmGateTest {
    private class RecordingRelay : HttpTransport {
        val requests: MutableList<HttpRequest> = CopyOnWriteArrayList()

        /** Completed once a request arrives while [hold] is set, so a test can tap again mid-link. */
        var hold: CompletableDeferred<Unit>? = null
        val reached = CompletableDeferred<Unit>()

        override fun execute(request: HttpRequest): HttpResponse {
            requests += request
            reached.complete(Unit)
            hold?.let { runBlocking { withTimeout(WAIT_MS) { it.await() } } }
            return when ("${request.method} ${request.path}") {
                "POST /devices/link-code" -> HttpResponse(200, """{"linkCode":"code-1"}""")
                "PUT /provisioning/abc123" -> HttpResponse(204, "")
                else -> HttpResponse(404, "{}")
            }
        }

        val provisioningCalls get() = requests.map { "${it.method} ${it.path}" }
    }

    private val newDevice = ECKeyPair.generate()
    private val code =
        "msgr://link?address=abc123&key=" +
            Base64.getUrlEncoder().withoutPadding().encodeToString(newDevice.publicKey.serialize())
    private val identity = IdentityKeyPair.generate()
    private val relay = RecordingRelay()

    /** The confirm step the chip's tap opens, linking through the real DeviceLinker over [relay]. */
    private fun tapChip(): LinkConfirmation {
        val payload = QrClassification.classify(code, BASE)
        val target = (payload as? QrPayload.DesktopLink)?.target ?: error("the code classified as $payload")
        return LinkConfirmation(target) { scanned, _ ->
            AccountSecrets(ACI, identity.serialize(), ProfileKey.generate()).use {
                DeviceLinker(DefaultDevicesClient(relay)).link(scanned, it)
            }
        }
    }

    @Test
    fun `the chip's tap opens the confirm step with zero provisioning calls, and confirm makes exactly one link`() {
        val sheet = tapChip()

        assertEquals(emptyList<String>(), relay.provisioningCalls, "calls before Link this device")

        val result = runBlocking { sheet.confirm("Work laptop") }

        assertEquals(LinkResult.Linked, result, "the confirmed link")
        assertEquals(LINK, relay.provisioningCalls, "calls after Link this device")
    }

    // detekt InjectDispatcher: the first confirm must run on another thread while the relay holds its request.
    @Suppress("InjectDispatcher")
    @Test
    fun `a second tap while the link runs sends nothing more`() {
        val sheet = tapChip()
        val release = CompletableDeferred<Unit>()
        relay.hold = release

        runBlocking {
            val first = async(Dispatchers.IO) { sheet.confirm("Work laptop") }
            withTimeout(WAIT_MS) { relay.reached.await() }
            assertTrue(sheet.busy, "the sheet is not busy while its link runs")

            assertNull(sheet.confirm("Work laptop"), "a second tap while linking")

            relay.hold = null
            release.complete(Unit)
            assertEquals(LinkResult.Linked, withTimeout(WAIT_MS) { first.await() }, "the first link")
        }
        assertEquals(LINK, relay.provisioningCalls, "calls after two taps")
    }

    private companion object {
        const val BASE = "https://msgr.example"
        const val ACI = "0b000000-0000-4000-8000-00000000000b"
        const val WAIT_MS = 10_000L
        val LINK = listOf("POST /devices/link-code", "PUT /provisioning/abc123")
    }
}
