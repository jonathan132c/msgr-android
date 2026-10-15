package app.msgr.android.calls

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.msgr.android.messaging.Messaging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The call notifications' Decline and Hang up actions (MSGR-8.2-ANDROID). Non-exported: only this app's own explicit,
 * immutable PendingIntents reach it, and it acts only on the call in progress — it carries no peer or call id.
 */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val action = intent.action
        if (action != ACTION_DECLINE && action != ACTION_HANG_UP) return
        val pending = goAsync()
        val app = context.applicationContext
        scope.launch {
            try {
                Messaging.guarded("call_action_failed") {
                    val calls = Messaging.get(app)?.calls
                    if (action == ACTION_DECLINE) calls?.decline() else calls?.hangup()
                }
            } finally {
                pending.finish()
            }
        }
    }

    /** The two actions, and the scope their (short) work runs in. */
    companion object {
        const val ACTION_DECLINE = "app.msgr.android.action.CALL_DECLINE"
        const val ACTION_HANG_UP = "app.msgr.android.action.CALL_HANG_UP"

        // detekt InjectDispatcher: a process-lifetime scope for the receiver's async work, like Messaging's.
        @Suppress("InjectDispatcher")
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
