package app.msgr.android

import android.app.Notification
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.ForegroundInfo
import androidx.work.ForegroundUpdater
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.messaging.BackupCatchUp
import app.msgr.android.messaging.BackupNotifier
import app.msgr.android.messaging.BackupRuntime
import app.msgr.android.messaging.BackupWorker
import app.msgr.core.backup.BackupResult
import app.msgr.core.backup.BackupTier
import app.msgr.core.backup.RecoveryKey
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/**
 * The daily backup work (MSGR-9.2-ANDROID AC7) on WorkManager's test executor, against a TLS MockWebServer behind
 * MsgrHttp: turning backups on enqueues unique periodic work "msgr-backup" every 24 h on an unmetered network with the
 * battery not low; turning them off records DELETE /v1/backups, cancels the work and wipes the stored recovery key.
 * MSGR-11.35-ANDROID: the worker asks to run as a dataSync foreground service with generic text, and a refused
 * foreground start still runs the backup, and a run that failed for good holds the foreground catch-up off for the
 * retry window.
 */
@RunWith(AndroidJUnit4::class)
class BackupWorkTest {
    private val server =
        TlsRegistrationServer(
            mapOf(
                "PUT /backups/auth" to MockResponse().setResponseCode(NO_CONTENT),
                "DELETE /backups" to MockResponse().setResponseCode(NO_CONTENT),
            ),
        )

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(SeededCredentialsRule()).around(FreshMsgrDbRule()).around(server)

    private val key = RecoveryKey.fromBytes(ByteArray(RecoveryKey.KEY_BYTES) { (it * 3).toByte() })

    @Before
    fun testWorkManager() {
        val configuration =
            Configuration
                .Builder()
                .setMinimumLoggingLevel(Log.ERROR)
                .setExecutor(SynchronousExecutor())
                .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(targetContext(), configuration)
    }

    private fun workInfo(): WorkInfo? = WorkManager
        .getInstance(targetContext())
        .getWorkInfosForUniqueWork(BackupRuntime.WORK_NAME)
        .get(ASYNC_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .singleOrNull()

    @Test
    fun turningBackupsOnEnqueuesTheDailyUnmeteredBatteryNotLowWork() {
        val result = runBlocking { BackupRuntime.turnOn(targetContext(), key, BackupTier.Free) }

        assertEquals("turnOn", BackupResult.Success(Unit), result)
        val info = checkNotNull(workInfo()) { "no unique work ${BackupRuntime.WORK_NAME}" }
        assertEquals("state", WorkInfo.State.ENQUEUED, info.state)
        val period = checkNotNull(info.periodicityInfo) { "msgr-backup is not periodic" }
        assertEquals("interval", TimeUnit.HOURS.toMillis(24), period.repeatIntervalMillis)
        assertEquals("network", NetworkType.UNMETERED, info.constraints.requiredNetworkType)
        assertTrue("requiresBatteryNotLow", info.constraints.requiresBatteryNotLow())
        val auth = server.recorded.firstOrNull { it.method == "PUT" && it.path == "/v1/backups/auth" }
        assertNotNull("PUT /v1/backups/auth was not sent: ${server.recorded.map { it.path }}", auth)
        assertNull("a backup request carried the device credential", auth?.getHeader("Authorization"))
        assertNotNull("the recovery key was not stored", DeviceCredentialStore.get(targetContext()).recoveryKey())
    }

    @Test
    fun turningBackupsOffDeletesTheStoredCopyCancelsTheWorkAndWipesTheKey() {
        check(runBlocking { BackupRuntime.turnOn(targetContext(), key, BackupTier.Free) } is BackupResult.Success)

        val result = runBlocking { BackupRuntime.turnOff(targetContext()) }

        assertEquals("turnOff", BackupResult.Success(Unit), result)
        val delete = server.recorded.firstOrNull { it.method == "DELETE" && it.path == "/v1/backups" }
        val sent = server.recorded.map { "${it.method} ${it.path}" }
        assertNotNull("DELETE /v1/backups was not recorded: $sent", delete)
        assertNotNull("DELETE /v1/backups was not signed", delete?.getHeader("X-Backup-Signature"))
        assertEquals("work state after off", WorkInfo.State.CANCELLED, workInfo()?.state)
        assertNull("the recovery key survived turning off", DeviceCredentialStore.get(targetContext()).recoveryKey())
    }

    @Test
    fun aPaidRestoreTurnsBackupsOnSoTurningOffDeletesTheBackupAndWipesTheRestoredKey() {
        runBlocking { BackupRuntime.adoptRestored(targetContext(), key, BackupTier.Paid) }

        assertNotNull("the restored key was not kept", DeviceCredentialStore.get(targetContext()).recoveryKey())
        val tier = runBlocking { MsgrDb.get(targetContext()).privacy.privacy.first().backupTier }
        assertEquals("tier after a paid restore", BackupTier.Paid.wire, tier)
        assertEquals("work state after a paid restore", WorkInfo.State.ENQUEUED, workInfo()?.state)

        val result = runBlocking { BackupRuntime.turnOff(targetContext()) }

        assertEquals("turnOff", BackupResult.Success(Unit), result)
        val sent = server.recorded.map { "${it.method} ${it.path}" }
        assertTrue("DELETE /v1/backups was not recorded: $sent", "DELETE /v1/backups" in sent)
        assertNull("the restored key survived turning off", DeviceCredentialStore.get(targetContext()).recoveryKey())
        val after = runBlocking { MsgrDb.get(targetContext()).privacy.privacy.first().backupTier }
        assertNull("tier after turning off: $after", after)
    }

    @Test
    fun aFreeRestoreKeepsNoKeyAndLeavesBackupsOff() {
        runBlocking { BackupRuntime.adoptRestored(targetContext(), key, BackupTier.Free) }

        assertNull("a free restore kept the key", DeviceCredentialStore.get(targetContext()).recoveryKey())
        val tier = runBlocking { MsgrDb.get(targetContext()).privacy.privacy.first().backupTier }
        assertNull("tier after a free restore: $tier", tier)
        assertNull("work after a free restore: ${workInfo()?.state}", workInfo())
    }

    @Test
    fun withBackupsOffTheWorkerAsksForNoForegroundServiceAndPostsNothing() {
        val updater = RecordingForegroundUpdater(refusal = null)

        val result = runBlocking { backupWorker(updater).doWork() }

        assertEquals("doWork with backups off", ListenableWorker.Result.success(), result)
        assertEquals("foreground requests with backups off: ${updater.requested}", 0, updater.requested.size)
    }

    @Test
    fun theDailyBackupRunsAsAGenericDataSyncForegroundService() {
        check(runBlocking { BackupRuntime.turnOn(targetContext(), key, BackupTier.Free) } is BackupResult.Success)
        val updater = RecordingForegroundUpdater(refusal = null)
        val worker = backupWorker(updater)

        // The run's own outcome against this server is not under test here; the foreground request is.
        runBlocking { worker.doWork() }

        val info = checkNotNull(updater.requested.singleOrNull()) { "foreground requests: ${updater.requested}" }
        val expectedType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) DATA_SYNC_TYPE else 0
        assertEquals("foreground service type", expectedType, info.foregroundServiceType)
        assertEquals("notification id", BackupNotifier.NOTIFICATION_ID, info.notificationId)
        val notification = info.notification
        assertEquals("channel", BackupNotifier.CHANNEL_ID, notification.channelId)
        val title = notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        assertEquals("title", targetContext().getString(R.string.notification_generic_title), title)
        assertEquals("text", targetContext().getString(R.string.notification_backing_up), text)
        assertEquals("getForegroundInfo", info.notificationId, runBlocking { worker.getForegroundInfo() }.notificationId)
    }

    @Test
    fun aRefusedForegroundStartStillRunsTheBackupWindowed() {
        check(runBlocking { BackupRuntime.turnOn(targetContext(), key, BackupTier.Free) } is BackupResult.Success)
        val authBefore = authRegistrations()
        val updater = RecordingForegroundUpdater(refusal = IllegalStateException("background start not allowed"))

        runBlocking { backupWorker(updater).doWork() }

        assertEquals("foreground requests", 1, updater.requested.size)
        // backUp registers the auth key after the scan: a second PUT /v1/backups/auth means the backup itself ran.
        val sent = server.recorded.map { "${it.method} ${it.path}" }
        assertTrue("the backup did not run after a refused foreground start: $sent", authRegistrations() > authBefore)
    }

    @Test
    fun anOverdueBackupEnqueuesAForegroundCatchUpRun() {
        check(runBlocking { BackupRuntime.turnOn(targetContext(), key, BackupTier.Free) } is BackupResult.Success)

        val enqueued = runBlocking { BackupCatchUp.catchUpIfOverdue(targetContext(), System.currentTimeMillis()) }

        assertTrue("an overdue backup enqueued no catch-up", enqueued)
        val info = checkNotNull(catchUpInfo()) { "no unique work ${BackupRuntime.CATCH_UP_WORK_NAME}" }
        assertNull("the catch-up is periodic", info.periodicityInfo)
        assertEquals("network", NetworkType.UNMETERED, info.constraints.requiredNetworkType)
        assertTrue("requiresBatteryNotLow", info.constraints.requiresBatteryNotLow())

        check(runBlocking { BackupRuntime.turnOff(targetContext()) } is BackupResult.Success)
        assertEquals("catch-up state after off", WorkInfo.State.CANCELLED, catchUpInfo()?.state)
    }

    @Test
    fun aRecentBackupOrBackupsOffEnqueueNoCatchUp() {
        val off = runBlocking { BackupCatchUp.catchUpIfOverdue(targetContext(), System.currentTimeMillis()) }
        assertFalse("backups off enqueued a catch-up", off)

        check(runBlocking { BackupRuntime.turnOn(targetContext(), key, BackupTier.Free) } is BackupResult.Success)
        val now = System.currentTimeMillis()
        runBlocking { MsgrDb.get(targetContext()).privacy.setLastBackupAt(now) }
        val recent = runBlocking { BackupCatchUp.catchUpIfOverdue(targetContext(), now + TimeUnit.HOURS.toMillis(1)) }

        assertFalse("a backup an hour old enqueued a catch-up", recent)
        assertNull("catch-up work: ${catchUpInfo()?.state}", catchUpInfo())
    }

    @Test
    fun aFailedBackupIsNotRetriedOnEveryForegroundWithinTheRetryWindow() {
        check(runBlocking { BackupRuntime.turnOn(targetContext(), key, BackupTier.Free) } is BackupResult.Success)
        // The server has no upload-url route: the run builds and seals the archive, then fails terminally (404).
        val failed = runBlocking { backupWorker(RecordingForegroundUpdater(refusal = null)).doWork() }
        check(failed == ListenableWorker.Result.failure()) { "the backup run did not fail: $failed" }
        val hourLater = System.currentTimeMillis() + TimeUnit.HOURS.toMillis(1)

        val again = runBlocking { BackupCatchUp.catchUpIfOverdue(targetContext(), hourLater) }

        assertFalse("a foreground an hour after a failed backup enqueued another full run", again)
        assertNull("catch-up work after a failed backup: ${catchUpInfo()?.state}", catchUpInfo())

        val dayLater = hourLater + TimeUnit.HOURS.toMillis(24)
        val later = runBlocking { BackupCatchUp.catchUpIfOverdue(targetContext(), dayLater) }
        assertTrue("a backup still overdue past the retry window enqueued no catch-up", later)
    }

    private fun authRegistrations(): Int = server.recorded.count { it.method == "PUT" && it.path == "/v1/backups/auth" }

    private fun catchUpInfo(): WorkInfo? = WorkManager
        .getInstance(targetContext())
        .getWorkInfosForUniqueWork(BackupRuntime.CATCH_UP_WORK_NAME)
        .get(ASYNC_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .singleOrNull()

    private fun backupWorker(updater: ForegroundUpdater): BackupWorker = TestListenableWorkerBuilder
        .from(targetContext(), BackupWorker::class.java)
        .setForegroundUpdater(updater)
        .build()

    /** Records each foreground request; completes it, or fails it with [refusal] as a refused start does. */
    private class RecordingForegroundUpdater(
        private val refusal: Exception?,
    ) : ForegroundUpdater {
        val requested = CopyOnWriteArrayList<ForegroundInfo>()

        override fun setForegroundAsync(
            context: Context,
            id: UUID,
            foregroundInfo: ForegroundInfo,
        ): ListenableFuture<Void> {
            requested += foregroundInfo
            return DoneFuture(refusal)
        }
    }

    /** An already-completed future: WorkManager's await reads it without a listener. */
    private class DoneFuture(
        private val failure: Exception?,
    ) : ListenableFuture<Void> {
        override fun addListener(
            listener: Runnable,
            executor: Executor,
        ) = executor.execute(listener)

        override fun cancel(mayInterruptIfRunning: Boolean): Boolean = false

        override fun isCancelled(): Boolean = false

        override fun isDone(): Boolean = true

        override fun get(): Void? {
            if (failure != null) throw ExecutionException(failure)
            return null
        }

        override fun get(
            timeout: Long,
            unit: TimeUnit,
        ): Void? = get()
    }

    private companion object {
        const val NO_CONTENT = 204

        /** ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, a constant here so API 26-28 devices can still run the test. */
        const val DATA_SYNC_TYPE = 1
    }
}
