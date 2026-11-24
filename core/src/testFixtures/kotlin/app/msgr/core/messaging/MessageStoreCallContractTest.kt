package app.msgr.core.messaging

import app.msgr.core.calls.CallOutcome
import app.msgr.core.calls.CallRecord
import app.msgr.core.chatlist.PreviewKind
import org.junit.jupiter.api.Test

/**
 * The call-row half of the message-store CONTRACT (MSGR-8.2-ANDROID, MSGR-8.7-ANDROID, MSGR-11.45-ANDROID), split out
 * of MessageStoreContractTest.kt for the file-size cap. [MessageStoreContractTest] extends it, so the in-memory and
 * SQLCipher subclasses inherit these methods unchanged; the same rules apply: `open` camelCase methods, plain `check`s
 * carrying the actual values, and a JUnit 4 subclass must re-annotate every NEW method here.
 */
abstract class MessageStoreCallContractTest {
    /** A fresh, empty store. */
    protected abstract fun newStore(): MessageStore

    private fun outgoing(
        conversationId: String,
        sentAt: Long,
    ) = MessageRow(
        id = "out-$sentAt",
        conversationId = conversationId,
        senderAci = SELF,
        sentAt = sentAt,
        body = "out $sentAt",
        status = MessageStatus.Sending,
    )

    private fun incoming(
        conversationId: String,
        sentAt: Long,
    ) = MessageRow(
        id = "in-$sentAt",
        conversationId = conversationId,
        senderAci = PEER,
        sentAt = sentAt,
        receivedAt = sentAt + 1,
        body = "in $sentAt",
        status = MessageStatus.Delivered,
    )

    /**
     * MSGR-8.2-ANDROID: a call system row keeps its kind and record body, sets the missed_call / ended_call preview,
     * counts as unread only when missed, and — carrying no status — is never named by a read receipt.
     */
    @Test
    open fun callRowsSetTheirOwnPreviewsAndAreNeverRead() {
        val store = newStore()
        val missedRecord = CallRecord(CallOutcome.Missed, true)
        val missed =
            checkNotNull(CallRecord.store(store, PEER, SELF, outgoing = false, missedRecord, T0, T0 + 60_000)) {
                "the missed call was refused"
            }
        val conversation = checkNotNull(store.conversation(missed.conversationId))

        val stored = store.message(missed.id)
        check(stored?.kind == MessageKind.Call) { "missed row kind ${stored?.kind}" }
        val record = CallRecord.fromBody(stored?.body)
        check(record == CallRecord(CallOutcome.Missed, true)) { "missed body ${stored?.body}" }
        check(conversation.previewKind == PreviewKind.MissedCall.sql) { "missed preview ${conversation.previewKind}" }
        check(conversation.previewMeta == "{\"video\":true}") { "missed preview meta ${conversation.previewMeta}" }
        check(conversation.unreadCount == 1) { "unread after a missed call ${conversation.unreadCount}" }

        val read = store.markIncomingRead(conversation.id, PEER, T0 + 70_000)
        check(read.isEmpty()) { "a call row was named by a read receipt: $read" }

        val ended = CallRecord(CallOutcome.Ended, false, 65_000)
        CallRecord.store(store, PEER, SELF, outgoing = true, ended, T0 + 80_000, T0 + 146_000)
        val after = checkNotNull(store.conversation(conversation.id))
        check(after.previewKind == PreviewKind.EndedCall.sql) { "ended preview ${after.previewKind}" }
        check(after.previewMeta == "{\"durationMs\":65000}") { "ended preview meta ${after.previewMeta}" }
        check(after.unreadCount == 0) { "unread after an ended call ${after.unreadCount}" }
        check(store.messages(conversation.id).map { it.kind } == listOf(MessageKind.Call, MessageKind.Call)) {
            "rows ${store.messages(conversation.id).map { it.kind }}"
        }
    }

    /**
     * MSGR-8.7-ANDROID: one call is one history record. A second store of the same callId — a repeated hangup, a
     * second terminal callback, or the same record stored again after a process restart, when the runtime's in-memory
     * guard is gone and startedAt fell back to the clock — is refused, so the conversation and the Calls tab hold one
     * row. A different call at the same moment is still stored.
     */
    @Test
    open fun aCallIdIsStoredOnceWhateverItsTerminalCallbacks() {
        val store = newStore()
        val record = CallRecord(CallOutcome.Ended, video = true, durationMs = 42_000, callId = CALL_ID)
        val first = CallRecord.store(store, PEER, SELF, outgoing = true, record, T0, T0 + 50_000)
        val again = CallRecord.store(store, PEER, SELF, outgoing = true, record, T0, T0 + 50_001)
        val afterRestart = CallRecord.store(store, PEER, SELF, outgoing = true, record, T0 + 50_002, T0 + 50_002)

        check(first != null) { "the first store was refused" }
        check(again == null && afterRestart == null) { "a repeat was stored: again=$again restart=$afterRestart" }
        val calls = store.callHistory(10)
        check(calls.map { it.message.id } == listOf(first.id)) { "call rows ${calls.map { it.message.id }}" }
        check(CallRecord.fromBody(calls.single().message.body) == record) { "body ${calls.single().message.body}" }

        val other = CallRecord(CallOutcome.Missed, video = false, callId = OTHER_CALL_ID)
        check(CallRecord.store(store, OTHER, SELF, outgoing = false, other, T0, T0 + 1) != null) {
            "another call at the same moment was refused"
        }
        check(store.callHistory(10).size == 2) { "call rows ${store.callHistory(10).map { it.message.id }}" }
    }

    /**
     * MSGR-11.45-ANDROID: an incoming call's callId is the remote caller's choice, so the dedup is per peer. The same
     * callId from another peer — reused or guessed — is that peer's own record, never a refused duplicate of this one.
     */
    @Test
    open fun aCallIdIsDedupedPerPeerNotAcrossPeers() {
        val store = newStore()
        val record = CallRecord(CallOutcome.Missed, video = false, callId = CALL_ID)
        val fromPeer = CallRecord.store(store, PEER, SELF, outgoing = false, record, T0, T0 + 1)
        val fromOther = CallRecord.store(store, OTHER, SELF, outgoing = false, record, T0, T0 + 1)

        check(fromPeer != null && fromOther != null) { "a peer's call was refused: peer=$fromPeer other=$fromOther" }
        check(fromPeer.id != fromOther.id) { "both peers' rows have id ${fromPeer.id}" }
        val peers = store.callHistory(10).map { it.conversation.peerAci }.toSet()
        check(peers == setOf(PEER, OTHER)) { "history peers $peers" }
        check(CallRecord.store(store, OTHER, SELF, outgoing = false, record, T0 + 5, T0 + 6) == null) {
            "the other peer's repeat of $CALL_ID was stored again"
        }
    }

    /**
     * MSGR-8.7-ANDROID: the Calls tab's history is every call row of every conversation, newest first (the later insert
     * first at an equal sentAt), each with its conversation — and nothing but call rows. A limit keeps the newest.
     */
    @Test
    open fun callHistoryIsEveryCallRowNewestFirstWithItsConversation() {
        val store = newStore()
        val mara = store.directConversation(PEER, T0)
        val other = store.directConversation(OTHER, T0)
        store.insertMessage(incoming(mara.id, T0 + 5), incoming = true)
        val oldest = CallRecord(CallOutcome.Missed, video = false, callId = "c1")
        val middle = CallRecord(CallOutcome.Ended, video = true, durationMs = 65_000, callId = "c2")
        val tieFirst = CallRecord(CallOutcome.Declined, video = false, callId = "c3")
        val tieSecond = CallRecord(CallOutcome.Unanswered, video = true, callId = "c4")
        CallRecord.store(store, PEER, SELF, outgoing = false, oldest, T0 + 10, T0 + 20)
        CallRecord.store(store, OTHER, SELF, outgoing = true, middle, T0 + 30, T0 + 100)
        CallRecord.store(store, PEER, SELF, outgoing = false, tieFirst, T0 + 40, T0 + 41)
        CallRecord.store(store, OTHER, SELF, outgoing = true, tieSecond, T0 + 40, T0 + 42)

        val history = store.callHistory(10)
        val ids = history.map { CallRecord.fromBody(it.message.body)?.callId }
        check(ids == listOf("c4", "c3", "c2", "c1")) { "history order $ids" }
        check(history.all { it.message.kind == MessageKind.Call }) { "kinds ${history.map { it.message.kind }}" }
        val conversations = history.map { it.conversation.id }
        check(conversations == listOf(other.id, mara.id, other.id, mara.id)) { "conversations $conversations" }
        check(history[1].conversation.peerAci == PEER) { "peer ${history[1].conversation.peerAci}" }
        val newestTwo = store.callHistory(2).map { CallRecord.fromBody(it.message.body)?.callId }
        check(newestTwo == listOf("c4", "c3")) { "limited history $newestTwo" }
    }

    /** MSGR-8.7-ANDROID: no call rows, no history — whatever else the store holds. */
    @Test
    open fun callHistoryIsEmptyWithoutCallRows() {
        val store = newStore()
        check(store.callHistory(10).isEmpty()) { "empty store history ${store.callHistory(10)}" }
        val conversation = store.directConversation(PEER, T0)
        store.insertMessage(incoming(conversation.id, T0 + 1), incoming = true)
        store.insertMessage(outgoing(conversation.id, T0 + 2), incoming = false)
        check(store.callHistory(10).isEmpty()) { "history without call rows ${store.callHistory(10)}" }
    }

    /**
     * MSGR-8.7-ANDROID: a declined incoming call and an unanswered outgoing one are recorded with their own wording as
     * the chat-list preview text, and neither counts as unread — only a missed incoming call does.
     */
    @Test
    open fun declinedAndUnansweredCallsAreNeverUnread() {
        val store = newStore()
        val declined = CallRecord(CallOutcome.Declined, video = false, callId = "d1")
        val row = checkNotNull(CallRecord.store(store, PEER, SELF, outgoing = false, declined, T0, T0 + 1))
        val afterDeclined = checkNotNull(store.conversation(row.conversationId))
        check(afterDeclined.unreadCount == 0) { "unread after a declined call ${afterDeclined.unreadCount}" }
        check(afterDeclined.previewText == "Declined voice call") { "declined preview ${afterDeclined.previewText}" }

        val unanswered = CallRecord(CallOutcome.Unanswered, video = true, callId = "u1")
        CallRecord.store(store, PEER, SELF, outgoing = true, unanswered, T0 + 10, T0 + 70_010)
        val after = checkNotNull(store.conversation(row.conversationId))
        check(after.unreadCount == 0) { "unread after an unanswered call ${after.unreadCount}" }
        check(after.previewKind == PreviewKind.Text.sql) { "unanswered preview kind ${after.previewKind}" }
        check(after.previewText == "Unanswered video call") { "unanswered preview ${after.previewText}" }
    }

    private companion object {
        const val CALL_ID = "5c1f7a0e-2b3d-4e5f-8a9b-0c1d2e3f4a5b"
        const val OTHER_CALL_ID = "9e8d7c6b-5a4f-4e3d-8c2b-1a0f9e8d7c6b"
        const val T0 = 1_700_000_000_000L
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
        const val OTHER = "00000000-0000-4000-8000-00000000000c"
    }
}
