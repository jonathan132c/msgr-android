package app.msgr.core.profile

import org.signal.libsignal.protocol.kdf.HKDF
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The three encrypted profile fields, with the HKDF info / AAD name each uses and the padded size of the text ones. */
enum class ProfileField(
    val wire: String,
    /** Plaintext bytes a text field is zero-padded to; null for the avatar, which is not padded. */
    val bucket: Int?,
) {
    Name("name", NAME_BUCKET),
    About("about", ABOUT_BUCKET),
    Avatar("avatar", null),
}

/** Name plaintext is padded to 128 UTF-8 bytes (a 157-byte ciphertext). */
private const val NAME_BUCKET = 128

/** About plaintext is padded to 512 UTF-8 bytes (a 541-byte ciphertext). */
private const val ABOUT_BUCKET = 512

/** What [ProfileCipher] opened: the text or bytes, or [Undecryptable] — never an exception. */
sealed interface ProfileDecrypt {
    /** A text field (name, about) opened to [value]. */
    class Text(
        val value: String,
    ) : ProfileDecrypt {
        override fun toString(): String = "Text"
    }

    /** The avatar opened to [bytes] (a JPEG). */
    class Bytes(
        val bytes: ByteArray,
    ) : ProfileDecrypt {
        override fun toString(): String = "Bytes(${bytes.size})"
    }

    /** No key, a wrong key, another owner or field, a tampered or malformed ciphertext: nothing is readable. */
    data object Undecryptable : ProfileDecrypt
}

/**
 * The profile encryption (MSGR-2.8-ANDROID), the byte contract iOS (MSGR-2.9-IOS) reproduces; docs/content-schema.md
 * ("Profile encryption") states it with vectors.
 *
 * - Per-field key = libsignal HKDF.deriveSecrets(profileKey, UTF-8 "msgr-profile-v1:" + field, 32).
 * - Ciphertext = 0x01 || 12-byte random nonce || AES-256-GCM(padded plaintext) || 16-byte tag.
 * - AAD = UTF-8 field name || 0x00 || owner ACI in lower case, so a field cannot be replayed as another field or as
 *   another account's profile.
 * - Name and about are UTF-8 zero-padded to [ProfileField.bucket] bytes, so the ciphertext length does not reveal
 *   the text length; longer text, or text containing U+0000, is refused ([fits]).
 *
 * The KDF and the AEAD are library code (libsignal, javax.crypto); only the layout is msgr's. Pure JVM.
 */
// detekt TooManyFunctions: one object owns the whole byte contract (fit check, both directions, KDF, AAD, seal/open).
@Suppress("TooManyFunctions")
object ProfileCipher {
    /** The leading version byte of every profile ciphertext. */
    const val VERSION: Byte = 1

    /** GCM nonce length. */
    const val NONCE_BYTES = 12

    /** GCM tag length. */
    const val TAG_BYTES = 16

    /** Version byte, nonce and tag: what encryption adds to the plaintext. */
    const val OVERHEAD = 1 + NONCE_BYTES + TAG_BYTES

    /** msgr-server's AVATAR_MAX_BYTES: the largest encrypted avatar upload-url presigns. */
    const val AVATAR_MAX_CIPHERTEXT_BYTES = 1_048_576

    /** The largest avatar JPEG that still encrypts within [AVATAR_MAX_CIPHERTEXT_BYTES]. */
    const val AVATAR_MAX_PLAINTEXT_BYTES = AVATAR_MAX_CIPHERTEXT_BYTES - OVERHEAD

    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val INFO_PREFIX = "msgr-profile-v1:"
    private const val KEY_BYTES = 32
    private const val TAG_BITS = TAG_BYTES * 8
    private const val NUL = '\u0000'
    private val random = SecureRandom()

    /** True when [text] may be stored in text [field]: no U+0000 and at most the field's bucket in UTF-8 bytes. */
    fun fits(
        field: ProfileField,
        text: String,
    ): Boolean {
        val bucket = field.bucket ?: return false
        return NUL !in text && text.toByteArray(Charsets.UTF_8).size <= bucket
    }

    /** Encrypts [text] as text [field] of [ownerAci]'s profile; throws IllegalArgumentException unless it [fits]. */
    fun encryptText(
        key: ProfileKey,
        ownerAci: String,
        field: ProfileField,
        text: String,
    ): ByteArray = encryptText(key, ownerAci, field, text, newNonce())

    /** Encrypts [jpeg] as [ownerAci]'s avatar; throws IllegalArgumentException over [AVATAR_MAX_PLAINTEXT_BYTES]. */
    fun encryptAvatar(
        key: ProfileKey,
        ownerAci: String,
        jpeg: ByteArray,
    ): ByteArray = encryptAvatar(key, ownerAci, jpeg, newNonce())

    /** Opens text [field] of [ownerAci]'s profile; [ProfileDecrypt.Undecryptable] on any failure. */
    // detekt ReturnCount: guard clauses (no plaintext, wrong padded length), then the strict UTF-8 decode.
    @Suppress("ReturnCount")
    fun decryptText(
        key: ProfileKey,
        ownerAci: String,
        field: ProfileField,
        ciphertext: ByteArray,
    ): ProfileDecrypt {
        requireNotNull(field.bucket) { "not a text field: $field" }
        val padded = open(key, ownerAci, field, ciphertext) ?: return ProfileDecrypt.Undecryptable
        if (padded.size != field.bucket) return ProfileDecrypt.Undecryptable
        var end = padded.size
        while (end > 0 && padded[end - 1] == 0.toByte()) end--
        val decoder =
            Charsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            ProfileDecrypt.Text(decoder.decode(ByteBuffer.wrap(padded, 0, end)).toString())
        } catch (_: CharacterCodingException) {
            ProfileDecrypt.Undecryptable
        }
    }

    /** Opens [ownerAci]'s avatar; [ProfileDecrypt.Undecryptable] on any failure. */
    fun decryptAvatar(
        key: ProfileKey,
        ownerAci: String,
        ciphertext: ByteArray,
    ): ProfileDecrypt = open(key, ownerAci, ProfileField.Avatar, ciphertext)?.let { ProfileDecrypt.Bytes(it) }
        ?: ProfileDecrypt.Undecryptable

    /** [encryptText] with a fixed [nonce]: the contract vectors' entry point. */
    internal fun encryptText(
        key: ProfileKey,
        ownerAci: String,
        field: ProfileField,
        text: String,
        nonce: ByteArray,
    ): ByteArray {
        val bucket = requireNotNull(field.bucket) { "not a text field: $field" }
        require(fits(field, text)) { "${field.wire} is over $bucket UTF-8 bytes or contains U+0000" }
        return seal(key, ownerAci, field, text.toByteArray(Charsets.UTF_8).copyOf(bucket), nonce)
    }

    /** [encryptAvatar] with a fixed [nonce]: the contract vectors' entry point. */
    internal fun encryptAvatar(
        key: ProfileKey,
        ownerAci: String,
        jpeg: ByteArray,
        nonce: ByteArray,
    ): ByteArray {
        require(jpeg.size <= AVATAR_MAX_PLAINTEXT_BYTES) { "avatar over $AVATAR_MAX_PLAINTEXT_BYTES bytes" }
        return seal(key, ownerAci, ProfileField.Avatar, jpeg, nonce)
    }

    /** The 32-byte AES key of [field] under [key]: libsignal's HKDF, no salt. */
    internal fun fieldKey(
        key: ProfileKey,
        field: ProfileField,
    ): ByteArray = HKDF.deriveSecrets(key.bytes(), (INFO_PREFIX + field.wire).toByteArray(Charsets.UTF_8), KEY_BYTES)

    /** UTF-8 field name, 0x00, lower-case owner ACI. */
    internal fun aad(
        field: ProfileField,
        ownerAci: String,
    ): ByteArray = (field.wire + NUL + ownerAci.lowercase(Locale.ROOT)).toByteArray(Charsets.UTF_8)

    private fun seal(
        key: ProfileKey,
        ownerAci: String,
        field: ProfileField,
        plaintext: ByteArray,
        nonce: ByteArray,
    ): ByteArray = sealWith(fieldKey(key, field), aad(field, ownerAci), plaintext, nonce)

    private fun open(
        key: ProfileKey,
        ownerAci: String,
        field: ProfileField,
        ciphertext: ByteArray,
    ): ByteArray? = openWith(fieldKey(key, field), aad(field, ownerAci), ciphertext)

    /**
     * The one AES-256-GCM layout every profile field shares: 0x01 || [nonce] || ciphertext || tag over [aad]. The
     * screenshot flag ([ProfileFlags], MSGR-33.6-ANDROID) reuses it with its own key and an empty AAD.
     */
    internal fun sealWith(
        fieldKey: ByteArray,
        aad: ByteArray,
        plaintext: ByteArray,
        nonce: ByteArray,
    ): ByteArray {
        require(nonce.size == NONCE_BYTES) { "nonce must be $NONCE_BYTES bytes" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(fieldKey, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(aad)
        val sealed = cipher.doFinal(plaintext)
        return byteArrayOf(VERSION) + nonce + sealed
    }

    /** The inverse of [sealWith]: the plaintext, or null for a short input, another version or a failed tag. */
    internal fun openWith(
        fieldKey: ByteArray,
        aad: ByteArray,
        ciphertext: ByteArray,
    ): ByteArray? {
        if (ciphertext.size < OVERHEAD || ciphertext[0] != VERSION) return null
        val nonce = ciphertext.copyOfRange(1, 1 + NONCE_BYTES)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val spec = GCMParameterSpec(TAG_BITS, nonce)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(fieldKey, "AES"), spec)
            cipher.updateAAD(aad)
            cipher.doFinal(ciphertext, 1 + NONCE_BYTES, ciphertext.size - 1 - NONCE_BYTES)
        } catch (_: GeneralSecurityException) {
            // AEADBadTagException (wrong key, owner, field or a tampered byte) is a GeneralSecurityException.
            null
        }
    }

    /** A fresh random GCM nonce. */
    internal fun newNonce(): ByteArray = ByteArray(NONCE_BYTES).also(random::nextBytes)
}
