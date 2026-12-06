package app.msgr.core.safety

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.IdentityKeyPair

/**
 * MSGR-31.13-ANDROID: the camera compares a scanned safety-number code with every chat it can compute a number for —
 * the matching chat's aci, NoMatch for a readable code of someone else, Unreadable for anything that is not a code.
 */
class SafetyNumberMatchTest {
    private val self = IdentityKeyPair.generate()
    private val mara = IdentityKeyPair.generate()
    private val jonas = IdentityKeyPair.generate()
    private val stranger = IdentityKeyPair.generate()

    private val withMara = SafetyNumbers.compute(SELF, self.publicKey, MARA, mara.publicKey)
    private val withJonas = SafetyNumbers.compute(SELF, self.publicKey, JONAS, jonas.publicKey)
    private val candidates = listOf(JONAS to withJonas, MARA to withMara)

    @Test
    fun `Mara's own code matches Mara, whatever its place among the chats`() {
        val marasCode = SafetyNumbers.compute(MARA, mara.publicKey, SELF, self.publicKey).qrPayload

        assertEquals(SafetyNumberMatch.Match(MARA), SafetyNumberMatch.find(marasCode, candidates), "Mara's code")
    }

    @Test
    fun `a readable code for keys this device does not hold matches nobody`() {
        val other = SafetyNumbers.compute(MARA, stranger.publicKey, SELF, self.publicKey).qrPayload

        assertEquals(SafetyNumberMatch.NoMatch, SafetyNumberMatch.find(other, candidates), "a stranger's key")
        assertEquals(SafetyNumberMatch.NoMatch, SafetyNumberMatch.find(other, emptyList()), "no chats at all")
    }

    @Test
    fun `text that is not a safety-number code is Unreadable`() {
        listOf("https://example.com/x", "abcd", "", "msgr://g/abc").forEach {
            assertEquals(SafetyNumberMatch.Unreadable, SafetyNumberMatch.find(it, candidates), "'$it'")
        }
    }

    @Test
    fun `firstOf computes numbers one chat at a time and stops at the first match`() = runBlocking {
        val marasCode = SafetyNumbers.compute(MARA, mara.publicKey, SELF, self.publicKey).qrPayload
        val numbers = mapOf(JONAS to withJonas, MARA to withMara)
        val asked = mutableListOf<String>()
        val acis = listOf(MARA, JONAS, NO_KEY)

        val match = SafetyNumberMatch.firstOf(marasCode, acis) { aci -> numbers[aci].also { asked += aci } }

        assertEquals(SafetyNumberMatch.Match(MARA), match, "Mara's code")
        assertEquals(listOf(MARA), asked.toList(), "numbers computed before the match")
    }

    @Test
    fun `firstOf answers like find over the chats with a key`() = runBlocking {
        val other = SafetyNumbers.compute(MARA, stranger.publicKey, SELF, self.publicKey).qrPayload
        val numbers = mapOf(JONAS to withJonas, MARA to withMara)
        val acis = listOf(NO_KEY, JONAS, MARA)

        assertEquals(SafetyNumberMatch.NoMatch, SafetyNumberMatch.firstOf(other, acis) { numbers[it] }, "stranger")
        assertEquals(SafetyNumberMatch.NoMatch, SafetyNumberMatch.firstOf(other, listOf(NO_KEY)) { null }, "no keys")
        val asked = mutableListOf<String>()
        val unreadable = SafetyNumberMatch.firstOf("abcd", acis) { numbers[it].also { _ -> asked += it } }
        assertEquals(SafetyNumberMatch.Unreadable, unreadable, "not a code")
        assertEquals(emptyList<String>(), asked.toList(), "numbers computed for text that is not a code")
    }

    @Test
    fun `only Base64 with the version-2 fingerprint prefix has the payload shape`() {
        assertTrue(SafetyNumbers.isScannablePayload(withMara.qrPayload), "a real payload")
        assertTrue(SafetyNumbers.isScannablePayload(" ${withMara.qrPayload}\n"), "a real payload with whitespace")
        assertFalse(SafetyNumbers.isScannablePayload("abcd"), "Base64 that decodes to other bytes")
        assertFalse(SafetyNumbers.isScannablePayload("CAI="), "the prefix alone")
        assertFalse(SafetyNumbers.isScannablePayload("not base64!"), "not Base64")
    }

    private companion object {
        const val SELF = "0b000000-0000-4000-8000-00000000000b"
        const val MARA = "1a000000-0000-4000-8000-00000000001a"
        const val JONAS = "2c000000-0000-4000-8000-00000000002c"
        const val NO_KEY = "3d000000-0000-4000-8000-00000000003d"
    }
}
