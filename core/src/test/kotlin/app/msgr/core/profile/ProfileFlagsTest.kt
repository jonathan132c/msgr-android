package app.msgr.core.profile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.util.Base64

/**
 * MSGR-33.6-ANDROID AC1: the screenshot flag's byte contract, shared with msgr-server (33.2), iOS (33.7) and desktop
 * (33.8). The vector comes from the ticket: profile key = 32 bytes of 0x11, nonce = 12 bytes of 0x22. It reproduces
 * with an EMPTY AAD and the slash info `msgr-profile-v1/flags` only (the other fields' AAD or colon info does not), so
 * these assertions pin both choices, not this implementation against itself.
 */
class ProfileFlagsTest {
    private val key = checkNotNull(ProfileKey.of(ByteArray(32) { 0x11 }))
    private val nonce = ByteArray(12) { 0x22 }

    @Test
    fun `the field key is libsignal HKDF of the profile key with the slash info and no salt`() {
        assertEquals(FIELD_KEY, ProfileFlags.fieldKey(key).toHex(), "flags field key")
        assertEquals("msgr-profile-v1/flags", ProfileFlags.FLAGS_INFO, "info")
    }

    @Test
    fun `sealing true and false with the vector key and nonce yields the two vector strings byte for byte`() {
        val allowed = ProfileFlags.seal(key, true, nonce)
        val blocked = ProfileFlags.seal(key, false, nonce)

        assertEquals(TRUE_VECTOR, b64(allowed), "true")
        assertEquals(FALSE_VECTOR, b64(blocked), "false")
        assertEquals(61, allowed.size, "true ciphertext length")
        assertEquals(61, blocked.size, "false ciphertext length")
    }

    @Test
    fun `the vectors open to their flag, and a fresh seal never reuses a nonce`() {
        assertEquals(true, ProfileFlags.open(key, unb64(TRUE_VECTOR)), "true vector")
        assertEquals(false, ProfileFlags.open(key, unb64(FALSE_VECTOR)), "false vector")
        val first = ProfileFlags.seal(key, true)
        val second = ProfileFlags.seal(key, true)

        assertFalse(first.contentEquals(second), "two seals shared a nonce")
        assertEquals(listOf(61, 61), listOf(first.size, second.size), "random-nonce lengths")
        assertEquals(true, ProfileFlags.open(key, first), "random seal of true")
        assertEquals(false, ProfileFlags.open(key, ProfileFlags.seal(key, false)), "random seal of false")
    }

    @Test
    fun `a changed byte in the version, nonce, ciphertext or tag opens to no flag, and nothing throws`() {
        val sealed = unb64(TRUE_VECTOR)
        val regions = mapOf("version" to 0, "nonce" to 5, "ciphertext" to 20, "tag" to 50, "last byte" to 60)

        regions.forEach { (region, index) ->
            val tampered = sealed.copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }

            assertEquals(null, ProfileFlags.open(key, tampered), "a changed $region byte opened")
        }
    }

    @Test
    fun `a wrong key, a short input, an empty array and another version open to no flag`() {
        val sealed = unb64(TRUE_VECTOR)
        val cases =
            mapOf(
                "wrong key" to ProfileFlags.open(ProfileKey.generate(), sealed),
                "truncated" to ProfileFlags.open(key, sealed.copyOf(60)),
                "one byte short of the overhead" to ProfileFlags.open(key, sealed.copyOf(28)),
                "empty (the malformed-base64 marker)" to ProfileFlags.open(key, ByteArray(0)),
                "version 2" to ProfileFlags.open(key, sealed.copyOf().also { it[0] = 2 }),
                "a name field's key" to
                    ProfileFlags.open(key, ProfileCipher.encryptText(key, OWNER, ProfileField.Name, "x", nonce)),
            )

        cases.forEach { (case, result) -> assertEquals(null, result, "$case opened as $result") }
    }

    @Test
    fun `validly sealed plaintext that is not exactly one screenshotsAllowed boolean opens to no flag`() {
        val cases =
            mapOf(
                "31 bytes" to """{"screenshotsAllowed":true}""".toByteArray().copyOf(31),
                "33 bytes" to """{"screenshotsAllowed":true}""".toByteArray().copyOf(33),
                "a quoted string" to """{"screenshotsAllowed":"true"}""".toByteArray().copyOf(BUCKET),
                "a number" to """{"screenshotsAllowed":1}""".toByteArray().copyOf(BUCKET),
                "null" to """{"screenshotsAllowed":null}""".toByteArray().copyOf(BUCKET),
                "another key" to """{"screenshots":true}""".toByteArray().copyOf(BUCKET),
                "an array" to "[true]".toByteArray().copyOf(BUCKET),
                "a bare boolean" to "true".toByteArray().copyOf(BUCKET),
                "not JSON" to "screenshotsAllowed".toByteArray().copyOf(BUCKET),
                "all zero" to ByteArray(BUCKET),
                "invalid UTF-8" to
                    ("""{"screenshotsAllowed":true}""".toByteArray() + byteArrayOf(0xff.toByte())).copyOf(BUCKET),
            )

        cases.forEach { (case, plaintext) ->
            val sealed = ProfileCipher.sealWith(ProfileFlags.fieldKey(key), ByteArray(0), plaintext, nonce)

            assertEquals(null, ProfileFlags.open(key, sealed), "$case opened")
        }
    }

    @Test
    fun `the flag is not bound to an owner, so the sealed bytes open without any ACI`() {
        // The ticket's vector has no owner: a reader needs the profile key alone. A name-style AAD cannot reproduce it.
        val withOwnerAad =
            ProfileCipher.sealWith(
                ProfileFlags.fieldKey(key),
                ProfileCipher.aad(ProfileField.Name, OWNER),
                """{"screenshotsAllowed":true}""".toByteArray().copyOf(BUCKET),
                nonce,
            )

        assertTrue(b64(withOwnerAad) != TRUE_VECTOR, "an owner-bound seal reproduced the vector")
        assertEquals(null, ProfileFlags.open(key, withOwnerAad), "an owner-bound seal opened")
    }

    @Test
    fun `docs content-schema states the same vectors`() {
        val path = checkNotNull(System.getProperty("msgr.contentSchema")) { "msgr.contentSchema is not set" }
        val doc = File(path).readText(Charsets.UTF_8)

        listOf(FIELD_KEY, TRUE_VECTOR, FALSE_VECTOR, "msgr-profile-v1/flags").forEach {
            assertTrue(it in doc, "docs/content-schema.md lacks $it")
        }
    }

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun unb64(text: String): ByteArray = Base64.getDecoder().decode(text)

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private companion object {
        const val BUCKET = 32
        const val OWNER = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val FIELD_KEY = "b3e30dadc8f72c5589a137d39a1d243ad60abee4257c5179bdb19f353f787ee7"
        const val TRUE_VECTOR = "ASIiIiIiIiIiIiIiIvq9mvSpXiHLI6Efj/Mgg0XHAxicJJqc/FlBVBTpQKZfvZWg2BTkpVjr5jqzrQWpqw=="
        const val FALSE_VECTOR = "ASIiIiIiIiIiIiIiIvq9mvSpXiHLI6Efj/Mgg0XHAxicJJqO70BXTGnpQKZfCnFCtSrUh5mGHTmNTkTEtA=="
    }
}
