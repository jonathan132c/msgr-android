package app.msgr.core.discovery

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64

/**
 * number_hash parity with msgr-server (src/crypto/number-hash.test.ts): numberHash('+15555550100', 'test-pepper') is
 * c282d2da…f695, and GET /discovery/pepper serves base64('test-pepper') = "dGVzdC1wZXBwZXI=". Hashing the base64 text
 * instead of its bytes would still be "a hash" — and silently match nobody — so the vector is the server's own.
 */
class NumberHasherTest {
    private val hasher = checkNotNull(NumberHasher.fromServerPepper("dGVzdC1wZXBwZXI="))

    @Test
    fun `the hash equals the server's numberHash vector, as padded standard base64`() {
        val hash = hasher.hash("+15555550100")
        val hex = Base64.getDecoder().decode(hash).joinToString("") { "%02x".format(it) }

        assertEquals("c282d2dab48ffa3d403a3dbc88473db673fd3f92a8fc7a1fc46d71c5bf31f695", hex, "hash of $hash")
        assertEquals("woLS2rSP+j1AOj28iEc9tnP9P5Ko/HofxG1xxb8x9pU=", hash, "wire form")
        assertTrue(Regex("^[A-Za-z0-9+/]{42}[AEIMQUYcgkosw048]=$").matches(hash), "server pattern rejects $hash")
    }

    @Test
    fun `RFC 4231 test case 2 holds, so this is plain HMAC-SHA256`() {
        val jefe = checkNotNull(NumberHasher.fromServerPepper(Base64.getEncoder().encodeToString("Jefe".toByteArray())))
        val digest = Base64.getDecoder().decode(jefe.hash("what do ya want for nothing?"))
        val hex = digest.joinToString("") { "%02x".format(it) }

        assertEquals("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843", hex, "RFC 4231 #2")
    }

    @Test
    fun `an empty or non-base64 pepper is refused and the hasher never prints it`() {
        assertNull(NumberHasher.fromServerPepper(""), "empty pepper")
        assertNull(NumberHasher.fromServerPepper("not base64!"), "garbage pepper")
        assertEquals("NumberHasher", hasher.toString(), "toString")
    }
}
