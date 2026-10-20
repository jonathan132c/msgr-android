package app.msgr.android.net

import app.msgr.core.previews.HostResolver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * The preview client's socket-side guard (MSGR-5.12-ANDROID): the Dns OkHttp connects with refuses any answer :core's
 * AddressPolicy refuses, so a rebinding host cannot reach a private address after the fetcher's own check; and a
 * non-https url never leaves the transport.
 */
class PreviewHttpTest {
    private fun resolving(vararg addresses: String) = HostResolver { addresses.map { InetAddress.getByName(it) } }

    @Test
    fun `a public answer is handed to OkHttp unchanged`() {
        val dns = PreviewHttp.GuardedDns(resolving("203.0.113.7", "2001:db8::1"))

        val answer = dns.lookup("example.org").map { it.hostAddress }

        assertEquals(listOf("203.0.113.7", "2001:db8:0:0:0:0:0:1"), answer, "answer")
    }

    @Test
    fun `any refused address fails the whole lookup`() {
        listOf("127.0.0.1", "10.1.2.3", "192.168.0.1", "169.254.169.254", "::1", "fd00::1").forEach { refused ->
            val dns = PreviewHttp.GuardedDns(resolving("203.0.113.7", refused))

            assertThrows<UnknownHostException>("$refused was let through") { dns.lookup("rebinding.example") }
        }
    }

    @Test
    fun `a non-https url is refused before any request`() {
        val http = PreviewHttp(PreviewHttp.newClient(resolving("203.0.113.7")))

        assertThrows<IOException>("http was requested") { http.get("http://example.org/", 1_000) }
        assertThrows<IOException>("an unparseable url was requested") { http.get("https://", 1_000) }
    }
}
