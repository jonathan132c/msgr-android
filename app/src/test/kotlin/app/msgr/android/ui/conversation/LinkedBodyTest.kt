package app.msgr.android.ui.conversation

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.style.TextDecoration
import app.msgr.android.ui.theme.DarkPalette
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-5.10-ANDROID: the annotated body keeps the exact text with one Url annotation per link, and the open step
 * re-checks the destination itself, so only a whole http(s) link ever reaches the browser — and a missing browser
 * never crashes the conversation.
 */
class LinkedBodyTest {
    private val opened = mutableListOf<String>()
    private val recorder =
        object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
            }
        }
    private val ignore = LinkInteractionListener { }

    @Test
    fun `the annotated body is the raw text with a Url annotation over each link`() {
        val body = "a https://x.example/p?q=1#f. b http://y.example"
        val annotated = linkedBody(body, Color.Red, ignore)

        assertEquals(body, annotated.text, "text unchanged")
        val links = annotated.getLinkAnnotations(0, annotated.length)
        val found = links.map { Triple(it.start, it.end, (it.item as LinkAnnotation.Url).url) }
        assertEquals(
            listOf(Triple(2, 27, "https://x.example/p?q=1#f"), Triple(31, 47, "http://y.example")),
            found,
            "links",
        )
    }

    @Test
    fun `a body without links has no annotations`() {
        val annotated = linkedBody("javascript:alert(1) www.example.com", Color.Red, ignore)

        assertEquals(0, annotated.getLinkAnnotations(0, annotated.length).size, "annotations")
    }

    @Test
    fun `recolouring keeps the exact text link ranges underline destinations and interaction`() {
        val body = "a https://x.example/p?q=1#f. b http://y.example"
        val listener = LinkInteractionListener { openMessageLink(recorder, it) }
        val original = linkedBody(body, DarkPalette.text, listener)
        val originalRanges = original.getLinkAnnotations(0, body.length)
        listOf(DarkPalette.text, Color.Gray, DarkPalette.onAccent).forEach { ink ->
            val recoloured = linkedBody(body, ink, listener)
            assertEquals(body, recoloured.text, "raw body at $ink")
            val ranges = recoloured.getLinkAnnotations(0, body.length)
            assertEquals(originalRanges.map { it.start to it.end }, ranges.map { it.start to it.end }, "ranges at $ink")
            ranges.zip(originalRanges).forEach { (range, before) ->
                val link = range.item as LinkAnnotation.Url
                assertEquals((before.item as LinkAnnotation.Url).url, link.url, "destination at $ink")
                assertEquals(ink, link.styles?.style?.color, "link ink at $ink")
                assertEquals(TextDecoration.Underline, link.styles?.style?.textDecoration, "underline at $ink")
                link.linkInteractionListener?.onClick(link)
            }
        }
        assertEquals(List(3) { listOf("https://x.example/p?q=1#f", "http://y.example") }.flatten(), opened, "taps")
    }

    @Test
    fun `only a whole http or https Url annotation is opened`() {
        openMessageLink(recorder, LinkAnnotation.Url("https://ok.example/a?b=1#c"))
        openMessageLink(recorder, LinkAnnotation.Url("javascript:alert(1)"))
        openMessageLink(recorder, LinkAnnotation.Url("file:///etc/passwd"))
        openMessageLink(recorder, LinkAnnotation.Url("https://ok.example and more"))
        openMessageLink(recorder, LinkAnnotation.Clickable("tag") { })

        assertEquals(listOf("https://ok.example/a?b=1#c"), opened, "opened")
    }

    @Test
    fun `an upper or mixed case scheme reaches the handler lowercased, the rest untouched`() {
        // Android matches intent-filter schemes case-sensitively: "HTTPS" would miss every browser.
        openMessageLink(recorder, LinkAnnotation.Url("HTTPS://Ok.Example/A?B=1#C"))
        openMessageLink(recorder, LinkAnnotation.Url("HtTp://ok.example"))

        assertEquals(listOf("https://Ok.Example/A?B=1#C", "http://ok.example"), opened, "opened")
    }

    @Test
    fun `a handler that cannot open the link does not crash the tap`() {
        val noBrowser =
            object : UriHandler {
                override fun openUri(uri: String): Unit = throw IllegalArgumentException("no activity")
            }

        openMessageLink(noBrowser, LinkAnnotation.Url("https://ok.example"))
    }
}
