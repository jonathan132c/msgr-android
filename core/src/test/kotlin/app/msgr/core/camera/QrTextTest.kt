package app.msgr.core.camera

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-11.222-ANDROID: a non-msgr QR code's text is shown on the camera's chip and copied by Copy only after every bidi
 * control and C0/C1 control has been replaced by U+FFFD; clean text is untouched, and line breaks survive the copy.
 * Code points are built with [Char] so no invisible character sits in this source.
 */
class QrTextTest {
    private val r = QrText.REPLACEMENT

    private fun ch(code: Int): Char = Char(code)

    @Test
    fun `clean text, including non-Latin and right-to-left letters, is unchanged`() {
        val hebrew = "${ch(0x05E9)}${ch(0x05DC)}${ch(0x05D5)}${ch(0x05DD)}"
        val arabic = "${ch(0x0645)}${ch(0x0631)}${ch(0x062D)}${ch(0x0628)}${ch(0x0627)}"
        listOf("https://example.com/x?q=1", "Grüße – 東京", hebrew, arabic, "").forEach {
            assertEquals(it, QrText.neutralise(it), "'$it'")
            assertEquals(it, QrText.singleLine(it), "'$it' as one line")
        }
    }

    @Test
    fun `every bidi control is replaced`() {
        val bidi = listOf(0x061C, 0x200E, 0x200F) + (0x202A..0x202E) + (0x2066..0x2069)
        assertEquals(12, bidi.size, "bidi controls under test")
        bidi.forEach { code ->
            val actual = QrText.neutralise("https://bank.example${ch(code)}moc.live")
            assertEquals("https://bank.example${r}moc.live", actual, "U+%04X".format(code))
        }
    }

    @Test
    fun `C0 and C1 controls and DEL are replaced`() {
        val controls = (0x00..0x08) + (0x0B..0x0C) + (0x0E..0x1F) + (0x7F..0x9F)
        controls.forEach { code ->
            val actual = QrText.neutralise("a${ch(code)}b")
            assertEquals("a${r}b", actual, "U+%04X".format(code))
        }
    }

    @Test
    fun `line breaks and tabs are kept for the copy and become spaces on the one-line label`() {
        val card = "BEGIN:VCARD\r\nFN:Mara\tOkafor\nEND:VCARD${ch(0x2028)}x${ch(0x2029)}y"

        assertEquals(card, QrText.neutralise(card), "the copy")
        assertEquals("BEGIN:VCARD  FN:Mara Okafor END:VCARD x y", QrText.singleLine(card), "the label")
    }

    @Test
    fun `a label with a right-to-left override and a bell is neutralised on one line`() {
        val actual = QrText.singleLine("pay${ch(0x202E)}gnp.exe${ch(0x07)}\nnow")

        assertEquals("pay${r}gnp.exe$r now", actual, "label")
        assertEquals(0xFFFD, r.code, "the replacement character")
    }
}
