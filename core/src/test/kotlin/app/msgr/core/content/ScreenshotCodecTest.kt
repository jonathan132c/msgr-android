package app.msgr.core.content

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** MSGR-33.9-ANDROID: the screenshotPolicy / screenshotLock documents and the text's blockScreenshotters flag. */
class ScreenshotCodecTest {
    @Test
    fun `a policy and a lock write their keys in ascending order`() {
        assertEquals(
            """{"blockScreenshotters":true,"kind":"screenshotPolicy","timestamp":$T,"v":1}""",
            ContentCodec.encodeJson(Content.ScreenshotPolicy(T, true)),
        )
        assertEquals(
            """{"kind":"screenshotLock","locked":false,"timestamp":$T,"v":1}""",
            ContentCodec.encodeJson(Content.ScreenshotLock(T, false)),
        )
    }

    @Test
    fun `both documents round trip through the padded form`() {
        listOf(Content.ScreenshotPolicy(T, true), Content.ScreenshotPolicy(T, false), Content.ScreenshotLock(T, true))
            .forEach { assertEquals(it, ContentCodec.decode(ContentCodec.encode(it)), "$it") }
    }

    @Test
    fun `a missing or mistyped field makes the document Unsupported with its kind`() {
        val bad =
            mapOf(
                """{"kind":"screenshotPolicy","timestamp":$T,"v":1}""" to "screenshotPolicy",
                policy(flag = "\"true\"") to "screenshotPolicy",
                policy(flag = "1") to "screenshotPolicy",
                """{"blockScreenshotters":true,"kind":"screenshotPolicy","v":1}""" to "screenshotPolicy",
                policy(flag = "true", timestamp = "\"$T\"") to "screenshotPolicy",
                """{"kind":"screenshotLock","timestamp":$T,"v":1}""" to "screenshotLock",
                lock(locked = "null") to "screenshotLock",
                lock(locked = "\"false\"") to "screenshotLock",
            )
        bad.forEach { (json, kind) ->
            assertEquals(Content.Unsupported(kind), ContentCodec.decodeJson(json), "decoded $json")
        }
    }

    @Test
    fun `reading ignores key order`() {
        assertEquals(
            Content.ScreenshotPolicy(T, true),
            ContentCodec.decodeJson("""{"v":1,"kind":"screenshotPolicy","timestamp":$T,"blockScreenshotters":true}"""),
        )
    }

    @Test
    fun `a text carries the flag only when true and after its other optional fields`() {
        val timed = Content.Text(T, "hi", expireTimerSeconds = 60)
        val plain = ContentCodec.encodeJson(timed)
        val flagged = ContentCodec.encodeJson(timed.copy(blockScreenshotters = true))

        assertFalse("blockScreenshotters" in plain, "an unflagged text must not name the field: $plain")
        assertEquals(plain.dropLast(1) + ""","blockScreenshotters":true}""", flagged, "flagged text: $flagged")
    }

    @Test
    fun `a non-boolean text flag reads as absent and the text still reads`() {
        listOf("\"yes\"", "1", "null", "[]").forEach { value ->
            val decoded = ContentCodec.decodeJson(text(flag = value))
            assertEquals(Content.Text(T, "hi"), decoded, "value $value decoded as $decoded")
        }
    }

    @Test
    fun `a text with the flag false or absent reads false and true reads true`() {
        val on = ContentCodec.decodeJson(text(flag = "true"))
        val off = ContentCodec.decodeJson(text(flag = "false"))

        assertTrue((on as Content.Text).blockScreenshotters, "true read as $on")
        assertFalse((off as Content.Text).blockScreenshotters, "false read as $off")
    }

    @Test
    fun `toString never prints a requirement or a lock state`() {
        assertFalse("true" in Content.ScreenshotPolicy(T, true).toString())
        assertFalse("true" in Content.ScreenshotLock(T, true).toString())
    }

    private fun policy(
        flag: String,
        timestamp: String = "$T",
    ) = """{"blockScreenshotters":$flag,"kind":"screenshotPolicy","timestamp":$timestamp,"v":1}"""

    private fun lock(locked: String) = """{"kind":"screenshotLock","locked":$locked,"timestamp":$T,"v":1}"""

    private fun text(flag: String) = """{"v":1,"kind":"text","timestamp":$T,"body":"hi","blockScreenshotters":$flag}"""

    private companion object {
        const val T = 1_800_000_000_000L
    }
}
