package app.msgr.core.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// The secure-backup wire models (MSGR-9.2-ANDROID), each the body or reply of one MSGR-9.1-SERVER route in
// msgr-server src/backups/routes.ts; contracts/msgr-9-2-android.yaml publishes them. None prints a URL: a presigned
// URL is a bearer credential for its object until it expires.

/** POST /backups/upload-url: the sealed archive's length in bytes (nonce included). */
@Serializable
internal data class ArchiveUploadUrlRequest(
    val contentLength: Long,
)

/** POST /backups/media/upload-url: one attachment's media object, named by its attachmentId. */
@Serializable
internal data class MediaUploadUrlRequest(
    val mediaId: String,
    val contentLength: Long,
)

/** Both upload-url replies: a presigned PUT URL and the headers it must be sent with (`content-length`). */
@Serializable
internal data class BackupUploadUrlResponse(
    val uploadUrl: String,
    val uploadHeaders: Map<String, String> = emptyMap(),
) {
    /** An https upload URL whose content-length, when the server names one, is [length]. */
    fun fits(length: Long): Boolean {
        val declared = uploadHeaders.entries.firstOrNull { it.key.equals("content-length", ignoreCase = true) }?.value
        return uploadUrl.startsWith("https://") && (declared == null || declared == length.toString())
    }

    override fun toString(): String = "BackupUploadUrlResponse"
}

/** GET /backups/media/{mediaId}/download-url reply. */
@Serializable
internal data class MediaDownloadUrlResponse(
    val downloadUrl: String,
) {
    override fun toString(): String = "MediaDownloadUrlResponse"
}

/** GET /backups/info reply; the archive fields are absent until an archive was uploaded. */
@Serializable
internal data class BackupInfoResponse(
    val tier: String,
    val createdAt: String,
    val lastUsedAt: String,
    val archiveBytes: Long? = null,
    val archiveUpdatedAt: String? = null,
    val archiveDownloadUrl: String? = null,
    val mediaCount: Long = 0,
    val mediaBytes: Long = 0,
) {
    override fun toString(): String = "BackupInfoResponse(tier=$tier, archiveBytes=$archiveBytes)"
}

/** PUT /backups/tier: the tier asked for (the P2 server grants it through a stub subscription provider). */
@Serializable
internal data class TierRequest(
    val tier: String,
)

/** PUT /backups/tier reply: the tier granted. */
@Serializable
internal data class TierResponse(
    val tier: String,
)

/** The backup routes' JSON: unknown keys ignored, like the rest of the wire models. */
internal val BackupJson = Json { ignoreUnknownKeys = true }
