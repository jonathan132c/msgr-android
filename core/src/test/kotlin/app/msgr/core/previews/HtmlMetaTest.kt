package app.msgr.core.previews

import app.msgr.core.content.LinkPreview
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.util.concurrent.TimeUnit

/** The inert metadata scan (MSGR-5.12-ANDROID): whatever a page holds comes out as bounded plain text, never markup. */
class HtmlMetaTest {
    @Test
    fun `og fields win over the title tag and the name description`() {
        val meta =
            HtmlMeta.scan(
                """<head><title>Tab title</title><meta name="description" content="plain">""" +
                    """<meta property="og:title" content="OG title"><meta property="og:description" content="OG">""" +
                    """<meta content="https://cdn.example/i.jpg" property="og:image"></head>""",
            )

        assertEquals(PageMeta("OG title", "OG", "https://cdn.example/i.jpg"), meta, "scanned $meta")
    }

    @Test
    fun `the title tag and name description are the fallbacks`() {
        val meta = HtmlMeta.scan("""<TITLE lang="en">  Tab   title </TITLE><META NAME='Description' CONTENT='Plain'>""")

        assertEquals("Tab title", meta.title, "title")
        assertEquals("Plain", meta.description, "description")
        assertEquals(null, meta.imageUrl, "image")
    }

    @Test
    fun `scripts, styles and comments are cut before anything is read`() {
        val meta =
            HtmlMeta.scan(
                """<script>var t = '<meta property="og:title" content="from script">';</script>""" +
                    """<!-- <meta property="og:title" content="from comment"> -->""" +
                    """<style>.x{}</style><meta property="og:title" content="real">""",
            )

        assertEquals("real", meta.title, "title")
    }

    @Test
    fun `hostile markup in a value comes out as inert text with no tag left`() {
        val hostile =
            listOf(
                "<script>alert(1)</script>Hello",
                "&lt;script&gt;alert(1)&lt;/script&gt;Hello",
                "<img src=x onerror=alert(1)>Hello",
                "Hello<b>",
                "&#60;iframe src=x&#62;Hello",
            )

        hostile.forEach { raw ->
            val text = checkNotNull(HtmlMeta.clean(raw, LinkPreview.MAX_TITLE_CHARS)) { "$raw cleaned to nothing" }

            assertFalse(Regex("<[A-Za-z/!]").containsMatchIn(text), "a tag survived in '$text' from $raw")
            assertTrue(text.endsWith("Hello"), "the text after the markup was lost: '$text' from $raw")
        }
    }

    @Test
    fun `entities are minimally decoded and control and Bidi characters dropped`() {
        val text = HtmlMeta.clean("Tom &amp; Jerry&#39;s &quot;show&quot;&nbsp;‮\u0007&#x1F642; &bogus;", 200)

        assertEquals("Tom & Jerry's \"show\" 🙂 &bogus;", text, "cleaned")
    }

    @Test
    fun `values are capped without splitting a surrogate pair`() {
        val cap = LinkPreview.MAX_TITLE_CHARS
        val title = HtmlMeta.clean("a".repeat(cap - 1) + "🙂tail", cap)
        val description = HtmlMeta.clean("d".repeat(5_000), LinkPreview.MAX_DESCRIPTION_CHARS)

        assertEquals("a".repeat(LinkPreview.MAX_TITLE_CHARS - 1), title, "title cut")
        assertEquals(LinkPreview.MAX_DESCRIPTION_CHARS, description?.length, "description length")
    }

    @Test
    fun `a value that cleans to nothing is absent`() {
        assertEquals(null, HtmlMeta.clean("  <b></b>  ", 200), "blank value")
        assertEquals(PageMeta(null, null, null), HtmlMeta.scan("<html><body>no metadata</body></html>"), "bare page")
    }

    @Test
    @Timeout(value = 5, unit = TimeUnit.SECONDS)
    fun `a megabyte built to make the scanner backtrack is still scanned quickly`() {
        val bombs =
            listOf(
                "<script".repeat(120_000),
                "<meta".repeat(170_000),
                "<title>" + "<".repeat(1_000_000),
                "<!--".repeat(250_000),
            )

        bombs.forEach { html -> HtmlMeta.scan(html) }
    }
}
