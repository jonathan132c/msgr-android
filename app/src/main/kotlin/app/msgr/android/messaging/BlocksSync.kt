package app.msgr.android.messaging

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.msgr.android.log.MsgrLogger
import app.msgr.core.messaging.RequestActionResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Keeps conversations.blocked equal to the relay's block list (MSGR-5.6-ANDROID): GET /accounts/blocks on every app
 * foreground, so a block or unblock made on another device of this account lands here too — both ways. Does nothing
 * while the device has no credential; a failed GET changes nothing and is logged as an event.
 */
object BlocksSync {
    private const val TAG = "msgr.blocks"

    // detekt InjectDispatcher: a process-lifetime background trigger; its work is moved to IO by Messaging.
    @Suppress("InjectDispatcher")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Reconciles each time the whole app comes to the foreground (ProcessLifecycleOwner). */
    fun foregroundObserver(context: Context): DefaultLifecycleObserver {
        val app = context.applicationContext
        return object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                scope.launch { reconcile(app) }
            }
        }
    }

    private suspend fun reconcile(context: Context) {
        val runtime = Messaging.guarded("blocks_open_failed") { Messaging.get(context) } ?: return
        val result = Messaging.guarded("blocks_reconcile_failed") { runtime.actions.reconcileBlocks() }
        if (result is RequestActionResult.Failed) MsgrLogger.warn(TAG, "blocks_reconcile_refused")
    }
}
