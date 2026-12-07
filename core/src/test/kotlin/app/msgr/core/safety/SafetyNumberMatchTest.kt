package app.msgr.core.safety

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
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
    fun `firstOf stops at the first match - the chats past the lookahead are never computed`() = runBlocking {
        val marasCode = SafetyNumbers.compute(MARA, mara.publicKey, SELF, self.publicKey).qrPayload
        val asked = mutableListOf<String>()
        val later = List(SafetyNumberMatch.DEFAULT_PARALLELISM * 3) { "later-$it" }
        val acis = listOf(MARA) + later

        // The later chats' numbers never finish on their own: the match must cancel them, not wait for them.
        val match =
            SafetyNumberMatch.firstOf(marasCode, acis) { aci ->
                asked += aci
                if (aci == MARA) withMara else awaitCancellation()
            }

        assertEquals(SafetyNumberMatch.Match(MARA), match, "Mara's code")
        val bound = 1 + SafetyNumberMatch.DEFAULT_PARALLELISM
        assertTrue(asked.size <= bound, "numbers started: ${asked.size} of ${acis.size} (at most $bound): $asked")
    }

    // MSGR-11.222-ANDROID: the scan no longer computes one chat's number at a time. Two lookups that can only finish
    // once both are running at once (each waits on the other's start) complete; the sequential scan deadlocks here and
    // the bounded wait fails it.
    @Test
    fun `firstOf computes several chats' numbers at once`() = runBlocking {
        val other = SafetyNumbers.compute(MARA, stranger.publicKey, SELF, self.publicKey).qrPayload
        val numbers = mapOf(JONAS to withJonas, MARA to withMara)
        val started = mapOf(JONAS to CompletableDeferred<Unit>(), MARA to CompletableDeferred())

        val scan =
            withTimeoutOrNull(RENDEZVOUS_WAIT_MS) {
                SafetyNumberMatch.firstOf(other, listOf(JONAS, MARA)) { aci ->
                    started.getValue(aci).complete(Unit)
                    started.values.awaitAll()
                    numbers[aci]
                }
            }

        assertEquals(SafetyNumberMatch.NoMatch, scan, "the scan with both in flight (null: they never overlapped)")
    }

    @Test
    fun `an earlier chat's match wins even when a later chat's number is ready first`() = runBlocking {
        val marasCode = SafetyNumbers.compute(MARA, mara.publicKey, SELF, self.publicKey).qrPayload
        val jonasReady = CompletableDeferred<Unit>()
        // Both keys "match": the first in order must win, as find's does.
        val numbers = mapOf(JONAS to withMara, MARA to withMara)

        // Jonas's number waits for Mara's to be ready, so a one-at-a-time scan would never finish: bounded.
        val match =
            withTimeoutOrNull(RENDEZVOUS_WAIT_MS) {
                SafetyNumberMatch.firstOf(marasCode, listOf(JONAS, MARA)) { aci ->
                    if (aci == JONAS) jonasReady.await() else jonasReady.complete(Unit)
                    numbers[aci]
                }
            }

        assertEquals(SafetyNumberMatch.Match(JONAS), match, "the first chat in order (null: the scan never finished)")
        val viaFind = SafetyNumberMatch.find(marasCode, listOf(JONAS to withMara, MARA to withMara))
        assertEquals(viaFind, match, "find over the same candidates")
    }

    @Test
    fun `firstOf answers like find over every order of the chats`() = runBlocking {
        val marasCode = SafetyNumbers.compute(MARA, mara.publicKey, SELF, self.publicKey).qrPayload
        val other = SafetyNumbers.compute(MARA, stranger.publicKey, SELF, self.publicKey).qrPayload
        val numbers = mapOf(JONAS to withJonas, MARA to withMara)
        val orders =
            listOf(
                listOf(MARA, JONAS, NO_KEY),
                listOf(JONAS, NO_KEY, MARA),
                listOf(NO_KEY, MARA, JONAS),
                listOf(NO_KEY),
                emptyList(),
            )
        for (order in orders) {
            for (code in listOf(marasCode, other, "abcd")) {
                val candidates = order.mapNotNull { aci -> numbers[aci]?.let { aci to it } }
                for (parallelism in listOf(1, 2, SafetyNumberMatch.DEFAULT_PARALLELISM)) {
                    val scan = SafetyNumberMatch.firstOf(code, order, parallelism) { numbers[it] }
                    val expected = SafetyNumberMatch.find(code, candidates)
                    assertEquals(expected, scan, "order $order, parallelism $parallelism, code ${code.take(6)}")
                }
            }
        }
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
        const val RENDEZVOUS_WAIT_MS = 10_000L
    }
}
