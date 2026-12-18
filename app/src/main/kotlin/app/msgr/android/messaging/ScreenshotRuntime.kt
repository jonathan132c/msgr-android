package app.msgr.android.messaging

import android.content.Context
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.SqlScreenshotPolicyStore
import app.msgr.core.messaging.Outbox
import app.msgr.core.screenshots.ScreenshotLockFeedback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Screenshot privacy wired to msgr.db (MSGR-33.9-ANDROID): the 1:1 switch, the live reads the conversation screen, the
 * chat list and the contact profile follow, and this device's lock feedback.
 *
 * - [setRequirement] is the switch: store-only work off the protocol lock (the outbox row it queues is sent by the
 *   runner, on the normal schedule), exactly like a timer change.
 * - Lock feedback is :core's [ScreenshotLockFeedback], run under the protocol lock because it is a send. It is asked
 *   again when the Block screenshots setting changes — and once when this runtime starts — for every chat with
 *   screenshot-privacy history ([SqlScreenshotPolicyStore.historyPeersNow]); a chat with none has nothing to correct
 *   there, and a conversation open ([evaluate]) or a changed peer requirement evaluates it anyway, first evaluation
 *   included. The setting is followed through the runtime's ONE settings subscription (MSGR-11.137-ANDROID): no second
 *   collection of the settings table is opened for it. The sweep first picks, in one msgr.db hop off the protocol lock,
 *   only the chats whose lock state differs from the one last sent; an unchanged chat never takes the protocol lock, so
 *   a start (an FCM wake included) with nothing to correct does not compete with the mailbox drain.
 */
class ScreenshotRuntime internal constructor(
    private val dao: SqlScreenshotPolicyStore,
    private val outbox: Outbox,
    private val feedback: ScreenshotLockFeedback,
    blockScreenshotsChanges: Flow<Boolean>,
    scope: CoroutineScope,
) {
    init {
        scope.launch {
            blockScreenshotsChanges.collect { Messaging.guarded("screenshot_lock_sweep_failed") { sweep(it) } }
        }
    }

    /** Whether this account requires [peerAci]'s devices to block screenshots, re-read on every change. */
    fun mine(peerAci: String): Flow<Boolean> = dao.mineFlow(peerAci)

    /** Whether [peerAci] requires this account's devices to block screenshots, re-read on every change. */
    fun theirs(peerAci: String): Flow<Boolean> = dao.theirsFlow(peerAci)

    /** Whether any of [peerAci]'s devices last reported locked, re-read on every change. */
    fun peerReportsLocked(peerAci: String): Flow<Boolean> = dao.peerReportsLockedFlow(peerAci)

    /** Every peer whose requirement of this account is on, re-read on every change (the chat list's locked rows). */
    val requiredPeers: Flow<Set<String>> get() = dao.requiredPeers

    /**
     * Turns this account's requirement of [peerAci] in [conversationId] [on] or off: the stored requirement changes at
     * once, one system row records it and one screenshotPolicy is queued for the peer's devices and this account's
     * others. False when it already read that way (nothing was queued).
     */
    suspend fun setRequirement(
        context: Context,
        conversationId: String,
        peerAci: String,
        on: Boolean,
    ): Boolean {
        val row = Messaging.storeWork { outbox.changeScreenshotPolicy(conversationId, peerAci, on) }
        if (row != null) OutboxRunner.start(context)
        return row != null
    }

    /** Re-evaluates [peerAci]'s direct chat (it was opened): sends this phone's lock state if it changed. */
    suspend fun evaluate(peerAci: String) {
        Messaging.guarded("screenshot_lock_evaluate_failed") { Messaging.protocolWork { feedback.evaluate(peerAci) } }
    }

    private suspend fun sweep(blockScreenshots: Boolean) {
        val peers = withContext(MsgrDb.dispatcher) { dao.peersToTellNow(blockScreenshots) }
        peers.forEach { evaluate(it) }
    }
}
