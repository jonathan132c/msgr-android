package app.msgr.core.previews

import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.UnknownHostException

/** A pinned clock the fakes advance; nothing in these tests sleeps. */
class FakeClock(
    var now: Long = 1_700_000_000_000L,
) {
    fun read(): Long = now
}

/** One scripted reply: status, headers and a body stream (advancing [FakeClock] per read when [msPerRead] > 0). */
// detekt LongParameterList: every field is defaulted; each test names the one or two it varies.
@Suppress("LongParameterList")
class Scripted(
    val status: Int = 200,
    val contentType: String? = "text/html; charset=utf-8",
    val location: String? = null,
    val contentLength: Long? = null,
    val body: ByteArray = ByteArray(0),
    val msPerRead: Long = 0,
    val failure: IOException? = null,
)

/**
 * A recording [PreviewTransport]: every request it receives is in [requests] (the signal the zero-fetch assertions
 * read), and [bytesRead] counts what the fetcher pulled from each body — proof that a capped read stopped at the cap.
 */
class RecordingTransport(
    private val clock: FakeClock,
    private val routes: Map<String, Scripted>,
) : PreviewTransport {
    val requests = mutableListOf<String>()
    val bytesRead = mutableMapOf<String, Long>()
    val closed = mutableSetOf<String>()

    override fun get(
        url: String,
        timeoutMs: Long,
    ): PreviewResponse {
        requests += url
        val reply = routes[url] ?: throw IOException("no route for $url")
        reply.failure?.let { throw it }
        val stream = CountingStream(reply.body, reply.msPerRead) { count -> bytesRead[url] = count }
        return PreviewResponse(
            reply.status,
            reply.location,
            reply.contentType,
            reply.contentLength,
            object : InputStream() {
                override fun read(): Int = stream.read()

                override fun read(
                    b: ByteArray,
                    off: Int,
                    len: Int,
                ): Int = stream.read(b, off, len)

                override fun close() {
                    closed += url
                }
            },
        )
    }

    private inner class CountingStream(
        private val bytes: ByteArray,
        private val msPerRead: Long,
        private val onCount: (Long) -> Unit,
    ) : InputStream() {
        private var position = 0

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and BYTE
        }

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int {
            clock.now += msPerRead
            if (position >= bytes.size) return -1
            val count = minOf(len, bytes.size - position)
            bytes.copyInto(b, off, position, position + count)
            position += count
            onCount(position.toLong())
            return count
        }
    }

    private companion object {
        const val BYTE = 0xff
    }
}

/** A resolver answering from [answers] by host; unknown hosts do not resolve. Records every lookup. */
class FakeResolver(
    private val answers: Map<String, List<String>>,
) : HostResolver {
    val lookups = mutableListOf<String>()

    override fun resolve(host: String): List<InetAddress> {
        lookups += host
        val literal = answers[host] ?: throw UnknownHostException(host)
        return literal.map { InetAddress.getByName(it) }
    }
}

/** The public address every "good" host resolves to (TEST-NET-3 is public unicast as far as the policy goes). */
const val PUBLIC_IP = "203.0.113.7"

fun html(
    title: String = "Example page",
    description: String? = "An example description",
    image: String? = null,
): ByteArray {
    val meta =
        listOfNotNull(
            description?.let { """<meta property="og:description" content="$it">""" },
            image?.let { """<meta property="og:image" content="$it">""" },
        ).joinToString("")
    return "<html><head><title>$title</title>$meta</head><body>hi</body></html>".toByteArray(Charsets.UTF_8)
}
