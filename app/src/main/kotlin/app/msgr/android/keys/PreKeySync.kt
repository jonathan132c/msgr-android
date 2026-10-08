package app.msgr.android.keys

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.log.MsgrLogger
import app.msgr.android.net.MsgrHttp
import app.msgr.core.keys.PreKeyManager
import app.msgr.core.keys.PreKeyUploadResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Runs :core's [PreKeyManager] for this device (MSGR-3.4-ANDROID): on every process foreground ([foregroundObserver])
 * and right after registration (MsgrNavHost, once msgr.db holds the identity). [PreKeyManager.refresh] performs the
 * pending initial upload until key_meta initial_upload_done is set, so retry-on-next-foreground needs nothing here.
 *
 * Does nothing until a device credential exists: the upload is authenticated, and before registration there is no
 * identity to publish. Runs inside [MsgrDb.withStore], so it is serialized with every other store access.
 */
object PreKeySync {
    private const val TAG = "msgr.keys"

    // Every run hops onto the single-writer store dispatcher anyway; SupervisorJob keeps one failure from
    // cancelling later foreground runs.
    private val scope = CoroutineScope(SupervisorJob() + MsgrDb.dispatcher)

    /** Runs [sync] in the background each time the whole app comes to the foreground (ProcessLifecycleOwner). */
    fun foregroundObserver(context: Context): DefaultLifecycleObserver {
        val app = context.applicationContext
        return object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                scope.launch { sync(app) }
            }
        }
    }

    /**
     * One initial-upload-or-refresh for this device, or nothing when it is not registered. Never throws (other than
     * cancellation): failures are logged as event names and retried by the next trigger.
     */
    suspend fun sync(context: Context) {
        try {
            val result = withContext(MsgrDb.dispatcher) { refreshIfRegistered(context) }
            result?.let(::eventFor)?.let { MsgrLogger.warn(TAG, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (
            // detekt TooGenericExceptionCaught: any failure (SQLCipher, Keystore, libsignal) is reported the same way
            // and retried on the next foreground; it must never crash the app from a background trigger.
            @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
            MsgrLogger.error(TAG, "prekey_refresh_failed", e)
        }
    }

    /**
     * Blocking; runs on [MsgrDb.dispatcher]. The upload's HTTP call holds the single-writer dispatcher while it runs,
     * which is what keeps two triggers (foreground, registration, later MSGR-3.7's WebSocket connect) from uploading
     * the same pool twice: the second one finds last_refresh_at fresh and sends nothing.
     */
    private suspend fun refreshIfRegistered(context: Context): PreKeyUploadResult? {
        val credentials = DeviceCredentialStore.get(context)
        if (credentials.load() == null) return null
        // The same supplier registration installs; set here too, since a foreground can precede the UI's.
        MsgrHttp.setAuthHeaderSupplier { credentials.load()?.basicAuthHeader() }
        return MsgrDb.get(context).withStore { store -> PreKeyManager(store, MsgrHttp).refresh() }
    }

    /** The log event for a result that needs attention; null for the quiet outcomes. */
    private fun eventFor(result: PreKeyUploadResult): String? = when (result) {
        PreKeyUploadResult.Success, PreKeyUploadResult.Throttled -> null
        PreKeyUploadResult.IdentityMismatch -> "prekey_identity_mismatch"
        PreKeyUploadResult.NetworkUnavailable -> "prekey_refresh_offline"
        is PreKeyUploadResult.Unexpected -> "prekey_refresh_unexpected_status"
    }
}
