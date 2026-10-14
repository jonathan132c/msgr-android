package app.msgr.core.discovery

import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * number_hash, byte for byte as msgr-server computes it (src/crypto/number-hash.ts): HMAC-SHA256 keyed by the
 * pepper's bytes over the UTF-8 E.164 string, sent as standard padded base64 (44 characters). GET /discovery/pepper
 * serves the pepper as base64 of those bytes, so the key is the DECODED pepper — hashing the base64 text itself would
 * silently match nobody.
 *
 * Neither the pepper nor a hash ever reaches toString or a log.
 */
class NumberHasher private constructor(
    private val pepper: ByteArray,
) {
    /** The base64 number_hash of [e164] (already normalized by [PhoneNumbers]). */
    fun hash(e164: String): String {
        val mac = Mac.getInstance(ALGORITHM)
        mac.init(SecretKeySpec(pepper, ALGORITHM))
        return Base64.getEncoder().encodeToString(mac.doFinal(e164.toByteArray(Charsets.UTF_8)))
    }

    override fun toString(): String = "NumberHasher"

    /** Building one from the server's pepper. */
    companion object {
        private const val ALGORITHM = "HmacSHA256"

        /** From GET /discovery/pepper's value; null when it is not non-empty standard base64. */
        fun fromServerPepper(base64: String): NumberHasher? = try {
            Base64.getDecoder().decode(base64).takeIf { it.isNotEmpty() }?.let(::NumberHasher)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
