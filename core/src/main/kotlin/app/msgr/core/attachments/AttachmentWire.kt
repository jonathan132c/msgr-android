package app.msgr.core.attachments

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// The attachment wire contract (MSGR-5.1-SERVER, checked against msgr-server src/attachments/routes.ts). Field names
// are the server's JSON keys and must never be renamed.

/**
 * POST /attachments/upload-url body. [contentLength] is the CIPHERTEXT's exact byte count (1..104 857 600): the server
 * presigns the PUT for exactly that length, which is how its 100 MiB cap gets into the signature.
 */
@Serializable
internal data class UploadUrlRequest(
    val contentLength: Long,
)

/**
 * POST /attachments/upload-url reply: the server-minted [attachmentId], a presigned [uploadUrl] (valid one hour) and
 * the headers the PUT must carry ([uploadHeaders], at least `content-length`).
 */
@Serializable
internal data class UploadUrlResponse(
    val attachmentId: String,
    val uploadUrl: String,
    val uploadHeaders: Map<String, String> = emptyMap(),
) {
    /** The URL is a bearer credential for the object until it expires: it never reaches a log line. */
    override fun toString(): String = "UploadUrlResponse(headers=${uploadHeaders.keys})"
}

/** GET /attachments/{attachmentId}/download-url reply: a presigned GET (valid ten minutes). */
@Serializable
internal data class DownloadUrlResponse(
    val downloadUrl: String,
) {
    override fun toString(): String = "DownloadUrlResponse"
}

/** The attachment routes' JSON configuration: unknown reply keys (error envelopes) are ignored. */
internal val AttachmentJsonFormat: Json =
    Json {
        encodeDefaults = false
        ignoreUnknownKeys = true
    }
