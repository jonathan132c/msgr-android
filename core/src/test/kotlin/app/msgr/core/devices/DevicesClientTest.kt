package app.msgr.core.devices

import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * The linked-devices wire contract (MSGR-7.2-ANDROID over msgr-server src/devices/routes.ts): request snapshots, the
 * GET /devices shape, the typed failures, the refusals made before any request, and [OwnDevices]' cache.
 */
class DevicesClientTest {
    private class Fake(
        var reply: HttpResponse = HttpResponse(200, "{}"),
    ) : HttpTransport {
        val requests = mutableListOf<HttpRequest>()

        override fun execute(request: HttpRequest): HttpResponse {
            requests += request
            return reply
        }
    }

    @Test
    fun `GET devices maps the server's rows, ordered by id, primary first`() {
        val fake =
            Fake(
                HttpResponse(
                    200,
                    """{"devices":[{"deviceId":2,"name":"Tablet","created":1700000000000,"lastSeen":1700000500000},""" +
                        """{"deviceId":1,"name":null,"created":1600000000000,"lastSeen":1700000600000}]}""",
                ),
            )

        val result = DefaultDevicesClient(fake).list()

        val expected =
            listOf(
                LinkedDevice(1, null, 1_600_000_000_000, 1_700_000_600_000),
                LinkedDevice(2, "Tablet", 1_700_000_000_000, 1_700_000_500_000),
            )
        assertEquals(DevicesResult.Success(expected), result, "list")
        assertEquals(listOf(HttpRequest(HttpMethod.GET, "/devices", null, true)), fake.requests, "request")
        assertEquals(true, expected[0].primary, "device 1 is the primary")
    }

    @Test
    fun `a list outside the contract is InvalidResponse, and 403 from a linked device is NotPrimary`() {
        val array = DefaultDevicesClient(Fake(HttpResponse(200, "[]"))).list()
        assertEquals(DevicesFailure.InvalidResponse, array, "array")
        assertEquals(DevicesFailure.NotPrimary, DefaultDevicesClient(Fake(HttpResponse(403, "{}"))).list(), "403")
    }

    @Test
    fun `DELETE devices id unlinks, and the primary is refused without a request`() {
        val fake = Fake(HttpResponse(204, ""))

        assertEquals(DevicesResult.Success(Unit), DefaultDevicesClient(fake).unlink(2), "unlink 2")
        assertEquals(DevicesFailure.InvalidRequest, DefaultDevicesClient(fake).unlink(1), "unlink 1")
        assertEquals(listOf(HttpRequest(HttpMethod.DELETE, "/devices/2", null, true)), fake.requests, "requests")
    }

    @Test
    fun `POST link-code sends an empty object and reads the code`() {
        val fake = Fake(HttpResponse(200, """{"linkCode":"abc_DEF-123"}"""))

        assertEquals(DevicesResult.Success("abc_DEF-123"), DefaultDevicesClient(fake).linkCode(), "code")
        assertEquals(listOf(HttpRequest(HttpMethod.POST, "/devices/link-code", "{}", true)), fake.requests, "request")
    }

    @Test
    fun `a link code that is not one path segment is InvalidResponse`() {
        val fake = Fake(HttpResponse(200, """{"linkCode":"../x"}"""))

        assertEquals(DevicesFailure.InvalidResponse, DefaultDevicesClient(fake).linkCode(), "code")
    }

    @Test
    fun `PUT provisioning refuses an unsafe address or an oversized body before any request`() {
        val fake = Fake(HttpResponse(204, ""))
        val small = ProvisioningBody("e", "n", "c")
        val huge = ProvisioningBody("e", "n", "c".repeat(ProvisioningEnvelope.MAX_BODY_BYTES))

        assertEquals(DevicesFailure.InvalidRequest, DefaultDevicesClient(fake).provision("a/b", small), "address")
        assertEquals(DevicesFailure.InvalidRequest, DefaultDevicesClient(fake).provision("abc", huge), "size")
        assertEquals(DevicesResult.Success(Unit), DefaultDevicesClient(fake).provision("abc", small), "sent")
        val expected = HttpRequest(HttpMethod.PUT, "/provisioning/abc", small.json(), true)
        assertEquals(listOf(expected), fake.requests, "requests")
    }

    @Test
    fun `OwnDevices fetches once when asked before any refresh, keeps the last list, and forgets an unlinked id`() {
        val two = """{"devices":[{"deviceId":1,"created":0,"lastSeen":0},{"deviceId":2,"created":0,"lastSeen":0}]}"""
        val fake = Fake(HttpResponse(200, two))
        val own = OwnDevices(DefaultDevicesClient(fake))

        assertEquals(listOf(1, 2), own.deviceIds(), "first read")
        fake.reply = HttpResponse(500, "{}")
        own.refresh()
        assertEquals(listOf(1, 2), own.deviceIds(), "after a failed refresh")
        own.forget(2)
        assertEquals(listOf(1), own.devices.value?.map { it.id }, "after forget")
        assertEquals(2, fake.requests.size, "requests: ${fake.requests}")
    }

    @Test
    fun `the name typed when linking labels the one device the link added, until the server names it`() {
        val before = """{"devices":[{"deviceId":1,"created":0,"lastSeen":0},{"deviceId":2,"created":0,"lastSeen":0}]}"""
        val after =
            """{"devices":[{"deviceId":1,"created":0,"lastSeen":0},{"deviceId":2,"created":0,"lastSeen":0},""" +
                """{"deviceId":3,"created":0,"lastSeen":0}]}"""
        val fake = Fake(HttpResponse(200, before))
        val own = OwnDevices(DefaultDevicesClient(fake))
        own.refresh()

        fake.reply = HttpResponse(200, after)
        own.refreshAfterLink("  Work laptop ")

        val names = own.devices.value?.associate { it.id to it.name }
        assertEquals(mapOf(1 to null, 2 to null, 3 to "Work laptop"), names, "after the link")
        own.refresh()
        assertEquals("Work laptop", own.devices.value?.single { it.id == 3 }?.name, "kept across a refresh")

        fake.reply = HttpResponse(200, after.replace("""{"deviceId":3,""", """{"deviceId":3,"name":"Pixel","""))
        own.refresh()
        assertEquals("Pixel", own.devices.value?.single { it.id == 3 }?.name, "the server's name wins")

        own.forget(3)
        fake.reply = HttpResponse(200, after)
        own.refresh()
        assertNull(own.devices.value?.single { it.id == 3 }?.name, "an unlinked id loses its label")
    }

    @Test
    fun `a blank name, or more than one new unnamed device, labels nothing`() {
        val one = """{"devices":[{"deviceId":1,"created":0,"lastSeen":0}]}"""
        val three =
            """{"devices":[{"deviceId":1,"created":0,"lastSeen":0},{"deviceId":2,"created":0,"lastSeen":0},""" +
                """{"deviceId":3,"created":0,"lastSeen":0}]}"""
        val fake = Fake(HttpResponse(200, one))
        val own = OwnDevices(DefaultDevicesClient(fake))
        own.refresh()

        fake.reply = HttpResponse(200, three)
        own.refreshAfterLink("Tablet")
        assertEquals(listOf(null, null, null), own.devices.value?.map { it.name }, "ambiguous")

        val blank = OwnDevices(DefaultDevicesClient(Fake(HttpResponse(200, one))))
        blank.refresh()
        blank.refreshAfterLink("   ")
        assertEquals(listOf<String?>(null), blank.devices.value?.map { it.name }, "blank")
    }

    @Test
    fun `OwnDevices never retries per read after a failed first fetch`() {
        val fake = Fake(HttpResponse(403, "{}"))
        val own = OwnDevices(DefaultDevicesClient(fake))

        assertNull(own.deviceIds(), "first read")
        assertNull(own.deviceIds(), "second read")
        assertEquals(1, fake.requests.size, "requests: ${fake.requests}")
    }
}
