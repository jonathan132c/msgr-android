package app.msgr.core.backup

import app.msgr.core.attachments.BlobTransport
import app.msgr.core.log.Logger
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import kotlinx.serialization.SerializationException
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.UUID

/**
 * The secure-backup client (MSGR-9.2-ANDROID over MSGR-9.1-SERVER's /v1/backups routes), in the house style of
 * BlocksClient and AttachmentUploader: blocking (run it off the main thread and OUTSIDE the protocol lock), never
 * throws — every outcome is a [BackupResult] — and logs event names only, never a key, an id or a URL.
 *
 * Every request is built by [BackupAuth]: no device credential, the signature headers on every route but
 * PUT /backups/auth. The archive and each media object go to presigned URLs through [blobs].
 *
 * - [backUp]: stream the store's archive through gzip and the chunked AEAD into a sealed temp file, refuse a free-tier
 *   one over [FREE_ARCHIVE_MAX_BYTES] BEFORE any request, register the auth key, POST /backups/upload-url, PUT the
 *   sealed object; on the paid tier, then upload each archived attachment once per attachmentId (backup_media).
 * - [restore]: signed GET /backups/info (401/404 = [BackupFailure.WrongKey], the store untouched), download, prove
 *   every chunk opens under archiveKey (else WrongKey, nothing parsed), then stream it line by line into the store's
 *   one import transaction ([BackupArchive.restore]).
 * - [setTier], [info], [delete]: PUT /backups/tier, GET /backups/info, DELETE /backups.
 *
 * Memory (MSGR-11.28-ANDROID): working memory is fixed, whatever the archive's length ([BACKUP_MEMORY_BUDGET_BYTES]):
 * plaintext exists only in fixed-size buffers drawn from the archive's [BackupBuffers], the backup holds one store page
 * of at most [BACKUP_PAGE_ROWS] rows, and the restore one line — never a whole archive, nor a list of its records or
 * rows. Temporary files hold sealed ciphertext only — never plaintext — live in [workDir], and are deleted before
 * returning on every path, a failure or a throw included.
 *
 * Responsiveness (MSGR-11.29-ANDROID): [backUp] reaches the store one short page hold at a time and does gzip,
 * encryption and every transfer outside it, so ordinary message writes run between pages; its `cancelled` token is
 * checked at page and upload boundaries and ends the run as [BackupFailure.Cancelled].
 */
// detekt TooManyFunctions: one client for the seven routes the backup feature calls, each a small typed wrapper.
// LongParameterList: the two transports, the keys and the work dir, plus defaulted seams (clock, logger, archive).
@Suppress("TooManyFunctions", "LongParameterList")
class BackupClient(
    private val http: HttpTransport,
    private val blobs: BlobTransport,
    keys: BackupKeys,
    private val workDir: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val logger: Logger? = null,
    private val archive: BackupArchive = BackupArchive(),
) {
    private val auth = BackupAuth(keys, clock)
    private val archiveKey = keys.archiveKey
    private val media = BackupMediaTransfer(http, auth, blobs, keys, workDir, logger)

    /** The free tier's cap the device enforces: [FREE_ARCHIVE_MAX_BYTES]; a test lowers it to reach it cheaply. */
    internal var freeArchiveCap: Long = FREE_ARCHIVE_MAX_BYTES

    /** PUT /backups/auth: registers this key's auth public key under its backupId (idempotent for the same key). */
    fun register(): BackupResult<Unit> = call(auth.registration()) { BackupResult.Success(Unit) }

    /** PUT /backups/tier {tier}: the tier the server granted. */
    fun setTier(tier: BackupTier): BackupResult<BackupTier> {
        val body = BackupJson.encodeToString(TierRequest.serializer(), TierRequest(tier.wire))
        return call(auth.signed(HttpMethod.PUT, TIER_PATH, body)) { response ->
            val granted = decode(response) { BackupJson.decodeFromString<TierResponse>(it) }
            BackupTier.fromWire(granted?.tier)?.let { BackupResult.Success(it) } ?: BackupFailure.InvalidResponse
        }
    }

    /** GET /backups/info. */
    fun info(): BackupResult<BackupInfo> = when (val result = rawInfo()) {
        is BackupResult.Success -> BackupResult.Success(result.value.first)
        is BackupFailure -> result
    }

    /** DELETE /backups: the stored copy is gone at once; a backup already gone (404) counts as deleted. */
    fun delete(): BackupResult<Unit> {
        val result = call(auth.signed(HttpMethod.DELETE, BACKUPS_PATH)) { BackupResult.Success(Unit) }
        return if (result == BackupFailure.NotFound) BackupResult.Success(Unit) else result
    }

    /**
     * One backup run at [tier]: the archive of [access]'s store, then (paid) each archived attachment [source] holds
     * that backup_media does not list yet. See the class comment for the order.
     *
     * Concurrency (MSGR-11.29-ANDROID): the scan holds [access] for one page at a time and seals outside it, so
     * message writes queued on msgr.db's single writer run between pages; the archive obeys the snapshot boundary
     * documented on [BackupArchive.forEachRecord]. Cancellation: [cancelled] is checked before every page read, before
     * the first request and before each media upload — never inside a store hold — so "promptly" means within one
     * page or one in-flight transfer (an object-store PUT already started finishes; it has no abort). A true answer
     * returns [BackupFailure.Cancelled] with the store released, the temp file deleted and the buffers given back; one
     * observed before the archive is uploaded makes no request at all, so nothing partial is uploaded. The result is
     * terminal for the run, never retried here — the caller's schedule decides when to try again.
     */
    // detekt ReturnCount: each early return is one typed refusal, in the ticket's order. CyclomaticComplexMethod: the
    // cancellation checks add one branch per stage.
    @Suppress("ReturnCount", "CyclomaticComplexMethod")
    fun backUp(
        access: BackupStoreAccess,
        tier: BackupTier,
        source: BackupMediaSource? = null,
        cancelled: () -> Boolean = { false },
    ): BackupResult<BackupReport> {
        val createdAt = clock()
        val file = File(workDir, "backup-${UUID.randomUUID()}")
        val sealedLength =
            try {
                val length =
                    try {
                        workDir.mkdirs()
                        // The store is scanned page by page as the archive is sealed (MSGR-11.28-ANDROID): no list of
                        // its records is built.
                        file.outputStream().use { archive.write(access, createdAt, tier, archiveKey, it, cancelled) }
                    } catch (_: IOException) {
                        logger?.warn(TAG, "backup_archive_unwritable")
                        return BackupFailure.InvalidResponse
                    } catch (_: BackupCancelledException) {
                        logger?.info(TAG, "backup_cancelled")
                        return BackupFailure.Cancelled
                    }
                // The sealed length is known only once it is sealed: refused here, still before any request.
                if (tier == BackupTier.Free && length > freeArchiveCap) return BackupFailure.TooLargeForTier
                if (cancelled()) return BackupFailure.Cancelled.also { logger?.info(TAG, "backup_cancelled") }
                val registered = register()
                if (registered is BackupFailure) return registered
                val uploaded = uploadArchive(SealedObject(length) { file.inputStream() }, tier)
                if (uploaded is BackupFailure) return uploaded
                length
            } finally {
                file.delete()
            }
        if (tier != BackupTier.Paid || source == null) return BackupResult.Success(BackupReport(sealedLength, 0))
        val items: ((BackupArchive.ArchivedMedia) -> Boolean) -> Unit = { emit ->
            archive.forEachMedia(access, cancelled, emit)
        }
        val sent =
            try {
                media.upload(items, access, source, clock, cancelled)
            } catch (_: BackupCancelledException) {
                BackupFailure.Cancelled
            }
        return when (sent) {
            is BackupResult.Success -> BackupResult.Success(BackupReport(sealedLength, sent.value))
            is BackupFailure -> sent.also { if (it == BackupFailure.Cancelled) logger?.info(TAG, "backup_cancelled") }
        }
    }

    /**
     * POST /backups/upload-url then PUT [sealed] to the URL. A free-tier object over [FREE_ARCHIVE_MAX_BYTES] is
     * refused with [BackupFailure.TooLargeForTier] before any request — and before [SealedObject.open] is called.
     */
    // detekt ReturnCount: the tier refusal, the upload-url failure and the URL check each end early.
    @Suppress("ReturnCount")
    fun uploadArchive(
        sealed: SealedObject,
        tier: BackupTier,
    ): BackupResult<Unit> {
        if (tier == BackupTier.Free && sealed.length > freeArchiveCap) return BackupFailure.TooLargeForTier
        val request = ArchiveUploadUrlRequest(sealed.length)
        val body = BackupJson.encodeToString(ArchiveUploadUrlRequest.serializer(), request)
        val slot =
            when (val result = call(auth.signed(HttpMethod.POST, UPLOAD_URL_PATH, body)) { uploadSlot(it) }) {
                is BackupResult.Success -> result.value
                is BackupFailure -> return result
            }
        if (!slot.fits(sealed.length)) return BackupFailure.InvalidResponse
        return put(slot, sealed)
    }

    /**
     * Restores the backup this key opens into [access]'s store, BEFORE the chat list is shown: signed
     * GET /backups/info, download the archive, open it under archiveKey, parse it, and import every row in one
     * transaction. A 401 or 404 is [BackupFailure.WrongKey] and nothing is written; so is an archive that does not
     * open under this key.
     */
    // detekt ReturnCount: each early return is one typed refusal, and every one leaves the store untouched.
    @Suppress("ReturnCount")
    fun restore(access: BackupStoreAccess): BackupResult<RestoreReport> {
        val (info, archiveUrl) =
            when (val result = rawInfo()) {
                is BackupResult.Success -> result.value
                BackupFailure.Unauthorized, BackupFailure.NotFound -> return BackupFailure.WrongKey
                is BackupFailure -> return result
            }
        val url = archiveUrl ?: return BackupFailure.NoArchive
        if (!url.startsWith(HTTPS)) return BackupFailure.InvalidResponse
        val file = File(workDir, "restore-${UUID.randomUUID()}")
        val restored =
            try {
                workDir.mkdirs()
                val status = file.outputStream().use { blobs.get(url, it) }
                if (status !in HTTP_OK) return BackupFailure.Rejected(status)
                val length = file.length()
                // Every chunk of the sealed temp file is proven first, so a corrupt final chunk refuses the archive
                // before one line is parsed; then it is streamed into the store's one import transaction
                // (MSGR-11.28-ANDROID), each row written as it is read, and committed only when every line was.
                if (!archive.authenticate(length, { file.inputStream() }, archiveKey)) return BackupFailure.WrongKey
                archive.restore(length, { file.inputStream() }, archiveKey, access)
            } catch (_: IOException) {
                return BackupFailure.NetworkUnavailable
            } finally {
                file.delete()
            }
        return when (restored) {
            is ArchiveRestore.Imported -> {
                logger?.info(TAG, "backup_restored")
                BackupResult.Success(RestoreReport(restored.conversations, restored.messages, info.tier))
            }
            ArchiveRestore.Unreadable -> BackupFailure.InvalidResponse
            ArchiveRestore.StoreNotEmpty -> BackupFailure.StoreNotEmpty
        }
    }

    /**
     * The paid tier's copy of attachment [attachmentId], opened under its media key into [sink] (not closed): the
     * lazy restore of a backup-sourced attachment on first open.
     */
    // detekt ReturnCount: an id that is not a media id and a failed download-url each end early.
    @Suppress("ReturnCount")
    fun downloadMedia(
        attachmentId: String,
        sink: OutputStream,
    ): BackupResult<Unit> {
        if (!BackupMediaTransfer.isMediaId(attachmentId)) return BackupFailure.InvalidResponse
        val path = "$MEDIA_PATH/$attachmentId/download-url"
        val url =
            when (val result = call(auth.signed(HttpMethod.GET, path)) { downloadUrl(it) }) {
                is BackupResult.Success -> result.value
                is BackupFailure -> return result
            }
        return media.download(url, attachmentId, sink)
    }

    private fun rawInfo(): BackupResult<Pair<BackupInfo, String?>> = call(auth.signed(HttpMethod.GET, INFO_PATH)) {
        val reply = decode(it) { body -> BackupJson.decodeFromString<BackupInfoResponse>(body) }
        val tier = BackupTier.fromWire(reply?.tier)
        if (reply == null || tier == null) {
            BackupFailure.InvalidResponse
        } else {
            val info = BackupInfo(tier, reply.archiveBytes, reply.archiveUpdatedAt, reply.mediaCount)
            BackupResult.Success(info to reply.archiveDownloadUrl)
        }
    }

    private fun put(
        slot: BackupUploadUrlResponse,
        sealed: SealedObject,
    ): BackupResult<Unit> {
        val status =
            try {
                blobs.put(slot.uploadUrl, slot.uploadHeaders, sealed.length, sealed.open)
            } catch (_: IOException) {
                logger?.warn(TAG, "backup_upload_failed")
                return BackupFailure.NetworkUnavailable
            }
        return if (status in HTTP_OK) BackupResult.Success(Unit) else BackupFailure.Rejected(status)
    }

    private fun <T> call(
        request: HttpRequest,
        onSuccess: (HttpResponse) -> BackupResult<T>,
    ): BackupResult<T> = send(http, request, onSuccess)

    /** The routes, the free tier's cap and the statuses. */
    companion object {
        /** The free tier's archive cap: 100 MiB of uploaded object (nonce + ciphertext), msgr-server's own. */
        const val FREE_ARCHIVE_MAX_BYTES = 104_857_600L

        internal const val BACKUPS_PATH = "/backups"
        internal const val UPLOAD_URL_PATH = "/backups/upload-url"
        internal const val MEDIA_PATH = "/backups/media"
        internal const val MEDIA_UPLOAD_URL_PATH = "/backups/media/upload-url"
        internal const val INFO_PATH = "/backups/info"
        internal const val TIER_PATH = "/backups/tier"
        internal const val TAG = "msgr.backup"
        internal const val HTTPS = "https://"
        internal val HTTP_OK = 200..299
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_CONFLICT = 409
        private const val HTTP_TOO_LARGE = 413

        /** Sends [request] over [http] and maps the status; [onSuccess] reads a 2xx. Never throws. */
        internal fun <T> send(
            http: HttpTransport,
            request: HttpRequest,
            onSuccess: (HttpResponse) -> BackupResult<T>,
        ): BackupResult<T> {
            val response =
                try {
                    http.execute(request)
                } catch (_: IOException) {
                    return BackupFailure.NetworkUnavailable
                }
            return when (response.status) {
                in HTTP_OK -> onSuccess(response)
                HTTP_UNAUTHORIZED -> BackupFailure.Unauthorized
                HTTP_FORBIDDEN -> BackupFailure.NotEntitled
                HTTP_NOT_FOUND -> BackupFailure.NotFound
                HTTP_CONFLICT -> BackupFailure.Conflict
                HTTP_TOO_LARGE -> BackupFailure.TooLargeForTier
                else -> BackupFailure.Rejected(response.status)
            }
        }

        /** The reply decoded by [read], or null when it is outside the contract. */
        internal fun <T> decode(
            response: HttpResponse,
            read: (String) -> T,
        ): T? = try {
            read(response.body)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

        /** An upload-url reply as a typed result. */
        internal fun uploadSlot(response: HttpResponse): BackupResult<BackupUploadUrlResponse> {
            val slot = decode(response) { BackupJson.decodeFromString<BackupUploadUrlResponse>(it) }
            return if (slot == null) BackupFailure.InvalidResponse else BackupResult.Success(slot)
        }

        /** A download-url reply's https URL as a typed result. */
        internal fun downloadUrl(response: HttpResponse): BackupResult<String> {
            val reply = decode(response) { BackupJson.decodeFromString<MediaDownloadUrlResponse>(it) }
            val url = reply?.downloadUrl?.takeIf { it.startsWith(HTTPS) }
            return if (url == null) BackupFailure.InvalidResponse else BackupResult.Success(url)
        }
    }
}
