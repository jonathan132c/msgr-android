package app.msgr.core.profile

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// The profile wire contract (MSGR-2.2-SERVER, checked against msgr-server src/profiles/routes.ts). Field names are the
// server's JSON keys and must never be renamed; the request bodies are additionalProperties: false. Binary values are
// standard padded base64. There is structurally NO phone-number field anywhere here: "Who can see my number" is
// honoured by the profile never carrying one.

/** PUT /profile body: the two encrypted text fields and, optionally, the avatar object upload-url issued. */
@Serializable
internal data class PutProfileRequest(
    val nameCiphertext: String,
    val aboutCiphertext: String,
    val avatarKey: String? = null,
    /** MSGR-33.6: the sealed primary-device screenshot flag; null is OMITTED from the body (encodeDefaults is off). */
    val flagsCiphertext: String? = null,
) {
    override fun toString(): String = "PutProfileRequest(avatar=${avatarKey != null}, flags=${flagsCiphertext != null})"
}

/** GET /profile/{aci} reply: ciphertext only (plus the public identity key, unused here) and a presigned avatar GET. */
@Serializable
internal data class ProfileResponse(
    val nameCiphertext: String,
    val aboutCiphertext: String,
    val identityKey: String? = null,
    val avatarUrl: String? = null,
    /** MSGR-33.6: the stored sealed flag, served only when the owner's primary device published one. */
    val flagsCiphertext: String? = null,
) {
    override fun toString(): String = "ProfileResponse(avatar=${avatarUrl != null})"
}

/** POST /profile/avatar/upload-url body: the encrypted avatar's exact byte count (1..1 048 576). */
@Serializable
internal data class AvatarUploadUrlRequest(
    val contentLength: Long,
)

/** The headers the presigned avatar PUT must carry. */
@Serializable
internal data class AvatarUploadHeaders(
    @SerialName("content-length") val contentLength: String,
)

/** POST /profile/avatar/upload-url reply: the server-minted object key and its presigned PUT. */
@Serializable
internal data class AvatarUploadUrlResponse(
    val avatarKey: String,
    val uploadUrl: String,
    val uploadHeaders: AvatarUploadHeaders,
) {
    /** The URL is a bearer credential for the object until it expires: it never reaches a log line. */
    override fun toString(): String = "AvatarUploadUrlResponse"
}
