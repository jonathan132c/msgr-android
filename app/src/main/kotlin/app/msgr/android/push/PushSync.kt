package app.msgr.android.push

import android.content.Context
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.keys.dbHoppingStore
import app.msgr.android.log.MsgrLogger
import app.msgr.android.net.MsgrHttp
import app.msgr.core.live.PushSyncResult
import app.msgr.core.live.PushTokenRegistrar
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Keeps the server's copy of this device's FCM token current (MSGR-3.7-ANDROID) through :core's [PushTokenRegistrar]:
 * on FirebaseMessagingService.onNewToken, on app start, and right after registration. Does nothing while the device
 * has no valid credential (the PUT is authenticated). Never throws but cancellation, and never crashes on Firebase:
 * a build carrying the placeholder google-services.json simply never gets a token. Never logs the token.
 */
object PushSync {
    private const val TAG = "msgr.push"

    // detekt InjectDispatcher: a process-lifetime scope for the fire-and-forget app-start trigger.
    @Suppress("InjectDispatcher")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** [syncCurrent] in the background (app start). */
    fun launchSyncCurrent(context: Context) {
        val app = context.applicationContext
        scope.launch { syncCurrent(app) }
    }

    /** Reads FirebaseMessaging's current token, then [sync]s it; asks Firebase nothing before registration. */
    // detekt InjectDispatcher: the credential check is Keystore IPC plus disk, which belongs on IO.
    @Suppress("InjectDispatcher")
    suspend fun syncCurrent(context: Context) {
        val app = context.applicationContext
        val registered =
            guarded("push_credential_read_failed") {
                withContext(Dispatchers.IO) { DeviceCredentialStore.get(app).exists() }
            }
        if (registered != true) return
        val token =
            guarded("push_token_read_failed") { FirebaseMessaging.getInstance().token.await() } ?: return
        sync(app, token)
    }

    /** Registers [token] with the server unless key_meta push_token already holds it. */
    // detekt InjectDispatcher: the credential read and the PUT are Keystore IPC and blocking HTTP; they belong on IO.
    @Suppress("InjectDispatcher")
    suspend fun sync(
        context: Context,
        token: String,
    ) {
        val app = context.applicationContext
        val result =
            guarded("push_token_sync_failed") {
                val credentials = DeviceCredentialStore.get(app)
                if (withContext(Dispatchers.IO) { credentials.load() } == null) return@guarded null
                MsgrHttp.setAuthHeaderSupplier { credentials.load()?.basicAuthHeader() }
                val store = withContext(MsgrDb.dispatcher) { MsgrDb.get(app) }.withStore { it }
                withContext(Dispatchers.IO) {
                    PushTokenRegistrar(dbHoppingStore(store, MsgrDb.dispatcher), MsgrHttp, MsgrLogger).sync(token)
                }
            }
        if (result is PushSyncResult.Failed) MsgrLogger.warn(TAG, "push_token_not_registered")
    }

    private suspend fun <T> guarded(
        event: String,
        block: suspend () -> T?,
    ): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (
        // detekt TooGenericExceptionCaught: Firebase (IllegalStateException on a missing config), Keystore, SQLCipher
        // and the network are all reported the same way and retried on the next trigger; none may crash the app.
        @Suppress("TooGenericExceptionCaught") e: Exception,
    ) {
        MsgrLogger.error(TAG, event, e)
        null
    }
}
