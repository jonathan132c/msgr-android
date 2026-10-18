package app.msgr.android.messaging

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import app.msgr.android.attachments.EncryptedAttachmentStore
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.log.MsgrLogger
import app.msgr.android.net.MsgrBlobs
import app.msgr.android.net.MsgrHttp
import app.msgr.core.attachments.BlobTransport
import app.msgr.core.backup.BackupClient
import app.msgr.core.backup.BackupFailure
import app.msgr.core.backup.BackupMediaSource
import app.msgr.core.backup.BackupReport
import app.msgr.core.backup.BackupResult
import app.msgr.core.backup.BackupStoreAccess
import app.msgr.core.backup.BackupTier
import app.msgr.core.backup.RecoveryKey
import app.msgr.core.backup.RestoreReport
import app.msgr.core.messaging.MessageStore
import app.msgr.core.registration.HttpTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The secure-backup runtime (MSGR-9.2-ANDROID), in the AttachmentRuntime pattern: :core's [BackupClient] over the
 * app's one HTTP client ([MsgrHttp]) and object-store leg ([MsgrBlobs]), every store call hopped onto msgr.db's
 * single writer ([MsgrDb.dispatcher]), every transfer OFF it and off the protocol lock, on IO.
 *
 * - [turnOn]: keeps the recovery key in msgr.device (DeviceCredentialStore, so the daily job can sign), registers its
 *   auth key, asks for the paid tier when chosen, records the tier, and enqueues the daily work.
 * - [turnOff]: DELETE /backups, then cancels the work, wipes the stored key and forgets uploaded media.
 * - [runOnce]: one backup (the daily [BackupWorker]); records last_backup_at for the Privacy row.
 * - [BackupCatchUp]: an overdue backup gets a one-time catch-up run enqueued while the app is visible, where its
 *   foreground grant is allowed (MSGR-11.35-ANDROID).
 * - [restore]: on a fresh install, BEFORE the chat list is shown; a paid restore turns backups on under the restored
 *   key ([adoptRestored]), so the only key ever on the device is one [turnOff] can DELETE and wipe.
 *
 * [http] and [blobs] are test seams; production uses the app's one client.
 */
object BackupRuntime {
    /** The unique periodic work name. */
    const val WORK_NAME = "msgr-backup"

    /** The work's period: once a day. */
    const val PERIOD_HOURS = 24L

    private const val TAG = "msgr.backup"
    private const val WORK_DIR = "backup"

    /**
     * Work that must outlive the screen that started it — the copied key's 60 s clipboard clear — on the main
     * thread (ClipboardManager wants it), never cancelled by navigation.
     */
    // detekt InjectDispatcher: this IS the process-level scope; callers hand it work, they do not pick a dispatcher.
    @Suppress("InjectDispatcher")
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @Volatile
    internal var http: HttpTransport = MsgrHttp

    @Volatile
    internal var blobs: BlobTransport = MsgrBlobs()

    /** The unique one-time catch-up work name (MSGR-11.35-ANDROID, [BackupCatchUp]); [turnOff] cancels it too. */
    const val CATCH_UP_WORK_NAME = "msgr-backup-catch-up"

    /** Every backup run's constraints: an unmetered network and the battery not low. */
    internal val constraints: Constraints =
        Constraints
            .Builder()
            .setRequiredNetworkType(NetworkType.UNMETERED)
            .setRequiresBatteryNotLow(true)
            .build()

    /** The daily request: every 24 h, only on an unmetered network with the battery not low. */
    fun dailyRequest(): PeriodicWorkRequest = PeriodicWorkRequestBuilder<BackupWorker>(PERIOD_HOURS, TimeUnit.HOURS)
        .setConstraints(constraints)
        .build()

    /**
     * Turns backups on at [tier] under [key]: register the auth key (and PUT /backups/tier for paid), store the key,
     * record the tier, enqueue the daily work. Nothing is recorded when the server refused.
     */
    // detekt InjectDispatcher: the registration requests and the Keystore-backed write belong on IO.
    @Suppress("InjectDispatcher")
    suspend fun turnOn(
        context: Context,
        key: RecoveryKey,
        tier: BackupTier,
    ): BackupResult<Unit> {
        val app = context.applicationContext
        val result =
            withContext(Dispatchers.IO) {
                val client = client(app, key)
                when (val registered = client.register()) {
                    is BackupFailure -> registered
                    is BackupResult.Success ->
                        if (tier == BackupTier.Paid) client.setTier(tier).toUnit() else BackupResult.Success(Unit)
                }
            }
        if (result is BackupFailure) {
            MsgrLogger.warn(TAG, "backup_turn_on_failed")
            return result
        }
        check(recordOn(app, key, tier)) { "the recovery key was not stored" }
        return result
    }

    /**
     * Records backups as on at [tier] under [key]: the key in msgr.device, the tier in msgr.db, the daily work
     * enqueued — so [turnOff] (DELETE, cancel, wipe) owns the key from here on. False, recording nothing else, when
     * the key could not be stored.
     */
    // detekt InjectDispatcher: the Keystore-backed write belongs on IO.
    @Suppress("InjectDispatcher")
    private suspend fun recordOn(
        app: Context,
        key: RecoveryKey,
        tier: BackupTier,
    ): Boolean {
        val saved = withContext(Dispatchers.IO) { DeviceCredentialStore.get(app).saveRecoveryKey(key.bytes()) }
        if (!saved) return false
        withContext(MsgrDb.dispatcher) { MsgrDb.get(app).privacy }.setBackupTier(tier.wire)
        WorkManager
            .getInstance(app)
            .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, dailyRequest())
        return true
    }

    /**
     * Turns backups off: DELETE /backups first (the stored copy is gone at once); only then is the daily work
     * cancelled, the stored recovery key wiped, uploaded media forgotten and the tier cleared. A failed DELETE changes
     * nothing, so the user can try again.
     */
    // detekt InjectDispatcher: the DELETE and the Keystore-backed wipe belong on IO.
    @Suppress("InjectDispatcher")
    suspend fun turnOff(context: Context): BackupResult<Unit> {
        val app = context.applicationContext
        val credentials = DeviceCredentialStore.get(app)
        val stored = withContext(Dispatchers.IO) { credentials.recoveryKey() }
        val deleted =
            if (stored == null) {
                BackupResult.Success(Unit)
            } else {
                withContext(Dispatchers.IO) { client(app, RecoveryKey.fromBytes(stored)).delete() }
            }
        if (deleted is BackupFailure) {
            MsgrLogger.warn(TAG, "backup_delete_failed")
            return deleted
        }
        WorkManager.getInstance(app).cancelUniqueWork(WORK_NAME)
        WorkManager.getInstance(app).cancelUniqueWork(CATCH_UP_WORK_NAME)
        withContext(Dispatchers.IO) { credentials.wipeRecoveryKey() }
        val db = withContext(MsgrDb.dispatcher) { MsgrDb.get(app).also { it.messages.clearMediaBackups() } }
        db.privacy.setBackupTier(null)
        return deleted
    }

    /**
     * One backup with the stored key at the stored tier, then last_backup_at; nothing to do while backups are off. A
     * failure that is not retried ([BackupSchedule.isRetried]) records last_backup_attempt_at instead, which holds the
     * foreground catch-up off for [BackupSchedule.RETRY_HOURS] (MSGR-11.35-ANDROID).
     *
     * The scan takes msgr.db's single writer one page at a time ([DbAccess]: one short runBlocking hop per page), and
     * gzip, encryption and uploads run on IO outside it, so message inserts and receipts proceed during a large
     * backup (MSGR-11.29-ANDROID). Cancelling the calling coroutine (WorkManager stopping [BackupWorker]) is observed
     * at the next page or upload boundary: the run releases the store, deletes its temp file and ends as
     * [BackupFailure.Cancelled] without uploading anything partial. Nothing is checkpointed, so [BackupWorker] runs
     * this under a dataSync foreground grant when the system allows one (MSGR-11.35-ANDROID): a backup longer than
     * JobScheduler's execution window then finishes instead of being cut off on every attempt, while a stop for lost
     * constraints or [turnOff] still cancels it at the next boundary.
     */
    // detekt InjectDispatcher: the archive build hops onto msgr.db's writer; the uploads run on IO. ReturnCount: no
    // stored key and no stored tier each mean backups are off.
    @Suppress("InjectDispatcher", "ReturnCount")
    suspend fun runOnce(context: Context): BackupResult<BackupReport>? {
        val app = context.applicationContext
        val stored = withContext(Dispatchers.IO) { DeviceCredentialStore.get(app).recoveryKey() } ?: return null
        val db = withContext(MsgrDb.dispatcher) { MsgrDb.get(app) }
        val tier = BackupTier.fromWire(db.privacy.privacy.first().backupTier) ?: return null
        val attachments = EncryptedAttachmentStore(app)
        val source =
            BackupMediaSource { messageId, index ->
                if (attachments.exists(messageId, index)) attachments.openPlaintext(messageId, index) else null
            }
        // The caller's Job, read before the blocking hop: :core's scan polls it between pages.
        val job = currentCoroutineContext()[Job]
        val result =
            withContext(Dispatchers.IO) {
                client(app, RecoveryKey.fromBytes(stored))
                    .backUp(DbAccess(app), tier, source, cancelled = { job?.isActive == false })
            }
        if (result is BackupResult.Success) {
            db.privacy.setLastBackupAt(System.currentTimeMillis())
            MsgrLogger.info(TAG, "backup_done")
        } else {
            // A failure WorkManager does not retry (MSGR-11.35-ANDROID): the catch-up waits out its retry window.
            if (!BackupSchedule.isRetried(result)) db.privacy.setLastBackupAttemptAt(System.currentTimeMillis())
            MsgrLogger.warn(TAG, "backup_failed")
        }
        return result
    }

    /**
     * Restores the backup [key] opens into msgr.db (opened first, MsgrDb.warm) in one transaction, before the chat
     * list is composed. A wrong key is [BackupFailure.WrongKey] and msgr.db is untouched.
     */
    // detekt InjectDispatcher: the download and decryption run on IO; the import hops onto msgr.db's writer.
    @Suppress("InjectDispatcher")
    suspend fun restore(
        context: Context,
        key: RecoveryKey,
    ): BackupResult<RestoreReport> {
        val app = context.applicationContext
        MsgrDb.warm(app)
        val result = withContext(Dispatchers.IO) { client(app, key).restore(DbAccess(app)) }
        MsgrLogger.info(TAG, if (result is BackupResult.Success) "restore_done" else "restore_failed")
        if (result is BackupResult.Success) adoptRestored(app, key, result.value.tier)
        return result
    }

    /**
     * After a successful restore of a [tier] backup under [key]. A paid backup's media copies open lazily
     * ([restoreMedia]), signed with this key, so the key must stay on the device — and a key on the device is only
     * ever held while backups are on: the paid tier is recorded and the daily work enqueued, so the Privacy row reads
     * "On", BackupsRoute opens on its On step, and [turnOff] DELETEs the backup and wipes the key. A free backup
     * keeps nothing on the device and leaves backups off.
     */
    internal suspend fun adoptRestored(
        context: Context,
        key: RecoveryKey,
        tier: BackupTier,
    ) {
        if (tier != BackupTier.Paid) return
        if (!recordOn(context.applicationContext, key, tier)) MsgrLogger.warn(TAG, "restore_key_not_kept")
    }

    /**
     * Opens attachment [index] of [messageId] (attachment [attachmentId]) from the paid tier's media copy into
     * [store] — the lazy, first-open restore of an attachment the relay no longer holds. False, storing nothing, when
     * no recovery key is on the device or the copy does not open. Blocking: call it off the main thread.
     */
    fun restoreMedia(
        context: Context,
        messageId: String,
        index: Int,
        attachmentId: String,
        store: EncryptedAttachmentStore,
    ): Boolean {
        val app = context.applicationContext
        val stored = DeviceCredentialStore.get(app).recoveryKey() ?: return false
        val client = client(app, RecoveryKey.fromBytes(stored))
        val result = store.open(messageId, index).use { client.downloadMedia(attachmentId, it) }
        if (result !is BackupResult.Success) {
            store.delete(messageId, index)
            MsgrLogger.warn(TAG, "backup_media_restore_failed")
        }
        return result is BackupResult.Success
    }

    private fun client(
        app: Context,
        key: RecoveryKey,
    ): BackupClient = BackupClient(http, blobs, key.derive(), File(app.noBackupFilesDir, WORK_DIR), logger = MsgrLogger)

    private fun <T> BackupResult<T>.toUnit(): BackupResult<Unit> = when (this) {
        is BackupResult.Success -> BackupResult.Success(Unit)
        is BackupFailure -> this
    }

    /**
     * msgr.db's MessageStore, each block run on its single writer — blocking, so called only from IO. A backup scan's
     * block is one page (MSGR-11.29-ANDROID), so queued message writes interleave between hops.
     */
    private class DbAccess(
        private val app: Context,
    ) : BackupStoreAccess {
        override fun <T> withStore(block: (MessageStore) -> T): T = runBlocking(MsgrDb.dispatcher) {
            block(MsgrDb.get(app).messages)
        }
    }
}
