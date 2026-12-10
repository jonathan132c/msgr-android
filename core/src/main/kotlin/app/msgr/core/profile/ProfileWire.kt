package app.msgr.core.profile

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// The profile wire contract (MSGR-2.2-SERVER, checked against msgr-server src/profiles/routes.ts). Field names are the
// server's JSON keys and must never be renamed; the request bodies are additionalProperties: false. Binary values are
// standard padded base64. There is structurally NO phone-number field anywhere here: "Who can see my number" is
// honoured by the profile never carrying one.

/**
 * PUT /profile body: the two encrypted text fields and, optionally, the avatar object upload-url issued and the
 * screenshot flag ([ProfileFlags], MSGR-33.2-SERVER's `flagsCiphertext`: sent only by the primary device; an omitted
 * field is OMITTED from the JSON, never null, and the relay keeps the stored value).
 */
@Serializable
internal data class PutProfileRequest(
    val nameCiphertext: String,
    val aboutCiphertext: String,
    val avatarKey: String? = null,
    val flagsCiphertext: String? = null,
) {
    override fun toString(): String = "PutProfileRequest(avatar=${avatarKey != null}, flags=${flagsCiphertext != null})"
}

/**
 * GET /profile/{aci} reply: ciphertext only (plus the public identity key, unused here) and a presigned avatar GET;
 * [flagsCiphertext] is absent from a profile that never had one (or from a relay older than MSGR-33.2-SERVER).
 */
@Serializable
internal data class ProfileResponse(
    val nameCiphertext: String,
    val aboutCiphertext: String,
    val identityKey: String? = null,
    val avatarUrl: String? = null,
    val flagsCiphertext: String? = null,
) {
    override fun toString(): String = "ProfileResponse(avatar=${avatarUrl != null}, flags=${flagsCiphertext != null})"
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
