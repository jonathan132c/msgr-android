package app.msgr.core.camera

import app.msgr.core.safety.SafetyNumbers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.ecc.ECKeyPair
import java.util.Base64

/**
 * MSGR-31.13-ANDROID: one decoded QR code is classified by the existing parsers only — a desktop link code, a username
 * link, a group invite, a safety-number code — and everything else, a URL included, is Other carrying its text.
 */
class QrClassificationTest {
    private val key = Base64.getUrlEncoder().withoutPadding().encodeToString(ECKeyPair.generate().publicKey.serialize())

    @Test
    fun `a desktop link code is a DesktopLink holding the parsed target`() {
        val payload = QrClassification.classify("msgr://link?address=abc123&key=$key", BASE)

        assertTrue(payload is QrPayload.DesktopLink, "classified as $payload")
        assertEquals("abc123", (payload as QrPayload.DesktopLink).target.address, "address")
    }

    @Test
    fun `a username link is a UsernameLink`() {
        val payload = QrClassification.classify("$BASE/u/mara.42", BASE)

        assertEquals("mara.42", (payload as? QrPayload.UsernameLink)?.username, "classified as $payload")
    }

    @Test
    fun `both group invite forms are a GroupInvite`() {
        listOf("$BASE/g/abc", "msgr://g/abc").forEach {
            val payload = QrClassification.classify(it, BASE)
            assertEquals("abc", (payload as? QrPayload.GroupInvite)?.linkId, "'$it' classified as $payload")
        }
    }

    @Test
    fun `a safety-number code is a SafetyNumberCode`() {
        val a = IdentityKeyPair.generate()
        val b = IdentityKeyPair.generate()
        val code = SafetyNumbers.compute(A, a.publicKey, B, b.publicKey).qrPayload

        val payload = QrClassification.classify(code, BASE)

        assertEquals(code, (payload as? QrPayload.SafetyNumberCode)?.payload, "classified as $payload")
    }

    @Test
    fun `any other text, a web URL and a broken msgr code included, is Other with its text`() {
        listOf(
            "https://example.com/x",
            "https://evil.example/u/mara.42",
            "msgr://link?address=abc123",
            "abcd",
            "hello",
            "",
        ).forEach {
            val payload = QrClassification.classify(it, BASE)
            assertEquals(it, (payload as? QrPayload.Other)?.text, "'$it' classified as $payload")
        }
    }

    @Test
    fun `no payload prints what it carries`() {
        val payloads =
            listOf(
                QrClassification.classify("msgr://link?address=abc123&key=$key", BASE),
                QrClassification.classify("$BASE/u/mara.42", BASE),
                QrClassification.classify("$BASE/g/abc", BASE),
                QrClassification.classify("https://example.com/secret", BASE),
            )

        payloads.forEach {
            val shown = it.toString()
            assertTrue(listOf("abc123", "mara", "abc", "secret").none(shown::contains), "printed '$shown'")
        }
    }

    private companion object {
        const val BASE = "https://msgr.example"
        const val A = "0b000000-0000-4000-8000-00000000000b"
        const val B = "1a000000-0000-4000-8000-00000000001a"
    }
}
