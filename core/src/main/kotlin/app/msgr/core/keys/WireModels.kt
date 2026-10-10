package app.msgr.core.keys

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// The pre-key wire contract (MSGR-1.5-SERVER). Field names are the server's JSON keys and must never be renamed.
// Every key is base64 of libsignal's serialize() output (the server validates the decoded lengths), except a Kyber
// public key, which travels RAW (1568 bytes, the type byte stripped; see kyberBody in PreKeyManager.kt).

/**
 * PUT /keys body. [signedPreKey] and [pqLastResortPreKey] default to null and are OMITTED by [KeysJson] when
 * absent: a refill-only upload never sends a signed key it did not rotate, nor a second last-resort key. The two
 * pool arrays have no default, so they are always present (empty when that kind is not being uploaded).
 */
@Serializable
internal data class UploadKeysRequest(
    val identityKey: String,
    val signedPreKey: SignedKeyBody? = null,
    val pqLastResortPreKey: SignedKeyBody? = null,
    val oneTimePreKeys: List<OneTimeKeyBody>,
    val pqOneTimePreKeys: List<SignedKeyBody>,
)

/** A signed pre-key (Curve25519 or Kyber-1024): its id, base64 public key and the identity key's signature. */
@Serializable
internal data class SignedKeyBody(
    val keyId: Int,
    val publicKey: String,
    val signature: String,
)

/** A one-time Curve25519 pre-key: unsigned. */
@Serializable
internal data class OneTimeKeyBody(
    val keyId: Int,
    val publicKey: String,
)

/** GET /keys/count reply: how many one-time keys of each kind the server still holds for this device. */
@Serializable
internal data class KeyCountResponse(
    val oneTime: Int,
    val pqOneTime: Int,
)

/**
 * The pre-key JSON configuration. encodeDefaults = false is load-bearing: a null signedPreKey/pqLastResortPreKey
 * is OMITTED rather than sent as null; ignoreUnknownKeys lets error bodies carry their `error` envelope.
 */
internal val KeysJson: Json =
    Json {
        encodeDefaults = false
        ignoreUnknownKeys = true
    }
