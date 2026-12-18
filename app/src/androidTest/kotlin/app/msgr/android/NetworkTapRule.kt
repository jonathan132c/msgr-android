package app.msgr.android

import org.junit.Assert.assertTrue
import org.junit.rules.ExternalResource
import java.io.IOException
import java.net.HttpURLConnection
import java.net.ProtocolException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList

/**
 * MSGR-31.9-ANDROID: a network interceptor. For the length of a test it is the process's default [ProxySelector], which
 * every `HttpURLConnection` (ML Kit's datatransport among them) and every `OkHttpClient` built afterwards asks before it
 * connects, so it SEES each request's URI. A URI outside [relayHosts] is recorded and REFUSED with a
 * [ProtocolException] (an [IOException] the HTTP stacks do not retry), so a request that would leave the device fails
 * the code that made it once; the relay's own (loopback) requests are recorded and let through. [positiveControl] proves the tap sees traffic at all: a request it must record and refuse. A tap that never
 * saw anything would pass every "no request" claim, so each test that uses one runs the control.
 */
internal class NetworkTapRule(
    private val relayHosts: Set<String> = setOf("localhost", "127.0.0.1"),
) : ExternalResource() {
    private val seen = CopyOnWriteArrayList<URI>()
    private var previous: ProxySelector? = null

    /** Every URI asked about since the last [clear], the relay's included. */
    val requests: List<URI> get() = seen.toList()

    /** The requests that are NOT the relay's: what must stay empty. */
    val outsideRelay: List<URI> get() = seen.filter { it.host !in relayHosts }

    fun clear() = seen.clear()

    override fun before() {
        previous = ProxySelector.getDefault()
        ProxySelector.setDefault(
            object : ProxySelector() {
                override fun select(uri: URI): List<Proxy> {
                    seen += uri
                    if (uri.host in relayHosts) return listOf(Proxy.NO_PROXY)
                    // A ProtocolException, not a plain IOException: the HTTP stacks (Android's HttpURLConnection and
                    // OkHttp) treat any other IOException here as recoverable and select again without end, each retry
                    // recorded until the heap runs out. Nor a refusing proxy: HttpURLConnection then falls back to a
                    // direct connection and the request leaves the device.
                    throw ProtocolException("NetworkTapRule refuses a request to ${uri.host}")
                }

                override fun connectFailed(
                    uri: URI,
                    sa: SocketAddress,
                    ioe: IOException,
                ) = Unit
            },
        )
    }

    override fun after() {
        ProxySelector.setDefault(previous)
    }

    /**
     * Makes a request the tap must record and refuse (an HttpURLConnection to a host that does not exist) and asserts it
     * did both: it is in [outsideRelay] and the connection failed. Run it AFTER the claim under test, so the claim's
     * "none" is read before the control adds one, and [clear] before the next claim.
     */
    fun positiveControl() {
        val before = outsideRelay.size
        var refused = false
        try {
            val connection = URL(CONTROL_URL).openConnection() as HttpURLConnection
            connection.connectTimeout = CONTROL_TIMEOUT_MS
            connection.connect()
        } catch (e: IOException) {
            refused = true
        }
        assertTrue("the positive control request was not refused", refused)
        assertTrue("the tap did not record the positive control: $requests", outsideRelay.size == before + 1)
    }

    private companion object {
        const val CONTROL_URL = "https://example.invalid/control"
        const val CONTROL_TIMEOUT_MS = 3_000
    }
}
