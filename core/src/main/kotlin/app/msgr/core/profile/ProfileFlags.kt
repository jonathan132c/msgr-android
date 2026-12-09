package app.msgr.core.profile

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import org.signal.libsignal.protocol.kdf.HKDF
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * The profile's screenshot flag (MSGR-33.6-ANDROID), part 2 of the screenshot-privacy contract that msgr-server
 * (MSGR-33.2), iOS (MSGR-33.7) and desktop (MSGR-33.8) reproduce; docs/content-schema.md ("Profile encryption", item 8)
 * states it with vectors. The primary device seals whether it allows screenshots, so a peer can warn about it.
 *
 * - Plaintext = the canonical UTF-8 JSON `{"screenshotsAllowed":true}` or `{"screenshotsAllowed":false}`,
 *   zero-padded to exactly [BUCKET] = 32 bytes, so the ciphertext (61 bytes) never reveals the value.
 * - Key = libsignal HKDF(profile key, no salt, info UTF-8 [FLAGS_INFO] — a SLASH, not the colon the other three
 *   fields use — , 32 bytes); layout = [ProfileCipher]'s 0x01 || nonce || AES-256-GCM || tag.
 * - AAD = none. The ticket's vector (profile key 0x11 x32, nonce 0x22 x12) reproduces only with an empty AAD, unlike
 *   the other fields' field||0x00||owner ACI, so the flag is not bound to an owner.
 *
 * It is deliberately NOT a [ProfileField]: ProfileCipher's text and avatar paths iterate those. [open] never throws:
 * every failure is null, which a reader treats as "no flag" (no dot). Pure JVM.
 */
object ProfileFlags {
    /** The HKDF info of the flags field. */
    const val FLAGS_INFO = "msgr-profile-v1/flags"

    /** Plaintext bytes the flag document is zero-padded to. */
    const val BUCKET = 32

    private const val KEY_BYTES = 32
    private const val FIELD = "screenshotsAllowed"
    private val NO_AAD = ByteArray(0)

    /** Seals [screenshotsAllowed] under [key] with a fresh random nonce. */
    fun seal(
        key: ProfileKey,
        screenshotsAllowed: Boolean,
    ): ByteArray = seal(key, screenshotsAllowed, ProfileCipher.newNonce())

    /**
     * Opens [ciphertext]: true or false as sealed, or null when it is not a flag — a failed tag (wrong key, a changed
     * byte), another version, a short input, a plaintext that is not exactly [BUCKET] bytes, invalid UTF-8, or JSON
     * that is not an object whose screenshotsAllowed is a JSON boolean.
     */
    fun open(
        key: ProfileKey,
        ciphertext: ByteArray,
    ): Boolean? {
        val padded = ProfileCipher.openWith(fieldKey(key), NO_AAD, ciphertext)
        return if (padded == null || padded.size != BUCKET) null else parse(padded)
    }

    /** [seal] with a fixed [nonce]: the contract vectors' entry point. */
    internal fun seal(
        key: ProfileKey,
        screenshotsAllowed: Boolean,
        nonce: ByteArray,
    ): ByteArray {
        val json = """{"$FIELD":$screenshotsAllowed}"""
        return ProfileCipher.sealWith(fieldKey(key), NO_AAD, json.toByteArray(Charsets.UTF_8).copyOf(BUCKET), nonce)
    }

    /** The 32-byte AES key of the flags field under [key]: libsignal's HKDF, no salt. */
    internal fun fieldKey(key: ProfileKey): ByteArray {
        val info = FLAGS_INFO.toByteArray(Charsets.UTF_8)
        return HKDF.deriveSecrets(key.bytes(), info, KEY_BYTES)
    }

    private fun parse(padded: ByteArray): Boolean? {
        var end = padded.size
        while (end > 0 && padded[end - 1] == 0.toByte()) end--
        val decoder =
            Charsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            val text = decoder.decode(ByteBuffer.wrap(padded, 0, end)).toString()
            val flag = (Json.parseToJsonElement(text) as? JsonObject)?.get(FIELD) as? JsonPrimitive
            if (flag == null || flag.isString) null else flag.booleanOrNull
        } catch (_: CharacterCodingException) {
            null
        } catch (_: IllegalArgumentException) {
            // kotlinx.serialization's SerializationException is an IllegalArgumentException: not JSON at all.
            null
        }
    }
}
