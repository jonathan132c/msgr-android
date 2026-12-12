package app.msgr.core.config

import app.msgr.core.log.Logger
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.io.IOException

/**
 * MSGR-31.7-ANDROID AC1/AC2 (the :core half): the HD default through the production path, ConfigClient.fetch ->
 * HdDefaults.refresh/current, over a stubbed config that is on, off or failing, and an in-memory cache.
 */
class HdDefaultsTest {
    private val logger = RecordingLogger()
    private val cache = MemoryCache()
    private var reply: () -> HttpResponse = { throw IOException("offline") }
    private val defaults =
        HdDefaults(
            ConfigClient(
                object : HttpTransport {
                    override fun execute(request: HttpRequest): HttpResponse = reply()
                },
                logger,
            ),
            cache,
        )

    private fun stub(
        status: Int,
        body: String,
    ) {
        reply = { HttpResponse(status, body) }
    }

    private fun on() = stub(200, """{"media":{"hdDefault":true}}""")

    private fun off() = stub(200, """{"media":{"hdDefault":false}}""")

    @Test
    fun `stub on gives true and stores it`() {
        on()

        assertEquals(true, defaults.refresh(), "refresh with hdDefault true")
        assertEquals(true, cache.value, "the stored default after a fetch of true")
        assertEquals(true, defaults.current(), "current() after a fetch of true")
    }

    @Test
    fun `stub off gives false and stores false`() {
        off()

        assertEquals(false, defaults.refresh(), "refresh with hdDefault false")
        assertEquals(false, cache.value, "the stored default after a fetch of false")
    }

    @Test
    fun `failing with nothing cached gives false, stores nothing and logs one event`() {
        assertEquals(false, defaults.refresh(), "refresh failing with an empty cache")
        assertNull(cache.value, "the cache after a failure with nothing cached")
        assertEquals(listOf("msgr.config/config_fetch_failed"), logger.events, "log lines")
        assertEquals(false, defaults.current(), "current() with an empty cache")
    }

    @Test
    fun `an earlier fetch of true then a later launch whose fetch fails gives true from the cache`() {
        on()
        defaults.refresh()
        reply = { throw IOException("offline") }

        assertEquals(true, defaults.refresh(), "refresh failing with a cached true")
        assertEquals(true, cache.value, "the cache is unchanged by the failure")
        assertEquals(true, defaults.current(), "current() with a cached true")
    }

    @Test
    fun `every failure boundary keeps a cached true and never overwrites it`() {
        cache.value = true
        val failures: List<() -> Unit> =
            listOf(
                { reply = { throw IOException("offline") } },
                { stub(401, "{}") },
                { stub(500, """{"media":{"hdDefault":false}}""") },
                { stub(200, "not json") },
                { stub(200, """{"media":{}}""") },
                { stub(200, """{"media":{"hdDefault":"false"}}""") },
            )
        failures.forEachIndexed { index, arrange ->
            arrange()

            assertEquals(true, defaults.refresh(), "refresh under failure #$index")
            assertEquals(true, cache.value, "the cache after failure #$index")
        }
    }

    @Test
    fun `a later successful false replaces a cached true, the server wins`() {
        cache.value = true
        off()

        assertEquals(false, defaults.refresh(), "refresh with a cached true and a fetched false")
        assertEquals(false, cache.value, "the cache follows the server")
    }

    @Test
    fun `the one default rule is fetched, else cached, else off`() {
        val cases =
            listOf(
                Triple(true, true, true),
                Triple(true, false, true),
                Triple(true, null, true),
                Triple(false, true, false),
                Triple(false, false, false),
                Triple(false, null, false),
                Triple(null, true, true),
                Triple(null, false, false),
                Triple(null, null, false),
            )
        cases.forEach { (fetched, cached, expected) ->
            assertEquals(expected, HdDefaults.resolve(fetched, cached), "resolve(fetched=$fetched, cached=$cached)")
        }
    }

    private class MemoryCache : HdDefaultCache {
        var value: Boolean? = null

        override fun read(): Boolean? = value

        override fun write(value: Boolean) {
            this.value = value
        }
    }

    private class RecordingLogger : Logger {
        val events = mutableListOf<String>()

        override fun info(tag: String, event: String) {
            events += "$tag/$event"
        }

        override fun warn(tag: String, event: String) {
            events += "$tag/$event"
        }

        override fun error(tag: String, event: String, throwable: Throwable) {
            events += "$tag/$event"
        }
    }
}
