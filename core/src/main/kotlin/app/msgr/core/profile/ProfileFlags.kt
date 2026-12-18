package app.msgr.core.profile

import org.signal.libsignal.protocol.kdf.HKDF
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The profile flag (MSGR-33.6-ANDROID; the same bytes as MSGR-33.2-SERVER, MSGR-33.7-IOS and MSGR-33.8-DESKTOP):
 * whether the account's PRIMARY device allows screenshots, sealed under the profile key so only contacts holding it
 * can read it. docs/content-schema.md ("Flags") states the contract with vectors.
 *
 * - Field key = libsignal HKDF.deriveSecrets(profileKey, empty salt, UTF-8 `msgr-profile-v1/flags`, 32). The info
 *   string uses `/`, NOT the `:` of [ProfileCipher]'s name/about/avatar keys: the other platforms derive the flag
 *   that way and the vector pins it. [ProfileField] therefore has no Flags entry and [ProfileCipher] is untouched.
 * - Plaintext = canonical JSON `{"screenshotsAllowed":true}` or `{"screenshotsAllowed":false}`, UTF-8, zero-padded
 *   to [FLAGS_BUCKET] bytes.
 * - Ciphertext = 0x01 || 12-byte nonce || AES-256-GCM(plaintext) || 16-byte tag ([SEALED_BYTES]), with NO AAD
 *   (unlike the other fields), sent as standard padded base64 in PUT /v1/profile's optional `flagsCiphertext`.
 *
 * [open] answers null for anything that is not an authenticated, canonical document, so an absent, unreadable or
 * tampered flag never reads as "allowed". Pure JVM; logs nothing.
 */
object ProfileFlags {
    /** The sealed plaintext is zero-padded to this many UTF-8 bytes. */
    const val FLAGS_BUCKET = 32

    /** Version byte, nonce, padded plaintext and tag: the exact length of every sealed flag. */
    const val SEALED_BYTES = ProfileCipher.OVERHEAD + FLAGS_BUCKET

    /** The HKDF info string; differs from [ProfileCipher]'s `msgr-profile-v1:` prefix on purpose. */
    const val INFO = "msgr-profile-v1/flags"

    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val KEY_BYTES = 32
    private const val TAG_BITS = ProfileCipher.TAG_BYTES * 8
    private const val ALLOWED_JSON = "{\"screenshotsAllowed\":true}"
    private const val BLOCKED_JSON = "{\"screenshotsAllowed\":false}"
    private val random = SecureRandom()
    private val infoBytes = INFO.toByteArray(Charsets.UTF_8)

    /** Seals [screenshotsAllowed] with a fresh random nonce. */
    fun seal(
        key: ProfileKey,
        screenshotsAllowed: Boolean,
    ): ByteArray = seal(key, screenshotsAllowed, ByteArray(ProfileCipher.NONCE_BYTES).also(random::nextBytes))

    /** [seal] as the standard padded base64 string PUT /v1/profile carries. */
    fun sealBase64(
        key: ProfileKey,
        screenshotsAllowed: Boolean,
    ): String = Base64.getEncoder().encodeToString(seal(key, screenshotsAllowed))

    /**
     * Opens [ciphertext]: true or false when it is exactly a sealed canonical flag document under [key], otherwise
     * null (wrong length or version, a failed tag, another key or field, a plaintext that is not one of the two
     * documents). Never throws.
     */
    // detekt ReturnCount: guard clauses for length, version and tag, then the canonical-document check.
    @Suppress("ReturnCount")
    fun open(
        key: ProfileKey,
        ciphertext: ByteArray,
    ): Boolean? {
        if (ciphertext.size != SEALED_BYTES || ciphertext[0] != ProfileCipher.VERSION) return null
        val padded =
            try {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                val body = 1 + ProfileCipher.NONCE_BYTES
                val nonce = ciphertext.copyOfRange(1, body)
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(fieldKey(key), "AES"), GCMParameterSpec(TAG_BITS, nonce))
                cipher.doFinal(ciphertext, body, ciphertext.size - body)
            } catch (_: GeneralSecurityException) {
                // AEADBadTagException (wrong key, a tampered byte) is a GeneralSecurityException.
                return null
            }
        var end = padded.size
        while (end > 0 && padded[end - 1] == 0.toByte()) end--
        return when (String(padded, 0, end, Charsets.UTF_8)) {
            ALLOWED_JSON -> true
            BLOCKED_JSON -> false
            else -> null
        }
    }

    /** The 32-byte AES key of the flag under [key]: libsignal's HKDF, empty salt, info [INFO]. */
    internal fun fieldKey(key: ProfileKey): ByteArray = HKDF.deriveSecrets(key.bytes(), infoBytes, KEY_BYTES)

    /** [seal] with a fixed [nonce]: the contract vectors' entry point. */
    internal fun seal(
        key: ProfileKey,
        screenshotsAllowed: Boolean,
        nonce: ByteArray,
    ): ByteArray {
        require(nonce.size == ProfileCipher.NONCE_BYTES) { "nonce must be ${ProfileCipher.NONCE_BYTES} bytes" }
        val json = if (screenshotsAllowed) ALLOWED_JSON else BLOCKED_JSON
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(fieldKey(key), "AES"), GCMParameterSpec(TAG_BITS, nonce))
        val sealed = cipher.doFinal(json.toByteArray(Charsets.UTF_8).copyOf(FLAGS_BUCKET))
        return byteArrayOf(ProfileCipher.VERSION) + nonce + sealed
    }
}
