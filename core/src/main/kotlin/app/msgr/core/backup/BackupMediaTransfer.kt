package app.msgr.core.backup

import app.msgr.core.attachments.AttachmentCipher
import app.msgr.core.attachments.BlobTransport
import app.msgr.core.log.Logger
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpTransport
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/**
 * The paid tier's media copies (MSGR-9.2-ANDROID): each archived attachment's plaintext re-encrypted with the
 * chunked AEAD under its media key ([BackupKeys.mediaKey]) and uploaded ONCE per attachmentId — backup_media
 * (migration 0011) records each upload, so a second run makes no request for it; and the lazy download of one on first
 * open. The object is the media key's sealed object ([SealedObjects]); its mediaId is the attachmentId.
 */
// detekt LongParameterList: BackupClient's own transports, signer, keys and work dir, plus the defaulted cipher seam.
@Suppress("LongParameterList")
internal class BackupMediaTransfer(
    private val http: HttpTransport,
    private val auth: BackupAuth,
    private val blobs: BlobTransport,
    private val keys: BackupKeys,
    private val workDir: File,
    private val logger: Logger?,
    private val cipher: AttachmentCipher = AttachmentCipher(),
) {
    /**
     * Uploads every one of [items] that backup_media does not list and [source] holds, recording each as it lands;
     * returns how many were uploaded. A missing local source does not mark its id, so a later available duplicate
     * may supply it. Successful uploads are deduplicated persistently, without an archive-sized seen set.
     * Stops at the first failure (what landed stays recorded; the rest go next run), and before the next item once
     * [cancelled] answers true ([BackupFailure.Cancelled], MSGR-11.29-ANDROID): an upload already started finishes and
     * is recorded, none starts after the check, and each item's sealed temp file is deleted on every path.
     */
    fun upload(
        items: ((BackupArchive.ArchivedMedia) -> Boolean) -> Unit,
        access: BackupStoreAccess,
        source: BackupMediaSource,
        clock: () -> Long,
        cancelled: () -> Boolean = { false },
    ): BackupResult<Int> {
        var uploaded = 0
        var failure: BackupFailure? = null
        items { item ->
            if (cancelled()) {
                failure = BackupFailure.Cancelled
            } else {
                val id = item.pointer.attachmentId
                val pending = isMediaId(id) && !access.withStore { it.isMediaBackedUp(id) }
                val input = if (pending) source.open(item.messageId, item.index) else null
                val result = input?.use { uploadOne(id, it) }
                if (result is BackupFailure) failure = result
                if (result is BackupResult.Success && result.value) {
                    access.withStore { it.markMediaBackedUp(id, clock()) }
                    uploaded++
                }
            }
            failure == null
        }
        // The scan may also stop at a page boundary on its own check (it throws, which BackupClient maps).
        return failure ?: BackupResult.Success(uploaded)
    }

    /** Downloads the media object at [url] and opens it under [attachmentId]'s media key into [sink]. */
    fun download(
        url: String,
        attachmentId: String,
        sink: OutputStream,
    ): BackupResult<Unit> {
        val file = File(workDir, "media-${UUID.randomUUID()}")
        return try {
            workDir.mkdirs()
            val status = file.outputStream().use { blobs.get(url, it) }
            when {
                status !in BackupClient.HTTP_OK -> BackupFailure.Rejected(status)
                SealedObjects.open(cipher, file.length(), { file.inputStream() }, keys.mediaKey(attachmentId), sink) ->
                    BackupResult.Success(Unit)
                else -> BackupFailure.InvalidResponse
            }
        } catch (_: IOException) {
            BackupFailure.NetworkUnavailable
        } finally {
            file.delete()
        }
    }

    /** Uploads [plaintext]'s media copy: true once stored, false when the local copy could not be read (skipped). */
    // detekt ReturnCount: an unreadable copy, the upload-url failure and a mis-shaped slot each end early.
    @Suppress("ReturnCount")
    private fun uploadOne(
        id: String,
        plaintext: InputStream,
    ): BackupResult<Boolean> {
        val file = File(workDir, "media-${UUID.randomUUID()}")
        try {
            val length =
                try {
                    workDir.mkdirs()
                    file.outputStream().use { out ->
                        SealedObjects.seal(cipher, plaintext, keys.mediaKey(id), AttachmentCipher.newNonce(), out)
                    }
                } catch (_: IOException) {
                    logger?.warn(BackupClient.TAG, "backup_media_unreadable")
                    return BackupResult.Success(false)
                }
            val body = BackupJson.encodeToString(MediaUploadUrlRequest.serializer(), MediaUploadUrlRequest(id, length))
            val request = auth.signed(HttpMethod.POST, BackupClient.MEDIA_UPLOAD_URL_PATH, body)
            val slot =
                when (val result = BackupClient.send(http, request) { BackupClient.uploadSlot(it) }) {
                    is BackupResult.Success -> result.value
                    is BackupFailure -> return result
                }
            if (!slot.fits(length)) return BackupFailure.InvalidResponse
            val status =
                try {
                    blobs.put(slot.uploadUrl, slot.uploadHeaders, length) { file.inputStream() }
                } catch (_: IOException) {
                    return BackupFailure.NetworkUnavailable
                }
            return if (status in BackupClient.HTTP_OK) BackupResult.Success(true) else BackupFailure.Rejected(status)
        } finally {
            file.delete()
        }
    }

    /** The mediaId rule MSGR-9.1-SERVER enforces. */
    companion object {
        private val MEDIA_ID = Regex("[A-Za-z0-9_-]{1,64}")

        /** True when [id] can name a media object: url-safe, at most 64 characters. */
        fun isMediaId(id: String): Boolean = MEDIA_ID.matches(id)
    }
}
