package app.msgr.core.profile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.util.Base64

/**
 * MSGR-33.6-ANDROID AC1: the profile flag's byte contract shared with MSGR-33.2-SERVER, MSGR-33.7-IOS and
 * MSGR-33.8-DESKTOP (docs/content-schema.md "Flags"). The vector strings come from the ticket, produced by the other
 * platforms, so these assertions pin this implementation against theirs rather than against itself.
 */
class ProfileFlagsTest {
    private val key = checkNotNull(ProfileKey.of(ByteArray(32) { 0x11 }))
    private val nonce = ByteArray(12) { 0x22 }

    private fun sealed(allowed: Boolean): ByteArray = ProfileFlags.seal(key, allowed, nonce)

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun unb64(text: String): ByteArray = Base64.getDecoder().decode(text)

    @Test
    fun `the field key is HKDF with the slash info and an empty salt`() {
        assertEquals(FIELD_KEY, ProfileFlags.fieldKey(key).toHex(), "flag field key")
        assertEquals("msgr-profile-v1/flags", ProfileFlags.INFO, "info string")
    }

    @Test
    fun `sealing true and false reproduces the vector strings byte for byte, 61 bytes each`() {
        assertEquals(TRUE_VECTOR, b64(sealed(true)), "sealed true")
        assertEquals(FALSE_VECTOR, b64(sealed(false)), "sealed false")
        assertEquals(61, sealed(true).size, "sealed true length")
        assertEquals(61, sealed(false).size, "sealed false length")
        assertEquals(ProfileFlags.SEALED_BYTES, sealed(true).size, "SEALED_BYTES")
    }

    @Test
    fun `the vector strings open to their flag`() {
        assertEquals(true, ProfileFlags.open(key, unb64(TRUE_VECTOR)), "opened true vector")
        assertEquals(false, ProfileFlags.open(key, unb64(FALSE_VECTOR)), "opened false vector")
    }

    @Test
    fun `a fresh seal uses a fresh nonce and still opens`() {
        val one = ProfileFlags.seal(key, true)
        val two = ProfileFlags.seal(key, true)

        assertNotEquals(b64(one), b64(two), "two seals shared a nonce")
        assertEquals(true, ProfileFlags.open(key, one), "random-nonce seal")
        assertEquals(true, ProfileFlags.open(key, unb64(ProfileFlags.sealBase64(key, true))), "sealBase64")
    }

    @Test
    fun `an altered value yields no flag, never true`() {
        val good = unb64(TRUE_VECTOR)
        fun flipped(index: Int): ByteArray = good.copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }
        val name = ProfileCipher.encryptText(key, OWNER, ProfileField.Name, "Rowan")
        val cases =
            mapOf(
                "flipped version byte" to flipped(0),
                "flipped nonce byte" to flipped(5),
                "flipped ciphertext byte" to flipped(20),
                "flipped tag byte" to flipped(good.size - 1),
                "truncated to 60" to good.copyOf(60),
                "extended to 62" to good + byteArrayOf(0),
                "empty" to ByteArray(0),
                "a name ciphertext" to name,
            )

        cases.forEach { (label, value) -> assertNull(ProfileFlags.open(key, value), "$label opened to a flag") }
        assertNull(ProfileFlags.open(checkNotNull(ProfileKey.of(ByteArray(32) { 0x12 })), good), "wrong profile key")
    }

    @Test
    fun `a valid tag over a plaintext that is not exactly a canonical document yields no flag`() {
        val bodies =
            listOf(
                """{"screenshotsAllowed":"true"}""",
                """{"screenshotsAllowed":1}""",
                """{"screenshotsAllowed": true}""",
                """{"screenshotsAllowed":true,"x":1}""",
                """{}""",
                "",
            )

        bodies.forEach { body ->
            val ciphertext = sealRaw(body.toByteArray(Charsets.UTF_8).copyOf(ProfileFlags.FLAGS_BUCKET))
            assertNull(ProfileFlags.open(key, ciphertext), "'$body' opened to a flag")
        }
    }

    @Test
    fun `the flag key is not the profile cipher's name key and the scheme carries no AAD`() {
        assertNotEquals(
            ProfileCipher.fieldKey(key, ProfileField.Name).toHex(),
            ProfileFlags.fieldKey(key).toHex(),
            "flags reuse a ProfileCipher key",
        )
        assertEquals(
            listOf("name", "about", "avatar"),
            ProfileField.entries.map { it.wire },
            "ProfileField gained an entry for the flag",
        )
    }

    @Test
    fun `docs content-schema states the same vector`() {
        val path = checkNotNull(System.getProperty("msgr.contentSchema")) { "msgr.contentSchema is not set" }
        val doc = File(path).readText(Charsets.UTF_8)

        listOf(FIELD_KEY, TRUE_VECTOR, FALSE_VECTOR, "msgr-profile-v1/flags").forEach {
            assertTrue(it in doc, "docs/content-schema.md lacks $it")
        }
    }

    /** Seals [plaintext] under the flag key with the vector nonce and no AAD: independent of [ProfileFlags.seal]. */
    private fun sealRaw(plaintext: ByteArray): ByteArray {
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        val aesKey = javax.crypto.spec.SecretKeySpec(ProfileFlags.fieldKey(key), "AES")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, aesKey, javax.crypto.spec.GCMParameterSpec(128, nonce))
        return byteArrayOf(1) + nonce + cipher.doFinal(plaintext)
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private companion object {
        const val OWNER = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val FIELD_KEY = "b3e30dadc8f72c5589a137d39a1d243ad60abee4257c5179bdb19f353f787ee7"
        const val TRUE_VECTOR = "ASIiIiIiIiIiIiIiIvq9mvSpXiHLI6Efj/Mgg0XHAxicJJqc/FlBVBTpQKZfvZWg2BTkpVjr5jqzrQWpqw=="
        const val FALSE_VECTOR = "ASIiIiIiIiIiIiIiIvq9mvSpXiHLI6Efj/Mgg0XHAxicJJqO70BXTGnpQKZfCnFCtSrUh5mGHTmNTkTEtA=="
    }
}
