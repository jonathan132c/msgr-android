package app.msgr.core.messaging

import org.junit.jupiter.api.Test

/**
 * The [MessageActionStore] CONTRACT (MSGR-5.6-ANDROID): reactions, edits, pins, request and block flags and reports,
 * as any [MessageStore] must keep them. Shaped like [MessageStoreContractTest] — :core runs it against
 * [InMemoryMessageStore], :app's androidTest against MessageDao over SQLCipher from a JUnit 4 subclass that
 * re-annotates every override (camelCase `open` methods, plain `check`s carrying the actual values).
 */
abstract class MessageActionStoreContractTest {
    /** A fresh, empty store. */
    protected abstract fun newStore(): MessageStore

    private fun MessageStore.text(
        id: String,
        conversationId: String,
        sender: String,
        sentAt: Long,
        body: String = "body $id",
    ): MessageRow = MessageRow(
        id = id,
        conversationId = conversationId,
        senderAci = sender,
        sentAt = sentAt,
        body = body,
        status = MessageStatus.Delivered,
    ).also { check(insertMessage(it, incoming = sender != SELF)) { "insert of $id refused" } }

    @Test
    open fun findMessageMatchesConversationSenderAndSentAtOnly() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        val other = store.directConversation(OTHER, T0)
        store.text("m1", conversation.id, PEER, T0)
        store.text("m2", other.id, OTHER, T0)
        store.insertMessage(
            MessageRow("t1", conversation.id, PEER, T0 + 5, body = "60", kind = MessageKind.TimerUpdate),
            incoming = true,
        )

        val found = store.findMessage(conversation.id, PEER, T0)
        check(found?.id == "m1") { "found $found" }
        check(store.findMessage(conversation.id, OTHER, T0) == null) { "matched another sender" }
        check(store.findMessage(other.id, PEER, T0) == null) { "matched another conversation" }
        check(store.findMessage(conversation.id, PEER, T0 + 1) == null) { "matched another timestamp" }
        check(store.findMessage(conversation.id, PEER, T0 + 5) == null) { "a timer row is a target" }
    }

    @Test
    open fun aReactionPerAuthorIsReplacedAndRemoved() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        store.text("m1", conversation.id, PEER, T0)

        store.putReaction("m1", PEER, THUMBS_UP)
        store.putReaction("m1", SELF, THUMBS_UP)
        store.putReaction("m1", PEER, HEART)
        val afterReplace = store.reactions(listOf("m1"))["m1"].orEmpty()
        val removed = store.removeReaction("m1", PEER)
        val removedAgain = store.removeReaction("m1", PEER)
        val afterRemove = store.reactions(listOf("m1", "absent"))

        check(afterReplace.size == 2) { "reactions after a replace: $afterReplace" }
        check(afterReplace.single { it.authorAci == PEER }.emoji == HEART) { "peer's reaction was not replaced" }
        check(removed && !removedAgain) { "remove returned $removed then $removedAgain" }
        check(afterRemove.keys == setOf("m1")) { "messages with reactions: ${afterRemove.keys}" }
        check(afterRemove["m1"]?.map { it.authorAci } == listOf(SELF)) { "left ${afterRemove["m1"]}" }
    }

    @Test
    open fun anEditReplacesTheBodySetsEditedAtAndKeepsTheOldBody() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        store.text("m1", conversation.id, PEER, T0, body = "first")

        val applied = store.applyEdit("m1", "second", T0 + 10)
        store.applyEdit("m1", "third", T0 + 20)
        val missing = store.applyEdit("absent", "x", T0 + 30)

        val row = checkNotNull(store.message("m1"))
        check(applied && !missing) { "applyEdit returned $applied, and $missing for no row" }
        check(row.body == "third" && row.editedAt == T0 + 20) { "row after two edits: editedAt=${row.editedAt}" }
        val history = store.edits("m1")
        check(history.map { it.body } == listOf("first", "second")) { "edit history ${history.map { it.body }}" }
        val replacedAt = history.map { it.replacedAt }
        check(replacedAt == listOf(T0 + 10, T0 + 20)) { "replaced_at $replacedAt" }
    }

    @Test
    open fun pinsAreKeptPerConversationOldestFirstAndAPinKeepsItsFirstTime() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        val other = store.directConversation(OTHER, T0)
        store.text("m1", conversation.id, PEER, T0)
        store.text("m2", conversation.id, PEER, T0 + 1)
        store.text("m3", other.id, OTHER, T0)

        store.putPin(conversation.id, "m2", T0 + 100)
        store.putPin(conversation.id, "m1", T0 + 200)
        store.putPin(conversation.id, "m2", T0 + 300)
        store.putPin(other.id, "m3", T0 + 50)
        val pins = store.pins(conversation.id)
        val unpinned = store.removePin(conversation.id, "m2")
        val unpinnedAgain = store.removePin(conversation.id, "m2")

        check(pins.map { it.messageId } == listOf("m2", "m1")) { "pins ${pins.map { it.messageId }}" }
        check(pins.first().pinnedAt == T0 + 100) { "a re-pin moved pinned_at to ${pins.first().pinnedAt}" }
        check(unpinned && !unpinnedAgain) { "removePin returned $unpinned then $unpinnedAgain" }
        val left = store.pins(conversation.id).map { it.messageId }
        val otherPins = store.pins(other.id).map { it.messageId }
        check(left == listOf("m1")) { "after unpin $left" }
        check(otherPins == listOf("m3")) { "other conversation $otherPins" }
    }

    @Test
    open fun requestAndBlockedFlagsAreStoredOnTheConversation() {
        val store = newStore()
        val request = store.directConversation(PEER, T0, request = true)

        store.setRequest(request.id, false)
        val accepted = checkNotNull(store.conversation(request.id))
        store.setBlocked(PEER, blocked = true, now = T0 + 1)
        val blocked = checkNotNull(store.findDirectConversation(PEER))
        val listed = store.blockedConversations().map { it.id }
        store.setBlocked(PEER, blocked = false, now = T0 + 2)
        val unblocked = checkNotNull(store.findDirectConversation(PEER))

        check(!accepted.request) { "setRequest(false) left request set" }
        check(blocked.blocked && blocked.id == request.id) { "block: blocked=${blocked.blocked} id=${blocked.id}" }
        check(listed == listOf(request.id)) { "blocked conversations $listed" }
        check(!unblocked.blocked && store.blockedConversations().isEmpty()) { "unblock left it blocked" }
    }

    @Test
    open fun blockingAnUnknownAciCreatesAHiddenConversationAndUnblockingOneIsANoOp() {
        val store = newStore()

        store.setBlocked(OTHER, blocked = false, now = T0)
        val none = store.findDirectConversation(OTHER)
        store.setBlocked(PEER, blocked = true, now = T0)
        val created = store.findDirectConversation(PEER)

        check(none == null) { "unblocking an unknown aci created conversation ${none?.id}" }
        check(created != null && created.blocked && created.request) {
            "blocked=${created?.blocked} request=${created?.request} for a blocked unknown aci"
        }
    }

    @Test
    open fun reportsAreRecordedPerAciLatestFirst() {
        val store = newStore()

        store.insertReport(PEER, T0)
        store.insertReport(PEER, T0 + 10)
        store.insertReport(OTHER, T0 + 5)

        check(store.reports(PEER) == listOf(T0 + 10, T0)) { "peer reports ${store.reports(PEER)}" }
        check(store.reports(OTHER) == listOf(T0 + 5)) { "other reports ${store.reports(OTHER)}" }
        check(store.reports(SELF).isEmpty()) { "self reports ${store.reports(SELF)}" }
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
        const val OTHER = "00000000-0000-4000-8000-00000000000c"
        const val THUMBS_UP = "👍"
        const val HEART = "❤"
    }
}
