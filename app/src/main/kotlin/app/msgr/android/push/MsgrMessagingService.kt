package app.msgr.android.push

import app.msgr.android.messaging.LiveDelivery
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The FCM entry point (MSGR-3.7-ANDROID). The push carries NO content: the only field ever read is data["wake"], and a
 * "1" there drains the mailbox, returning within [WAKE_BUDGET_MS] (Android gives a high-priority message about 10 s)
 * even when one call overruns it (it then finishes in the background); whatever is left waits for the next wake or
 * foreground. A new token is registered with the server.
 */
class MsgrMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        if (message.data[WAKE_KEY] != WAKE_VALUE) return
        // onMessageReceived runs on Firebase's own background thread and must return inside Android's window, so it
        // waits for the drain at most WAKE_BUDGET_MS (runWithinBudget). A single blocking call that overruns it
        // finishes in the background; :core's MailboxFetcher stops at the same deadline before the next envelope or
        // page.
        val app = applicationContext
        val deadline = System.currentTimeMillis() + WAKE_BUDGET_MS
        runWithinBudget(scope, WAKE_BUDGET_MS) { LiveDelivery.drain(app, deadline) }
    }

    override fun onNewToken(token: String) {
        val app = applicationContext
        scope.launch { PushSync.sync(app, token) }
    }

    private companion object {
        const val WAKE_KEY = "wake"
        const val WAKE_VALUE = "1"
        const val WAKE_BUDGET_MS = 9_000L

        // detekt InjectDispatcher: a process-lifetime scope for the fire-and-forget token registration and for a wake's
        // drain that outlives its budget.
        @Suppress("InjectDispatcher")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
