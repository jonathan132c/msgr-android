package app.msgr.core.conversation

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.function.ThrowingSupplier
import java.time.Duration

/**
 * MSGR-5.10-ANDROID: which parts of a text message are links. Only absolute http(s) URLs with a host; the destination
 * is the exact typed substring (query and fragment kept byte for byte), sentence punctuation stays outside it, and
 * every other scheme is inert text.
 */
class MessageLinksTest {
    private companion object {
        /** A received body of this size took minutes on the quadratic parser; linear parsing takes milliseconds. */
        const val LONG = 1_000_000

        /** Generous for a loaded CI host, still orders of magnitude below the quadratic parse. */
        const val BOUND_SECONDS = 10L
    }

    private fun urls(body: String): List<String> = MessageLinks.find(body).map { it.url }

    @Test
    fun `a single http or https URL is one link covering exactly its text`() {
        val body = "see https://ex.ample/path now"
        val spans = MessageLinks.find(body)

        assertEquals(listOf(LinkSpan(4, 25, "https://ex.ample/path")), spans, "spans of $body")
        val span = spans.single()
        assertEquals(span.url, body.substring(span.start, span.end), "url is the substring")
        assertEquals(listOf("http://ex.ample"), urls("http://ex.ample"), "plain http")
    }

    @Test
    fun `two URLs in one body are two links in order`() {
        val found = urls("first https://a.example/x and then http://b.example/y?z=1")

        assertEquals(listOf("https://a.example/x", "http://b.example/y?z=1"), found, "two links")
    }

    @Test
    fun `trailing sentence punctuation and an unbalanced closing bracket stay outside the link`() {
        listOf('.', ',', '!', '?', ';', ':', ')', '…').forEach { mark ->
            val found = urls("Look at https://ex.ample/a?q=1#frag$mark Then more")
            assertEquals(listOf("https://ex.ample/a?q=1#frag"), found, "with trailing '$mark'")
        }
        assertEquals(listOf("https://ex.ample"), urls("(see https://ex.ample)."), "bracketed")
        assertEquals(listOf("https://ex.ample"), urls("https://ex.ample."), "dot after a bare host")
    }

    @Test
    fun `a closing bracket the link itself opened stays inside it`() {
        val found = urls("(https://en.example/wiki/Thing_(disambiguation))")

        assertEquals(listOf("https://en.example/wiki/Thing_(disambiguation)"), found, "balanced brackets")
    }

    @Test
    fun `query string and fragment are kept byte for byte`() {
        val url = "https://ex.ample/a%20b/c?q=1&r=%E2%9C%93&empty=#sec-2/x?y"

        assertEquals(listOf(url), urls("go $url"), "query and fragment")
        assertEquals(listOf("https://ex.ample:8443/p"), urls("https://ex.ample:8443/p"), "port")
    }

    @Test
    fun `an internationalized host is a link and is not rewritten`() {
        assertEquals(listOf("https://über.example/pfad"), urls("Siehe https://über.example/pfad."), "IDN host")
    }

    @Test
    fun `a multiline body finds the URL on each line`() {
        val found = urls("one https://a.example/1\ntwo https://b.example/2\r\nthree http://c.example")

        assertEquals(listOf("https://a.example/1", "https://b.example/2", "http://c.example"), found, "per line")
    }

    @Test
    fun `an uppercase scheme is still a link and keeps its case`() {
        assertEquals(listOf("HTTP://EX.AMPLE/A"), urls("HTTP://EX.AMPLE/A"), "uppercase")
        assertEquals(listOf("HtTpS://ex.ample"), urls("HtTpS://ex.ample"), "mixed case")
    }

    @Test
    fun `other schemes, relative and bare names and hostless URLs are never links`() {
        listOf(
            "javascript:alert(1)",
            "data:text/html,<b>x</b>",
            "file:///etc/passwd",
            "intent://scan/#Intent;scheme=zxing;end",
            "msgr://g/abc",
            "market://details?id=x",
            "//ex.ample/path",
            "www.example.com",
            "http://",
            "https:// ex.ample",
            "https://-bad.example",
            "https://user@evil.example/",
            "https://ex.ample:pass@evil.example/",
            "xhttps://ex.ample",
            "javascript:https://ex.ample",
        ).forEach { body ->
            assertEquals(emptyList<LinkSpan>(), MessageLinks.find(body), "inert: $body")
        }
    }

    @Test
    fun `a javascript URL after a real one does not become a link`() {
        val found = urls("https://ex.ample/ok javascript:alert(document.cookie)")

        assertEquals(listOf("https://ex.ample/ok"), found, "only the https link")
    }

    @Test
    fun `isOpenable accepts exactly one whole http or https link`() {
        assertTrue(MessageLinks.isOpenable("https://ex.ample/a?q=1#f"), "https link")
        assertTrue(MessageLinks.isOpenable("HTTP://ex.ample"), "uppercase http link")
        listOf(
            "javascript:alert(1)",
            "https://ex.ample/a b",
            "https://ex.ample.",
            " https://ex.ample",
            "https://a.example https://b.example",
            "",
        ).forEach { assertFalse(MessageLinks.isOpenable(it), "not openable: '$it'") }
    }

    @Test
    fun `a body carrying a bidi control character has no links`() {
        // Under an override the span would be DRAWN reversed: it opens x.yz while the screen reads a different host.
        val rlo = Char(0x202E)
        val spoof = "$rlo https://x.yz/?moc.elgoog.www//:sptth"
        assertEquals(emptyList<LinkSpan>(), MessageLinks.find(spoof), "RLO spoof")
        // Every Unicode Bidi_Control character, ALM (U+061C) included.
        val marks = (listOf(0x061C, 0x200E, 0x200F) + (0x202A..0x202E) + (0x2066..0x2069)).map { Char(it) }
        marks.forEach { mark ->
            val body = "see https://ex.ample/a ${mark}text"
            assertEquals(emptyList<LinkSpan>(), MessageLinks.find(body), "with U+%04X".format(mark.code))
            assertFalse(MessageLinks.isOpenable("https://ex.ample/$mark"), "openable with U+%04X".format(mark.code))
        }
    }

    @Test
    fun `openTarget lowercases only the scheme of an openable link`() {
        assertEquals("https://Ex.Ample/A?Q=B#C", MessageLinks.openTarget("HTTPS://Ex.Ample/A?Q=B#C"), "upper")
        assertEquals("http://ex.ample", MessageLinks.openTarget("HtTp://ex.ample"), "mixed")
        assertEquals("https://ex.ample/p", MessageLinks.openTarget("https://ex.ample/p"), "already lower")
        assertEquals(null, MessageLinks.openTarget("javascript:alert(1)"), "not openable")
    }

    @Test
    fun `a long run of trailing closing brackets parses in linear time`() {
        val body = "https://a/" + ")".repeat(LONG) + "]".repeat(LONG)

        val found = assertTimeoutPreemptively(Duration.ofSeconds(BOUND_SECONDS), ThrowingSupplier { urls(body) })

        assertEquals(listOf("https://a/"), found, "link without the closers")
    }

    @Test
    fun `many rejected candidates in one unbroken run parse in linear time`() {
        val body = "(https://a@".repeat(LONG / 11) + " (https://ok.example/x)"

        val found = assertTimeoutPreemptively(Duration.ofSeconds(BOUND_SECONDS), ThrowingSupplier { urls(body) })

        assertEquals(listOf("https://ok.example/x"), found, "only the real link")
    }

    @Test
    fun `a link after a rejected candidate in the same run is still found`() {
        assertEquals(listOf("https://good.example/"), urls("(https://a@(https://good.example/"), "after userinfo")
        assertEquals(listOf("https://b.example/"), urls("(https://a./x(https://b.example/"), "after a bad host end")
        assertEquals(listOf("https://ex.ample"), urls("https://ex.ample?)"), "query mark then closer")
        assertEquals(listOf("https://ex.ample"), urls("(https://ex.ample.)"), "dot then closer")
    }

    @Test
    fun `a body without links yields nothing`() {
        assertEquals(emptyList<LinkSpan>(), MessageLinks.find("Call me when you're free"), "plain text")
        assertEquals(emptyList<LinkSpan>(), MessageLinks.find(""), "empty")
    }
}
