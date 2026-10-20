package app.msgr.core.conversation

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Which link a preview may describe (MSGR-5.12-ANDROID), built on MSGR-5.10's one link rule. */
class LinkPreviewsTest {
    @Test
    fun `the offered link is the first https link of the draft, exactly as typed`() {
        val cases =
            mapOf(
                "see https://example.org/a and https://example.com" to "https://example.org/a",
                "http://plain.example then https://secure.example/x." to "https://secure.example/x",
                "(HTTPS://Example.org/Path)" to "HTTPS://Example.org/Path",
                "no links here" to null,
                "http://only-plain.example" to null,
                "javascript:alert(1) https:// nothing" to null,
            )

        cases.forEach { (draft, expected) ->
            assertEquals(expected, LinkPreviews.firstHttpsUrl(draft), "first https link of '$draft'")
        }
    }

    @Test
    fun `a body with Bidi controls has no link, so it offers no preview and accepts none`() {
        val body = "https://example.org ‮"

        assertEquals(null, LinkPreviews.firstHttpsUrl(body), "offered a preview")
        assertFalse(LinkPreviews.matchesBody(body, "https://example.org"), "accepted a preview")
    }

    @Test
    fun `a preview url must be exactly one of the body's link destinations`() {
        val body = "Agenda: https://example.com/agenda."

        assertTrue(LinkPreviews.matchesBody(body, "https://example.com/agenda"), "the exact link")
        listOf(
            "https://example.com/agenda.",
            "https://EXAMPLE.com/agenda",
            "https://example.com/agenda/",
            "https://example.com",
            "https://evil.example/agenda",
            "http://example.com/agenda",
        ).forEach { url -> assertFalse(LinkPreviews.matchesBody(body, url), "accepted $url for '$body'") }
    }

    @Test
    fun `an http link in the body never matches, even exactly`() {
        assertFalse(LinkPreviews.matchesBody("http://example.org", "http://example.org"), "accepted plain http")
    }

    @Test
    fun `the card's host is the url's host, lowercased, without port, path or userinfo`() {
        assertEquals("example.com", LinkPreviews.hostOf("https://Example.COM:8443/a?b#c"), "host")
        assertEquals("bücher.example", LinkPreviews.hostOf("https://bücher.example/x"), "IDN host")
        assertEquals(null, LinkPreviews.hostOf("https://user@example.com/"), "userinfo")
        assertEquals(null, LinkPreviews.hostOf("not a url"), "no scheme")
    }
}
