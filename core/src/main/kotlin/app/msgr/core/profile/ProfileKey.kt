package app.msgr.core.profile

import java.security.SecureRandom
import java.util.Base64

/**
 * This account's (or a contact's) 32-byte profile key (MSGR-2.8-ANDROID): the secret every profile field is encrypted
 * under ([ProfileCipher]). The server never sees it; it travels only inside Signal-encrypted content documents
 * (`profileKey`, docs/content-schema.md) to the people this account messages.
 *
 * Holds a private copy of its bytes, compares by content, and never prints them: toString names the type only.
 */
class ProfileKey private constructor(
    private val bytes: ByteArray,
) {
    /** A copy of the 32 key bytes (the caller may wipe or store it). */
    fun bytes(): ByteArray = bytes.copyOf()

    /** Standard padded base64 (RFC 4648 §4), the content document's `profileKey` form. */
    fun toBase64(): String = Base64.getEncoder().encodeToString(bytes)

    override fun equals(other: Any?): Boolean = other is ProfileKey && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = bytes.contentHashCode()

    /** No key bytes: a profile key opens a profile, so it must never reach a log line. */
    override fun toString(): String = "ProfileKey"

    /** Generation and parsing; anything that is not exactly [SIZE] bytes is refused. */
    companion object {
        /** A profile key is 256 bits. */
        const val SIZE = 32

        private val random = SecureRandom()

        /** A fresh random key (registration, or the first open of a pre-2.8 install). */
        fun generate(): ProfileKey = ProfileKey(ByteArray(SIZE).also(random::nextBytes))

        /** [bytes] as a key, or null when it is not exactly [SIZE] bytes. Copies the input. */
        fun of(bytes: ByteArray): ProfileKey? = if (bytes.size == SIZE) ProfileKey(bytes.copyOf()) else null

        /** The key standard base64 [value] spells, or null when it is not valid base64 of exactly [SIZE] bytes. */
        fun fromBase64(value: String): ProfileKey? = try {
            of(Base64.getDecoder().decode(value))
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
