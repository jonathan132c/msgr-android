package app.msgr.core.groups

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The group-state contract shared with iOS (MSGR-6.2-ANDROID; docs/content-schema.md "Group state"): the state's
 * canonical JSON `{"name","description","avatarAttachmentId"?,"timerSeconds"}` (no whitespace, the optional avatar
 * omitted when absent) sealed with AES-256-GCM under the 32-byte group key into `nonce (12) ‖ ciphertext ‖ tag (16)` —
 * CryptoKit's AES.GCM.SealedBox.combined. The relay stores the result as stateCiphertext and never reads it.
 *
 * javax.crypto's AES-GCM, not a hand-rolled construction; nothing here logs.
 */
// detekt ReturnCount: decodeJson and open are guard-clause readers; each refusal returns null early.
@Suppress("ReturnCount")
object GroupStateCipher {
    /** A group key's length in bytes. */
    const val KEY_BYTES = 32

    /** The relay refuses a larger stateCiphertext (MSGR-6.1-SERVER: 64 KiB), so the client checks it first. */
    const val MAX_CIPHERTEXT_BYTES = 64 * 1024

    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    /** A fresh random group key. */
    fun newKey(random: SecureRandom = SecureRandom()): ByteArray = ByteArray(KEY_BYTES).also(random::nextBytes)

    /** [state]'s canonical JSON (the plaintext [seal] encrypts). */
    fun encodeJson(state: GroupState): String = buildJsonObject {
        put("name", state.name)
        put("description", state.description)
        state.avatarAttachmentId?.let { put("avatarAttachmentId", it) }
        put("timerSeconds", state.timerSeconds)
    }.toString()

    /** Reads [json]; null when it is not a state object (a missing name, a negative timer, malformed JSON). */
    fun decodeJson(json: String): GroupState? {
        val document =
            try {
                Json.parseToJsonElement(json) as? JsonObject
            } catch (_: SerializationException) {
                null
            } ?: return null
        val name = document.string("name") ?: return null
        val timer = (document["timerSeconds"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: 0
        if (timer < 0) return null
        return GroupState(name, document.string("description").orEmpty(), document.string("avatarAttachmentId"), timer)
    }

    /** [state] sealed under [key]: `nonce ‖ ciphertext ‖ tag`. */
    fun seal(
        state: GroupState,
        key: ByteArray,
        random: SecureRandom = SecureRandom(),
    ): ByteArray {
        require(key.size == KEY_BYTES) { "a group key is $KEY_BYTES bytes, was ${key.size}" }
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        return nonce + cipher.doFinal(encodeJson(state).toByteArray(Charsets.UTF_8))
    }

    /** Opens [sealed] under [key]; null when the key is wrong, the bytes were altered, or the plaintext is no state. */
    fun open(
        sealed: ByteArray,
        key: ByteArray,
    ): GroupState? {
        if (key.size != KEY_BYTES || sealed.size < NONCE_BYTES + TAG_BITS / Byte.SIZE_BITS) return null
        val plaintext =
            try {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                val spec = GCMParameterSpec(TAG_BITS, sealed, 0, NONCE_BYTES)
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), spec)
                cipher.doFinal(sealed, NONCE_BYTES, sealed.size - NONCE_BYTES)
            } catch (_: GeneralSecurityException) {
                return null
            }
        return decodeJson(String(plaintext, Charsets.UTF_8))
    }

    private fun JsonObject.string(name: String): String? {
        val primitive = this[name] as? JsonPrimitive
        return primitive?.takeIf { it.isString }?.content
    }
}
