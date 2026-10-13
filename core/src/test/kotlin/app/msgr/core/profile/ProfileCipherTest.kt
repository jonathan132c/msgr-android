package app.msgr.core.profile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.File
import java.security.MessageDigest

/**
 * MSGR-2.8-ANDROID: the profile byte contract iOS reproduces (docs/content-schema.md "Profile encryption"). The field
 * keys were computed independently (RFC 5869 HKDF in Python's hmac module) and the ciphertexts with plain javax.crypto,
 * so these vectors pin libsignal's HKDF and the layout, not this implementation against itself.
 */
class ProfileCipherTest {
    private val key = checkNotNull(ProfileKey.of(ByteArray(32) { it.toByte() }))
    private val nonce = ByteArray(12) { 0x77 }

    @Test
    fun `the field keys are libsignal HKDF of the profile key with the msgr-profile-v1 info`() {
        val keys = ProfileField.entries.associate { it.wire to ProfileCipher.fieldKey(key, it).toHex() }

        assertEquals(mapOf("name" to NAME_KEY, "about" to ABOUT_KEY, "avatar" to AVATAR_KEY), keys, "field keys $keys")
    }

    @Test
    fun `the contract vectors reproduce their lengths and bytes`() {
        val name = ProfileCipher.encryptText(key, OWNER, ProfileField.Name, "Rowan", nonce)
        val about = ProfileCipher.encryptText(key, OWNER, ProfileField.About, "Coffee first.", nonce)
        val avatar = ProfileCipher.encryptAvatar(key, OWNER, AVATAR_JPEG, nonce)

        assertEquals(157, name.size, "name ciphertext length")
        assertEquals(NAME_SHA256, sha256(name), "name ciphertext SHA-256")
        assertEquals(541, about.size, "about ciphertext length")
        assertEquals(ABOUT_SHA256, sha256(about), "about ciphertext SHA-256")
        assertEquals(AVATAR_CIPHERTEXT, avatar.toHex(), "avatar ciphertext")
    }

    @Test
    fun `docs content-schema states the same vectors`() {
        val path = checkNotNull(System.getProperty("msgr.contentSchema")) { "msgr.contentSchema is not set" }
        val doc = File(path).readText(Charsets.UTF_8)

        listOf(NAME_KEY, ABOUT_KEY, AVATAR_KEY, NAME_SHA256, ABOUT_SHA256, AVATAR_CIPHERTEXT, OWNER).forEach {
            assertTrue(it in doc, "docs/content-schema.md lacks $it")
        }
    }

    @Test
    fun `every field round-trips under its key, with fresh nonces`() {
        val name = ProfileCipher.encryptText(key, OWNER, ProfileField.Name, "Rowan Ó'Brien 🙂")
        val again = ProfileCipher.encryptText(key, OWNER, ProfileField.Name, "Rowan Ó'Brien 🙂")
        val about = ProfileCipher.encryptText(key, OWNER, ProfileField.About, "")
        val avatar = ProfileCipher.encryptAvatar(key, OWNER, AVATAR_JPEG)

        assertFalse(name.contentEquals(again), "two encryptions shared a nonce")
        val opened = text(ProfileCipher.decryptText(key, OWNER, ProfileField.Name, name))
        assertEquals("Rowan Ó'Brien 🙂", opened, "name")
        assertEquals("", text(ProfileCipher.decryptText(key, OWNER, ProfileField.About, about)), "empty about")
        val image = ProfileCipher.decryptAvatar(key, OWNER, avatar) as? ProfileDecrypt.Bytes
        assertTrue(image?.bytes?.contentEquals(AVATAR_JPEG) == true, "avatar opened as $image")
    }

    @Test
    fun `a wrong key, another owner, another field or a changed byte is Undecryptable`() {
        val name = ProfileCipher.encryptText(key, OWNER, ProfileField.Name, "Rowan")
        val tampered = name.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        val cases =
            mapOf(
                "wrong key" to ProfileCipher.decryptText(ProfileKey.generate(), OWNER, ProfileField.Name, name),
                "other owner" to ProfileCipher.decryptText(key, OTHER, ProfileField.Name, name),
                "as about" to ProfileCipher.decryptText(key, OWNER, ProfileField.About, name),
                "tampered" to ProfileCipher.decryptText(key, OWNER, ProfileField.Name, tampered),
                "truncated" to ProfileCipher.decryptText(key, OWNER, ProfileField.Name, name.copyOf(20)),
                "empty" to ProfileCipher.decryptText(key, OWNER, ProfileField.Name, ByteArray(0)),
                "bad version" to
                    ProfileCipher.decryptText(key, OWNER, ProfileField.Name, name.copyOf().also { it[0] = 2 }),
                "avatar as name" to ProfileCipher.decryptAvatar(key, OWNER, name),
            )

        cases.forEach { (case, result) ->
            assertEquals(ProfileDecrypt.Undecryptable, result, "$case opened as $result")
        }
    }

    @Test
    fun `the owner ACI is bound in lower case`() {
        val name = ProfileCipher.encryptText(key, OWNER.uppercase(), ProfileField.Name, "Rowan")

        assertEquals("Rowan", text(ProfileCipher.decryptText(key, OWNER, ProfileField.Name, name)), "upper-case owner")
    }

    @Test
    fun `text over its bucket or containing NUL is refused, and the ciphertext length never depends on the text`() {
        assertTrue(ProfileCipher.fits(ProfileField.Name, "x".repeat(128)), "128 bytes must fit the name bucket")
        assertFalse(ProfileCipher.fits(ProfileField.Name, "x".repeat(129)), "129 bytes fit the name bucket")
        assertFalse(ProfileCipher.fits(ProfileField.Name, "é".repeat(65)), "130 UTF-8 bytes fit the name bucket")
        assertFalse(ProfileCipher.fits(ProfileField.Name, "a\u0000b"), "NUL fits")
        assertFalse(ProfileCipher.fits(ProfileField.About, "x".repeat(513)), "513 bytes fit the about bucket")
        assertThrows<IllegalArgumentException> {
            ProfileCipher.encryptText(key, OWNER, ProfileField.Name, "x".repeat(129))
        }
        val lengths =
            listOf("", "R", "x".repeat(128)).map { ProfileCipher.encryptText(key, OWNER, ProfileField.Name, it).size }
        assertEquals(listOf(157, 157, 157), lengths, "name ciphertext lengths")
    }

    @Test
    fun `an avatar over the server cap is refused`() {
        val max = ByteArray(ProfileCipher.AVATAR_MAX_PLAINTEXT_BYTES)

        assertEquals(1_048_576, ProfileCipher.encryptAvatar(key, OWNER, max).size, "largest avatar ciphertext")
        assertThrows<IllegalArgumentException> { ProfileCipher.encryptAvatar(key, OWNER, ByteArray(max.size + 1)) }
    }

    @Test
    fun `a profile key is exactly 32 bytes, compares by content and never prints them`() {
        val copy = checkNotNull(ProfileKey.fromBase64(key.toBase64()))

        assertEquals(key, copy, "base64 round trip")
        assertEquals(key.hashCode(), copy.hashCode(), "hash")
        assertNotEquals(key, ProfileKey.generate(), "two generated keys")
        assertEquals(null, ProfileKey.of(ByteArray(31)), "31 bytes")
        assertEquals(null, ProfileKey.fromBase64("not base64"), "garbage")
        assertEquals("ProfileKey", key.toString(), "toString")
    }

    private fun text(result: ProfileDecrypt): String? = (result as? ProfileDecrypt.Text)?.value

    private companion object {
        const val OWNER = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val OTHER = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        const val NAME_KEY = "88f4861d8207fd4d28c0c89f615d7e43b22b8aa3beb91bac9a7626be8ee5ca73"
        const val ABOUT_KEY = "7e5e25e0b452abde6b51fe74d787392c05fd213d75e8c8abc9a54d5eb67e8504"
        const val AVATAR_KEY = "157b25146a807ffb75d67f3e66aa9b9b3728f2563cd42cc30ebdfc7bc69e7013"
        const val NAME_SHA256 = "28ff3f4004c862703c8204e9e2152c577a7da3fc56a532417ca48c785039b69c"
        const val ABOUT_SHA256 = "6b6a2b193179f3d4666e66b3b4d0b5a65f8d677c06a8bc756a402accf55cf5b0"
        const val AVATAR_CIPHERTEXT = "01777777777777777777777777967274a5b7a97a9012c8132c22c75cb40e9615a7"
        val AVATAR_JPEG = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xd9.toByte())

        fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

        fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()
    }
}
