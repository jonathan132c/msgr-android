package app.msgr.core.backup

import app.msgr.core.messaging.MessageStore
import java.io.InputStream

/** Outcome of a backup call: [Success] or a [BackupFailure] carrying no key, no id and no URL. */
sealed interface BackupResult<out T> {
    /** The call did what it says. */
    data class Success<out T>(
        val value: T,
    ) : BackupResult<T> {
        override fun toString(): String = "Success"
    }
}

/** A failed backup call. */
sealed interface BackupFailure : BackupResult<Nothing> {
    /** No HTTP response arrived (offline, DNS, TLS). */
    data object NetworkUnavailable : BackupFailure

    /** The free tier's archive would be over 100 MiB: refused on the device before any request. */
    data object TooLargeForTier : BackupFailure

    /**
     * Restore only: the key opens no backup — the server answered the signed GET /backups/info with 401 (bad
     * signature) or 404 (no backup under the backupId this key derives), or the archive did not open under it.
     */
    data object WrongKey : BackupFailure

    /** Restore only: the backup exists but holds no archive yet. */
    data object NoArchive : BackupFailure

    /** Restore only: the store already holds conversations or messages, so nothing was imported. */
    data object StoreNotEmpty : BackupFailure

    /** 401 on a signed route: the signature or its timestamp was refused (a clock more than 5 minutes off). */
    data object Unauthorized : BackupFailure

    /** 404: no live backup under this backupId (deleted, or past the server's 180-day expiry). */
    data object NotFound : BackupFailure

    /** PUT /backups/auth 409: the backupId is registered under another public key. */
    data object Conflict : BackupFailure

    /** 403: the paid tier is needed (media), or the subscription provider granted no such tier. */
    data object NotEntitled : BackupFailure

    /**
     * Backup only (MSGR-11.29-ANDROID): the run's `cancelled` check answered true at a page or upload boundary. The
     * store was released, the sealed temp file deleted and the buffers given back; no request was made after the
     * check fired, so no partial archive was uploaded. A later run starts over.
     */
    data object Cancelled : BackupFailure

    /** A reply outside the wire contract (not JSON, a non-https URL, an archive that does not parse). */
    data object InvalidResponse : BackupFailure

    /** Any other status. */
    data class Rejected(
        val status: Int,
    ) : BackupFailure
}

/** What GET /backups/info says, minus the archive's download URL (which only the restore uses). */
data class BackupInfo(
    val tier: BackupTier,
    val archiveBytes: Long?,
    val archiveUpdatedAt: String?,
    val mediaCount: Long,
)

/** What one [BackupClient.backUp] run did: the uploaded archive's size and how many media copies it uploaded. */
data class BackupReport(
    val archiveBytes: Long,
    val mediaUploaded: Int,
)

/** What a [BackupClient.restore] imported, and the backup's [tier] (paid: its media copies can be downloaded). */
data class RestoreReport(
    val conversations: Int,
    val messages: Int,
    val tier: BackupTier = BackupTier.Free,
)

/** A sealed object to upload: [length] bytes that [open] reads from the start (each call a fresh stream). */
class SealedObject(
    val length: Long,
    val open: () -> InputStream,
)

/**
 * How the backup code reaches the message store: :app runs each block on msgr.db's single writer (MsgrDb.withStore),
 * a test runs it inline. Network work never happens inside a block, nor do gzip and encryption; a backup scan's block
 * reads one page of at most [BACKUP_PAGE_ROWS] rows and returns an immutable copy (MSGR-11.29-ANDROID).
 */
interface BackupStoreAccess {
    /** Runs [block] against the store and returns its result. */
    fun <T> withStore(block: (MessageStore) -> T): T
}

/**
 * Where an attachment's plaintext is on this device (the paid tier re-encrypts it under its media key): :app reads
 * the EncryptedFile of attachment [index] of message [messageId]; null when this device has no copy.
 */
fun interface BackupMediaSource {
    /** A fresh stream over the plaintext, or null. The caller closes it. */
    fun open(
        messageId: String,
        index: Int,
    ): InputStream?
}
