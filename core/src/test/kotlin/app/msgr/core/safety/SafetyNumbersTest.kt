package app.msgr.core.safety

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.IdentityKeyPair
import java.util.Base64

/**
 * MSGR-2.6-ANDROID AC1 and AC2, unit half: the fingerprint of a FIXED key pair equals the pinned 60 digits whichever
 * side computes it, and a scanned code compares as match, mismatch (one byte flipped) or unreadable — never a throw.
 */
class SafetyNumbersTest {
    private val aliceKey = IdentityKey(hex(ALICE_KEY))
    private val bobKey = IdentityKey(hex(BOB_KEY))

    private val aliceView = SafetyNumbers.compute(ALICE, aliceKey, BOB, bobKey)
    private val bobView = SafetyNumbers.compute(BOB, bobKey, ALICE, aliceKey)

    @Test
    fun `the pinned vector is the same 60 digits on both sides`() {
        assertEquals(PINNED, aliceView.digits, "alice computes ${aliceView.digits}")
        assertEquals(PINNED, bobView.digits, "bob computes ${bobView.digits}")
        assertEquals(60, aliceView.digits.length, "digit count of ${aliceView.digits}")
    }

    @Test
    fun `the digits show as 12 groups of 5 that join back to the number`() {
        val groups = aliceView.groups

        assertEquals(12, groups.size, "groups $groups")
        assertTrue(groups.all { it.length == 5 && it.all(Char::isDigit) }, "groups $groups")
        assertEquals(PINNED, groups.joinToString(""), "joined groups")
    }

    @Test
    fun `each side's QR payload matches the other side's number`() {
        assertEquals(ScanResult.Match, SafetyNumbers.compare(aliceView, bobView.qrPayload), "alice scans bob")
        assertEquals(ScanResult.Match, SafetyNumbers.compare(bobView, aliceView.qrPayload), "bob scans alice")
    }

    @Test
    fun `a payload one byte off is a mismatch`() {
        val bytes = Base64.getDecoder().decode(bobView.qrPayload)
        // The last byte sits inside the fingerprint content, so the payload still parses and only the keys differ.
        bytes[bytes.lastIndex] = (bytes[bytes.lastIndex].toInt() xor 0x01).toByte()
        val flipped = Base64.getEncoder().encodeToString(bytes)

        assertEquals(ScanResult.Mismatch, SafetyNumbers.compare(aliceView, flipped), "one-byte-flipped payload")
    }

    @Test
    fun `a number for a different key is a mismatch`() {
        val stranger = SafetyNumbers.compute(BOB, IdentityKeyPair.generate().publicKey, ALICE, aliceKey)

        assertNotEquals(PINNED, stranger.digits, "a different key produced the same digits")
        assertEquals(ScanResult.Mismatch, SafetyNumbers.compare(aliceView, stranger.qrPayload), "stranger's code")
    }

    @Test
    fun `scanning your own code is not a match`() {
        assertEquals(ScanResult.Mismatch, SafetyNumbers.compare(aliceView, aliceView.qrPayload), "own code")
    }

    @Test
    fun `text that is not a fingerprint is unreadable and never throws`() {
        listOf("", "not base64 %%%", "aGVsbG8=", "https://msgr.app/u/alice").forEach { text ->
            assertEquals(ScanResult.Unreadable, SafetyNumbers.compare(aliceView, text), "scanned '$text'")
        }
    }

    @Test
    fun `the stable identifier is the ACI's 16 UUID bytes and a non-UUID is refused`() {
        val id = SafetyNumbers.stableIdentifier(ALICE)

        assertEquals("2a1f6c0e8d4b4c3a9e7f5b6a1d2c3e4f", id.joinToString("") { "%02x".format(it) }, "identifier")
        assertThrows(IllegalArgumentException::class.java) { SafetyNumbers.stableIdentifier("alice") }
    }

    @Test
    fun `toString never prints the digits`() {
        assertFalse(aliceView.toString().contains(PINNED.take(10)), "toString: $aliceView")
    }

    private companion object {
        const val ALICE = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val BOB = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        const val ALICE_KEY = "0507a37cbc142093c8b755dc1b10e86cb426374ad16aa853ed0bdfc0b2b86d1c7c"
        const val BOB_KEY = "05493e82fc74464a59268817623d2053c5eb8e2cc4a988b4fee179ec6b010d531d"
        const val PINNED = "091465175186877176892168344092407970500743791407188329973815"

        fun hex(text: String): ByteArray = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
