package app.msgr.android

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.messaging.BackupRuntime
import app.msgr.core.backup.BackupResult
import app.msgr.core.backup.BackupTier
import app.msgr.core.backup.RecoveryKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

/**
 * The daily backup work (MSGR-9.2-ANDROID AC7) on WorkManager's test executor, against a TLS MockWebServer behind
 * MsgrHttp: turning backups on enqueues unique periodic work "msgr-backup" every 24 h on an unmetered network with the
 * battery not low; turning them off records DELETE /v1/backups, cancels the work and wipes the stored recovery key.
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

    private companion object {
        const val NO_CONTENT = 204
    }
}
