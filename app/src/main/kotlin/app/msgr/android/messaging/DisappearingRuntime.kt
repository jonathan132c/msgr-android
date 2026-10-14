package app.msgr.android.messaging

import android.content.Context
import app.msgr.android.attachments.EncryptedAttachmentStore
import app.msgr.android.log.MsgrLogger
import app.msgr.android.notify.MessageNotifier
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.messaging.ExpiryWorker
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStore
import app.msgr.core.messaging.Outbox
import app.msgr.core.store.IdentityVerificationStore

/**
 * Disappearing messages on this device (MSGR-5.2-ANDROID), part of [MessagingRuntime]: the Timer screen's change of a
 * conversation's timer, and the step ExpiryRunner runs. Both are message-store work only, so — like
 * [MessagingRuntime.send] — they run on IO without the protocol lock ([Messaging.storeWork]), every store call hopped
 * onto msgr.db's single writer by the dbHopping proxy.
 */
class DisappearingRuntime internal constructor(
    private val messages: MessageStore,
    private val identities: IdentityVerificationStore,
    private val outbox: Outbox,
    private val expiry: ExpiryWorker,
) {
    /**
     * The user picked [seconds] (0 = off) as [conversation]'s timer: the timer changes at once, "You set disappearing
     * messages to …" is stored, and exactly one timerUpdate is queued for the peer on the outbox's schedule. Returns
     * the stored row, or null when nothing changed: the timer already is [seconds], or the peer's safety number changed
     * unaccepted (sending is refused then, as in [MessagingRuntime.send]).
     */
    suspend fun setTimer(
        context: Context,
        conversation: ConversationRow,
        seconds: Int,
    ): MessageRow? {
        val row =
            Messaging.storeWork {
                val peer = conversation.peerAci
                val current = messages.conversation(conversation.id)?.expireTimerSeconds
                when {
                    peer != null && identities.isFlagged(peer) -> {
                        MsgrLogger.warn(TAG, "timer_refused_identity_changed")
                        null
                    }
                    current == seconds -> null
                    else -> outbox.changeTimer(conversation.id, seconds)
                }
            } ?: return null
        OutboxRunner.start(context)
        return row
    }

    /** Deletes every message due now with its files; returns when the next one is due (epoch ms), or null. */
    suspend fun runExpiry(): Long? = Messaging.storeWork { expiry.runOnce() }

    private companion object {
        const val TAG = "msgr.disappearing"
    }
}

/**
 * Disappearing messages (MSGR-5.2-ANDROID) as Messaging.build wires them: the timer change over the outbox, and the
 * expiry job, which deletes an expired message's encrypted copies and any outbox ciphertext before its row, and then
 * cancels the notification of each conversation it deleted from (MSGR-11.26-ANDROID, [MessageNotifier.cancel]).
 */
// detekt LongParameterList: the parts build() already holds; bundling them adds a type for one call.
@Suppress("LongParameterList")
internal fun disappearingRuntime(
    app: Context,
    messages: MessageStore,
    identities: IdentityVerificationStore,
    outbox: Outbox,
    store: EncryptedAttachmentStore,
    selfAci: String,
    clock: () -> Long,
): DisappearingRuntime {
    val expiry =
        ExpiryWorker(
            messages = messages,
            selfAci = selfAci,
            clock = clock,
            deleteFiles = { row -> store.deleteExpired(row) },
            logger = MsgrLogger,
            onConversationExpired = { conversationId -> MessageNotifier.cancel(app, conversationId) },
        )
    return DisappearingRuntime(messages, identities, outbox, expiry)
}

/** Deletes an expired [row]'s encrypted copies and any outbox ciphertext it still names (MSGR-5.2-ANDROID). */
internal fun EncryptedAttachmentStore.deleteExpired(row: MessageRow) {
    deleteMessage(row.id)
    row.attachments.mapNotNull { it.outboxFile }.forEach(::deleteOutboxFile)
}
