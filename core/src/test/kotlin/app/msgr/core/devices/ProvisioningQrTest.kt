package app.msgr.core.devices

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64

/**
 * The device-linking QR grammar (MSGR-7.2-ANDROID AC1): `msgr://link?address=…&key=<unpadded base64url of 33 bytes
 * starting 0x05>`, with the contract vector's new-device public key; everything else the contract lists is Invalid.
 */
class ProvisioningQrTest {
    private fun url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun parsed(text: String): ProvisioningTarget {
        val result = ProvisioningQr.parse(text)
        assertTrue(result is ProvisioningQrResult.Parsed, "parse($text) = $result")
        return (result as ProvisioningQrResult.Parsed).target
    }

    private fun assertInvalid(text: String) {
        val result = ProvisioningQr.parse(text)
        assertEquals(ProvisioningQrResult.Invalid, result, "parse($text) = $result")
    }

    @Test
    fun `the contract vector's key parses to address abc123 and exactly that key`() {
        val target = parsed("msgr://link?address=abc123&key=${url(VECTOR_KEY)}")

        assertEquals("abc123", target.address, "address")
        assertArrayEquals(VECTOR_KEY, target.publicKey, "key")
    }

    @Test
    fun `parameter order does not matter and unknown parameters are ignored`() {
        val target = parsed("msgr://link?key=${url(VECTOR_KEY)}&v=2&address=abc123")

        assertEquals(ProvisioningTarget("abc123", VECTOR_KEY), target, "target")
    }

    @Test
    fun `scheme https is Invalid`() {
        assertInvalid("https://link?address=abc123&key=${url(VECTOR_KEY)}")
    }

    @Test
    fun `another host or a path is Invalid`() {
        assertInvalid("msgr://login?address=abc123&key=${url(VECTOR_KEY)}")
        assertInvalid("msgr://link/x?address=abc123&key=${url(VECTOR_KEY)}")
    }

    @Test
    fun `a payload without key is Invalid`() {
        assertInvalid("msgr://link?address=abc123")
    }

    @Test
    fun `a payload without address, or with an empty or unsafe one, is Invalid`() {
        assertInvalid("msgr://link?key=${url(VECTOR_KEY)}")
        assertInvalid("msgr://link?address=&key=${url(VECTOR_KEY)}")
        assertInvalid("msgr://link?address=../keys&key=${url(VECTOR_KEY)}")
    }

    @Test
    fun `a repeated parameter is Invalid`() {
        assertInvalid("msgr://link?address=abc123&address=evil&key=${url(VECTOR_KEY)}")
    }

    @Test
    fun `a 32-byte key is Invalid`() {
        assertInvalid("msgr://link?address=abc123&key=${url(VECTOR_KEY.copyOfRange(1, 33))}")
    }

    @Test
    fun `a 33-byte key not starting with 0x05 is Invalid`() {
        val wrongType = VECTOR_KEY.copyOf().also { it[0] = 0x06 }

        assertInvalid("msgr://link?address=abc123&key=${url(wrongType)}")
    }

    @Test
    fun `a padded key or one with a standard-alphabet character is Invalid`() {
        assertInvalid("msgr://link?address=abc123&key=${url(VECTOR_KEY)}=")
        assertInvalid("msgr://link?address=abc123&key=${url(VECTOR_KEY).replaceRange(5, 6, "+")}")
    }

    @Test
    fun `the target never prints its address or key`() {
        val target = parsed("msgr://link?address=abc123&key=${url(VECTOR_KEY)}")

        assertEquals("ProvisioningTarget", target.toString(), "toString")
    }

    private companion object {
        /** The contract vector's new-device public key (private key 32 bytes of 0x11). */
        val VECTOR_KEY: ByteArray = hex("057b4e909bbe7ffe44c465a220037d608ee35897d31ef972f07f74892cb0f73f13")

        fun hex(text: String): ByteArray = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
