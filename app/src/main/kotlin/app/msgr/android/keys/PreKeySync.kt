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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * Runs :core's [PreKeyManager] for this device (MSGR-3.4-ANDROID): on every process foreground ([foregroundObserver])
 * and right after registration (MsgrNavHost, once msgr.db holds the identity). [PreKeyManager.refresh] performs the
 * pending initial upload until key_meta initial_upload_done is set, so retry-on-next-foreground needs nothing here.
 *
 * Does nothing until a device credential exists: the upload is authenticated, and before registration there is no
 * identity to publish. Every store call hops onto [MsgrDb.dispatcher] (single-writer), but the blocking HTTP calls
 * run on Dispatchers.IO so they never hold that dispatcher and stall the chat list ([refreshOffDb]); a [Mutex]
 * serializes the refreshes themselves.
 */
object PreKeySync {
    private const val TAG = "msgr.keys"

    // SupervisorJob keeps one failure from cancelling later foreground runs. IO, not MsgrDb.dispatcher: the refresh
    // makes blocking HTTP calls, and only its store calls belong on the single-writer dispatcher.
    // detekt InjectDispatcher: a process-lifetime background scope for a fire-and-forget trigger.
    @Suppress("InjectDispatcher")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * The ONE protocol lock: one refresh at a time across every trigger (foreground, registration, later MSGR-3.7's
     * WebSocket connect), and — since MSGR-3.6-ANDROID — shared with Messaging's sends and decrypts, so a session or
     * a one-time pre-key is never touched by two operations at once.
     */
    internal val mutex = Mutex()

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
            val result = refreshIfRegistered(context)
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
     * [mutex] keeps two triggers from uploading the same pool twice: the second one finds last_refresh_at fresh and
     * sends nothing. The HTTP calls run off [MsgrDb.dispatcher]; each store call hops onto it.
     */
    private suspend fun refreshIfRegistered(context: Context): PreKeyUploadResult? {
        val credentials = DeviceCredentialStore.get(context)
        if (credentials.load() == null) return null
        // The same supplier registration installs; set here too, since a foreground can precede the UI's.
        MsgrHttp.setAuthHeaderSupplier { credentials.load()?.basicAuthHeader() }
        return refreshOffDb(
            mutex,
            MsgrDb.dispatcher,
            // withStore adopts the identity into key_meta first; the store it builds stays valid past the block
            // (it wraps the process-wide database), and every later call on it hops back onto the dispatcher.
            openStore = { MsgrDb.get(context).withStore { it } },
        ) { store -> PreKeyManager(store, MsgrHttp).refresh() }
    }

    /** The log event for a result that needs attention; null for the quiet outcomes. */
    private fun eventFor(result: PreKeyUploadResult): String? = when (result) {
        PreKeyUploadResult.Success, PreKeyUploadResult.Throttled -> null
        PreKeyUploadResult.IdentityMismatch -> "prekey_identity_mismatch"
        PreKeyUploadResult.NetworkUnavailable -> "prekey_refresh_offline"
        is PreKeyUploadResult.Unexpected -> "prekey_refresh_unexpected_status"
    }
}
