package app.msgr.core.previews

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.SocketTimeoutException

/**
 * The sender-side fetch policy (MSGR-5.12-ANDROID), every bound on both sides of its boundary, over a recording
 * transport, a scripted resolver and a pinned clock — each failure named by its own [PreviewFailure], never one
 * generic "failed".
 */
class LinkPreviewFetcherTest {
    private val clock = FakeClock()

    private fun build(
        routes: Map<String, Scripted>,
        answers: Map<String, List<String>> = routes.keys.associate { hostOf(it) to listOf(PUBLIC_IP) },
    ): Triple<LinkPreviewFetcher, RecordingTransport, FakeResolver> {
        val transport = RecordingTransport(clock, routes)
        val resolver = FakeResolver(answers)
        return Triple(LinkPreviewFetcher(transport, resolver, clock::read), transport, resolver)
    }

    private fun hostOf(url: String): String = checkNotNull(LinkPreviewFetcher.hostOf(url)) { "no host in $url" }

    private fun LinkPreviewFetcher.Result.failure(): PreviewFailure? {
        val failed = this as? LinkPreviewFetcher.Result.Failed
        return failed?.failure
    }

    @Test
    fun `a page yields its title and description, and its og image is fetched too`() {
        val (fetcher, transport, _) =
            build(
                mapOf(
                    PAGE to Scripted(body = html(image = "/img.png")),
                    "https://example.org/img.png" to Scripted(contentType = "image/png", body = PNG),
                ),
            )

        val result = fetcher.generate(PAGE)

        val fetched = result as? LinkPreviewFetcher.Result.Fetched
        checkNotNull(fetched) { "generate gave $result" }
        assertEquals("Example page", fetched.meta.title, "title")
        assertEquals("An example description", fetched.meta.description, "description")
        assertArrayEquals(PNG, fetched.image, "image bytes")
        assertEquals(listOf(PAGE, "https://example.org/img.png"), transport.requests, "requests")
    }

    @Test
    fun `a url that is not https is refused before any lookup or request`() {
        val (fetcher, transport, resolver) = build(emptyMap())

        val result = fetcher.generate("http://example.org/")

        assertEquals(PreviewFailure.NotHttps, result.failure(), "result $result")
        assertEquals(emptyList<String>(), transport.requests, "requests")
        assertEquals(emptyList<String>(), resolver.lookups, "lookups")
    }

    @Test
    fun `every non-public address is refused with no request to it`() {
        val refused =
            (
                "127.0.0.1 10.0.0.1 172.16.0.1 172.31.255.254 192.168.1.1 169.254.1.1 0.0.0.0 100.64.0.1 224.0.0.1 " +
                    "::1 :: fc00::1 fd12::1 fe80::1 fec0::1 ff02::1 ::ffff:127.0.0.1 ::ffff:10.1.2.3"
                ).split(" ")

        refused.forEach { address ->
            val (fetcher, transport, _) =
                build(mapOf(PAGE to Scripted(body = html())), mapOf("example.org" to listOf(address)))

            val result = fetcher.generate(PAGE)

            assertEquals(PreviewFailure.ForbiddenAddress, result.failure(), "$address gave $result")
            assertEquals(emptyList<String>(), transport.requests, "$address was requested")
        }
    }

    @Test
    fun `one refused address among public ones refuses the host`() {
        val (fetcher, transport, _) =
            build(mapOf(PAGE to Scripted(body = html())), mapOf("example.org" to listOf(PUBLIC_IP, "10.0.0.1")))

        assertEquals(PreviewFailure.ForbiddenAddress, fetcher.generate(PAGE).failure(), "mixed answer")
        assertTrue(transport.requests.isEmpty(), "requested ${transport.requests}")
    }

    @Test
    fun `public addresses at the edges of refused ranges are allowed`() {
        val allowed = "172.15.255.255 172.32.0.1 100.63.255.255 100.128.0.1 11.0.0.1 2001:db8::1".split(" ")

        allowed.forEach { address ->
            val (fetcher, _, _) =
                build(mapOf(PAGE to Scripted(body = html())), mapOf("example.org" to listOf(address)))

            assertTrue(fetcher.generate(PAGE) is LinkPreviewFetcher.Result.Fetched, "$address was refused")
        }
    }

    @Test
    fun `three redirects are followed and a fourth is the redirect limit`() {
        val three = redirects(3)
        val (ok, okTransport, _) = build(three)

        assertTrue(ok.generate(hop(0)) is LinkPreviewFetcher.Result.Fetched, "3 redirects refused")
        assertEquals((0..3).map(::hop), okTransport.requests, "hops")

        val (limited, limitedTransport, _) = build(redirects(4))
        val result = limited.generate(hop(0))

        assertEquals(PreviewFailure.RedirectLimit, result.failure(), "4 redirects gave $result")
        assertEquals((0..3).map(::hop), limitedTransport.requests, "the 4th target was requested")
    }

    @Test
    fun `every redirect target is re-validated, so a redirect to a private address is refused unrequested`() {
        val (fetcher, transport, resolver) =
            build(
                mapOf(
                    PAGE to Scripted(status = 302, location = "https://internal.example/admin"),
                    "https://internal.example/admin" to Scripted(body = html()),
                ),
                mapOf("example.org" to listOf(PUBLIC_IP), "internal.example" to listOf("192.168.0.10")),
            )

        val result = fetcher.generate(PAGE)

        assertEquals(PreviewFailure.ForbiddenAddress, result.failure(), "result $result")
        assertEquals(listOf(PAGE), transport.requests, "the private target was requested")
        assertEquals(listOf("example.org", "internal.example"), resolver.lookups, "lookups")
    }

    @Test
    fun `a redirect to plain http is refused unrequested`() {
        val (fetcher, transport, _) =
            build(mapOf(PAGE to Scripted(status = 301, location = "http://example.org/")))

        assertEquals(PreviewFailure.NotHttps, fetcher.generate(PAGE).failure(), "http redirect")
        assertEquals(listOf(PAGE), transport.requests, "requests")
    }

    @Test
    fun `the whole fetch is bounded by ten seconds, a slow body ending in Timeout`() {
        // Each read advances the pinned clock past the budget: 11 reads of 1 s would end at 11 s.
        val body = ByteArray(11 * 8 * 1024) { 'a'.code.toByte() }
        val (fetcher, _, _) = build(mapOf(PAGE to Scripted(body = body, msPerRead = 1_000)))

        val result = fetcher.generate(PAGE)

        assertEquals(PreviewFailure.Timeout, result.failure(), "slow body gave $result")
    }

    @Test
    fun `a page read just inside the deadline is not a timeout`() {
        val body = html()
        val (fetcher, _, _) = build(mapOf(PAGE to Scripted(body = body, msPerRead = 4_000)))

        assertTrue(fetcher.generate(PAGE) is LinkPreviewFetcher.Result.Fetched, "a 2-read page timed out")
    }

    @Test
    fun `a transport timeout is Timeout and a refused connection is Network`() {
        val (timedOut, _, _) = build(mapOf(PAGE to Scripted(failure = SocketTimeoutException("slow"))))
        val (refused, _, _) = build(mapOf(PAGE to Scripted(failure = IOException("connection refused"))))

        assertEquals(PreviewFailure.Timeout, timedOut.generate(PAGE).failure(), "timeout")
        assertEquals(PreviewFailure.Network, refused.generate(PAGE).failure(), "network")
    }

    @Test
    fun `HTML over 1 MiB is TooLarge and reading stops one byte past the cap`() {
        val cap = LinkPreviewFetcher.MAX_HTML_BYTES
        val (fetcher, transport, _) = build(mapOf(PAGE to Scripted(body = ByteArray(cap.toInt() + 4096))))

        assertEquals(PreviewFailure.TooLarge, fetcher.generate(PAGE).failure(), "over the cap")
        val read = checkNotNull(transport.bytesRead[PAGE])
        assertTrue(read <= cap + 1, "read $read bytes past a $cap cap")
        assertTrue(PAGE in transport.closed, "the oversized body was not abandoned")
    }

    @Test
    fun `HTML of exactly 1 MiB is read`() {
        val cap = LinkPreviewFetcher.MAX_HTML_BYTES.toInt()
        val page = html()
        val body = page + ByteArray(cap - page.size) { ' '.code.toByte() }
        val (fetcher, _, _) = build(mapOf(PAGE to Scripted(body = body)))

        assertTrue(fetcher.generate(PAGE) is LinkPreviewFetcher.Result.Fetched, "a page at the cap was refused")
    }

    @Test
    fun `a declared Content-Length over the cap is refused before reading`() {
        val (fetcher, transport, _) =
            build(mapOf(PAGE to Scripted(body = html(), contentLength = LinkPreviewFetcher.MAX_HTML_BYTES + 1)))

        assertEquals(PreviewFailure.TooLarge, fetcher.generate(PAGE).failure(), "declared length")
        assertEquals(null, transport.bytesRead[PAGE], "the body was read")
    }

    @Test
    fun `an image over 5 MiB leaves the preview without an image, naming TooLarge`() {
        val cap = LinkPreviewFetcher.MAX_IMAGE_BYTES
        val image = "https://example.org/big.jpg"
        val (fetcher, transport, _) =
            build(
                mapOf(
                    PAGE to Scripted(body = html(image = image)),
                    image to Scripted(contentType = "image/jpeg", body = ByteArray(cap.toInt() + 1)),
                ),
            )

        val fetched = fetcher.generate(PAGE) as? LinkPreviewFetcher.Result.Fetched
        checkNotNull(fetched) { "a too-large image failed the whole preview" }
        assertEquals(null, fetched.image, "image kept")
        assertEquals(PreviewFailure.TooLarge, fetched.imageFailure, "image failure")
        assertTrue(checkNotNull(transport.bytesRead[image]) <= cap + 1, "read past the image cap")
    }

    @Test
    fun `an image that is not a raster type, or not https, is not kept`() {
        val svg = "https://example.org/logo.svg"
        val (fetcher, transport, _) =
            build(
                mapOf(
                    PAGE to Scripted(body = html(image = svg)),
                    svg to Scripted(contentType = "image/svg+xml", body = "<svg/>".toByteArray()),
                ),
            )
        val fetched = fetcher.generate(PAGE) as LinkPreviewFetcher.Result.Fetched

        assertEquals(PreviewFailure.BadMetadata, fetched.imageFailure, "svg")

        val (plain, plainTransport, _) =
            build(mapOf(PAGE to Scripted(body = html(image = "http://example.org/a.png"))))
        val noImage = plain.generate(PAGE) as LinkPreviewFetcher.Result.Fetched

        assertEquals(null, noImage.image, "http image kept")
        assertEquals(listOf(PAGE), plainTransport.requests, "the http image was requested")
        assertEquals(listOf(PAGE, svg), transport.requests, "requests")
    }

    @Test
    fun `a page with neither title nor description, a non-HTML page, or an error status is BadMetadata`() {
        val bare = "<html><body>nothing</body></html>".toByteArray()
        val cases =
            listOf(
                Scripted(body = bare),
                Scripted(contentType = "application/json", body = html()),
                Scripted(status = 404, body = html()),
            )

        cases.forEach { reply ->
            val (fetcher, _, _) = build(mapOf(PAGE to reply))

            assertEquals(PreviewFailure.BadMetadata, fetcher.generate(PAGE).failure(), "status ${reply.status}")
        }
    }

    @Test
    fun `a host that does not resolve is Network`() {
        val (fetcher, transport, _) = build(mapOf(PAGE to Scripted(body = html())), emptyMap())

        assertEquals(PreviewFailure.Network, fetcher.generate(PAGE).failure(), "unresolvable host")
        assertTrue(transport.requests.isEmpty(), "requested ${transport.requests}")
    }

    @Test
    fun `userinfo in a url is refused`() {
        val (fetcher, transport, _) = build(emptyMap())

        assertEquals(PreviewFailure.NotHttps, fetcher.generate("https://user@example.org/").failure(), "userinfo")
        assertTrue(transport.requests.isEmpty(), "requested ${transport.requests}")
    }

    /** [count] redirects from hop 0 to hop [count], whose page is HTML. */
    private fun redirects(count: Int): Map<String, Scripted> = (0..count).associate { index ->
        hop(index) to
            if (index < count) Scripted(status = 307, location = hop(index + 1)) else Scripted(body = html())
    }

    private fun hop(index: Int): String = "https://example.org/hop$index"

    private companion object {
        const val PAGE = "https://example.org/"
        val PNG = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())
    }
}
