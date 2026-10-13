package app.msgr.android.push

import app.msgr.android.messaging.LiveDelivery
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * The FCM entry point (MSGR-3.7-ANDROID). The push carries NO content: the only field ever read is data["wake"], and a
 * "1" there drains the mailbox within [WAKE_BUDGET_MS] (Android gives a high-priority message about 10 s); whatever is
 * left waits for the next wake or foreground. A new token is registered with the server.
 */
class MsgrMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        if (message.data[WAKE_KEY] != WAKE_VALUE) return
        // onMessageReceived runs on Firebase's own background thread and must finish its work before returning, so the
        // drain blocks here; the deadline is enforced between envelopes by :core's MailboxFetcher.
        runBlocking { LiveDelivery.drain(applicationContext, System.currentTimeMillis() + WAKE_BUDGET_MS) }
    }

    override fun onNewToken(token: String) {
        val app = applicationContext
        scope.launch { PushSync.sync(app, token) }
    }

    private companion object {
        const val WAKE_KEY = "wake"
        const val WAKE_VALUE = "1"
        const val WAKE_BUDGET_MS = 9_000L

        // detekt InjectDispatcher: a process-lifetime scope for the fire-and-forget token registration.
        @Suppress("InjectDispatcher")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
