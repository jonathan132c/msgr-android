package app.msgr.android.notify

import android.content.Context
import app.msgr.android.R
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.privacy.AppLockController
import app.msgr.core.messaging.EnvelopeOutcome
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Feeds the in-app banner (MSGR-19.1-ANDROID) from the outcome MessageNotifier receives while an activity is resumed:
 * the same candidacy as a notification (a freshly stored incoming text, [NotificationGate]) over the row the receiver
 * already stored — no second decrypt — then the conversation (title, muted, kind, mention) and the
 * notification_previews setting from msgr.db. Nothing here is logged.
 */
internal object InAppBannerFeed {
    /** Offers [outcome]'s message to [InAppBannerController]; true when a banner now stands for it. */
    // detekt ReturnCount: four guards (not a stored envelope, row gone, not an incoming text, chat gone).
    @Suppress("ReturnCount")
    suspend fun offer(
        context: Context,
        runtime: MessagingRuntime,
        outcome: EnvelopeOutcome,
    ): Boolean {
        // foreground = false: the candidate rule without its background-only guard, which this path replaces.
        val id = NotificationGate.candidate(outcome, foreground = false) ?: return false
        val row = withContext(MsgrDb.dispatcher) { runtime.dao.message(id) } ?: return false
        if (!NotificationGate.notifies(row, runtime.selfAci)) return false
        val conversation =
            withContext(MsgrDb.dispatcher) { runtime.conversations.conversationNow(row.conversationId) } ?: return false
        val previews = runtime.db.privacy.privacy
            .first()
            .notificationPreviews
        val arrival =
            InAppBannerGate.arrival(
                conversation = conversation,
                body = row.body,
                previews = previews,
                fallbackTitle = context.getString(R.string.notification_generic_title),
            )
        return InAppBannerController.state.offer(arrival, locked = AppLockController.lock.locked.value)
    }
}
