package app.msgr.core.backup

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Quote
import app.msgr.core.messaging.InMemoryMessageStore
import app.msgr.core.messaging.MessageCursor
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.MessageStore
import app.msgr.core.messaging.PinCursor
import app.msgr.core.messaging.StoredPin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * MSGR-11.29-ANDROID: an archive of a store that other writers change between the scan's short store holds obeys the
 * snapshot boundary documented on [BackupScan] — every message names an archived conversation, no message identity
 * appears twice, every reaction and pin names an archived message — and restores. The mutations are scripted at exact
 * page reads (a [ScriptedStore] trigger fires once, before the read it matches), so each case is deterministic.
 */
class BackupSnapshotConsistencyTest {
    private val key = ByteArray(32) { (it + 7).toByte() }

    /**
     * One store read the scan makes: which kind, of which conversation, after which message cursor, and in which pass
     * over that kind and conversation (from 1, counted at each read from no cursor: a conversation's pins are read in
     * pass 1, before its messages, which fixes the pin set, and in pass 2, after them, which archives it).
     */
    private data class Read(
        val kind: String,
        val conversationId: String,
        val after: MessageCursor? = null,
        val pass: Int = 1,
    )

    /** [inner] with one-shot mutations fired just before the first read each trigger matches. */
    private class ScriptedStore(
        val inner: InMemoryMessageStore,
    ) : MessageStore by inner {
        private val triggers = mutableListOf<Pair<(Read) -> Boolean, (InMemoryMessageStore) -> Unit>>()
        val fired = mutableListOf<Read>()
        private val passes = mutableMapOf<Pair<String, String>, Int>()

        /** The pass this read belongs to: a read from no cursor starts the next one. */
        private fun pass(
            kind: String,
            conversationId: String,
            fromStart: Boolean,
        ): Int {
            val key = kind to conversationId
            if (fromStart) passes[key] = (passes[key] ?: 0) + 1
            return passes.getValue(key)
        }

        fun on(
            matches: (Read) -> Boolean,
            mutate: (InMemoryMessageStore) -> Unit,
        ) {
            triggers += matches to mutate
        }

        private fun fire(read: Read) {
            val due = triggers.filter { it.first(read) }
            triggers.removeAll(due)
            due.forEach {
                fired += read
                it.second(inner)
            }
        }

        override fun messagesPage(
            conversationId: String,
            after: MessageCursor?,
            limit: Int,
        ): List<MessageRow> {
            fire(Read("messages", conversationId, after, pass("messages", conversationId, after == null)))
            return inner.messagesPage(conversationId, after, limit)
        }

        override fun pinsPage(
            conversationId: String,
            after: PinCursor?,
            limit: Int,
        ): List<StoredPin> {
            fire(Read("pins", conversationId, pass = pass("pins", conversationId, after == null)))
            return inner.pinsPage(conversationId, after, limit)
        }
    }

    private fun conversation(
        store: InMemoryMessageStore,
        id: String,
        peer: String,
    ) = store.putConversation(ConversationRow(id, ConversationKind.Direct, peerAci = peer, title = id))

    private fun text(
        id: String,
        conversationId: String,
        sender: String,
        sentAt: Long,
        quote: Quote? = null,
    ) = MessageRow(id, conversationId, sender, sentAt, body = "body of $id", status = MessageStatus.Read, quote = quote)

    private fun insert(
        store: InMemoryMessageStore,
        row: MessageRow,
    ) = check(store.insertMessage(row, incoming = true)) { "insert ${row.id}" }

    /** Conversation A with m0..m5 from PEER: m1 quoted by m4, m2 reacted to twice, m3 pinned. */
    private fun seeded(): InMemoryMessageStore {
        val store = InMemoryMessageStore()
        conversation(store, A, PEER)
        repeat(6) { i ->
            val quote = if (i == 4) Quote(T0 + 1, PEER, "body of m1") else null
            insert(store, text("m$i", A, PEER, T0 + i, quote))
        }
        store.putReaction("m2", SELF, "+1")
        store.putReaction("m2", OTHER, "<3")
        store.putPin(A, "m3", T0 + 100)
        return store
    }

    /** The production path: a paged scan sealed into bytes, then read back as records. */
    private class Archived(
        val records: List<BackupRecord>,
        val length: Long,
        val bytes: ByteArray,
    )

    private fun backUp(store: MessageStore): Archived {
        val archive = BackupArchive()
        val sealed = ByteArrayOutputStream()
        val length = archive.write(FakeBackupServer.Inline(store), T0, BackupTier.Free, key, sealed)
        val bytes = sealed.toByteArray()
        val records = checkNotNull(archive.read(length, { ByteArrayInputStream(bytes) }, key)) { "did not read back" }
        return Archived(records, length, bytes)
    }

    private fun identity(record: BackupRecord.Message) = Triple(
        record.conversationId,
        record.senderAci,
        record.timestamp,
    )

    /** The documented boundary's invariants, then a streamed restore into a fresh store that matches the records. */
    private fun assertConsistent(
        name: String,
        archived: Archived,
    ) {
        val records = archived.records
        val conversations = records.filterIsInstance<BackupRecord.Conversation>().map { it.id }.toSet()
        val messages = records.filterIsInstance<BackupRecord.Message>()
        val identities = messages.map(::identity)
        assertEquals(identities.size, identities.toSet().size, "$name: duplicate message identities $identities")
        val orphans = messages.filter { it.conversationId !in conversations }.map(::identity)
        assertEquals(emptyList<Any>(), orphans, "$name: messages naming no archived conversation")
        val keys = identities.toSet()
        val reactions = records.filterIsInstance<BackupRecord.Reaction>()
        val pins = records.filterIsInstance<BackupRecord.Pin>()
        val danglingReactions =
            reactions.filter { Triple(it.conversationId, it.targetAuthorAci, it.targetTimestamp) !in keys }
        val danglingPins = pins.filter { Triple(it.conversationId, it.targetAuthorAci, it.targetTimestamp) !in keys }
        assertEquals(emptyList<Any>(), danglingReactions.map { it.targetTimestamp }, "$name: dangling reactions")
        assertEquals(emptyList<Any>(), danglingPins.map { it.targetTimestamp }, "$name: dangling pins")

        val archive = BackupArchive()
        assertNotNull(archive.toImport(records), "$name: the records do not map to rows")
        val fresh = InMemoryMessageStore()
        val open = { ByteArrayInputStream(archived.bytes) }
        val restored = archive.restore(archived.length, open, key, FakeBackupServer.Inline(fresh))
        assertEquals(ArchiveRestore.Imported(conversations.size, messages.size), restored, "$name: restore $restored")
        val rows = fresh.allConversations().flatMap { fresh.messages(it.id) }
        assertEquals(messages.size, rows.size, "$name: restored messages")
        val restoredReactions = fresh.reactions(rows.map { it.id }).values.sumOf { it.size }
        assertEquals(reactions.size, restoredReactions, "$name: restored reactions")
        assertEquals(pins.size, fresh.allConversations().sumOf { fresh.pins(it.id).size }, "$name: restored pins")
    }

    @Test
    fun `a conversation created mid-scan contributes no message without its conversation record`() {
        val store = ScriptedStore(seeded())
        store.on({ it.kind == "messages" }) { inner ->
            conversation(inner, LATE, OTHER)
            insert(inner, text("late-0", LATE, OTHER, T0 + 50))
            insert(inner, text("late-1", LATE, OTHER, T0 + 51))
        }

        val archived = backUp(store)

        assertEquals(1, store.fired.size, "the mid-scan conversation was never created: ${store.fired}")
        val ids = archived.records.filterIsInstance<BackupRecord.Message>().map { it.conversationId }.toSet()
        assertEquals(setOf(A), ids, "conversations with archived messages")
        assertConsistent("new conversation mid-scan", archived)
    }

    @Test
    fun `deleting reacted-to, pinned and quoted messages mid-scan leaves no dangling reference and blanks the quote`() {
        val store = ScriptedStore(seeded())
        // After m0 (and its reactions) are archived, before m1's page: delete m1-m3, react to and pin m0 and m5.
        store.on({ it.kind == "messages" && it.after?.id == "m0" }) { inner ->
            check(inner.deleteMessages(listOf("m1", "m2", "m3")) == 3) { "delete" }
            inner.putReaction("m0", OTHER, "late")
            inner.putReaction("m5", OTHER, "!")
            inner.putPin(A, "m0", T0 + 101)
            inner.putPin(A, "m5", T0 + 102)
        }

        val archived = backUp(store)

        assertEquals(1, store.fired.size, "the deletion never ran: ${store.fired}")
        val messages = archived.records.filterIsInstance<BackupRecord.Message>()
        assertEquals(listOf(T0, T0 + 4, T0 + 5), messages.map { it.timestamp }, "archived messages")
        val quoting = messages.single { it.timestamp == T0 + 4 }
        assertEquals("", quoting.quote?.text, "the deleted original's text was archived in its quote")
        assertEquals(T0 + 1, quoting.quote?.timestamp, "the quote's reference")
        // m3's pin went with m3; m0's and m5's came after A's pin set was fixed, so the next backup has them.
        val pinned = archived.records.filterIsInstance<BackupRecord.Pin>().map { it.targetTimestamp }
        assertEquals(emptyList<Long>(), pinned, "pins in the archive")
        assertConsistent("deletions mid-scan", archived)
    }

    @Test
    fun `a pin of an archived message survives the scan and one removed mid-scan is dropped`() {
        val store = ScriptedStore(seeded())
        insert(store.inner, text("m6", A, PEER, T0 + 6))
        store.inner.putPin(A, "m0", T0 + 101)
        store.inner.putPin(A, "m6", T0 + 102)
        // m0, m3 and m6 are pinned when A's pin set is fixed; m6's pin is removed before the pins pass reads it.
        store.on({ it.kind == "messages" && it.after?.id == "m4" }) { inner -> inner.removePin(A, "m6") }

        val archived = backUp(store)

        assertEquals(1, store.fired.size, "the unpin never ran: ${store.fired}")
        val pinned = archived.records.filterIsInstance<BackupRecord.Pin>().map { it.targetTimestamp }
        assertEquals(listOf(T0 + 3, T0), pinned, "pins in the archive, in pinned order")
        assertConsistent("unpin mid-scan", archived)
    }

    @Test
    fun `a message added and pinned after its conversation was scanned is not archived as a dangling pin`() {
        val store = ScriptedStore(seeded())
        store.on({ it.kind == "pins" && it.conversationId == A && it.pass == 2 }) { inner ->
            insert(inner, text("m9", A, PEER, T0 + 9))
            inner.putPin(A, "m9", T0 + 99)
        }

        val archived = backUp(store)

        assertEquals(1, store.fired.size, "the late pin never ran: ${store.fired}")
        val pinned = archived.records.filterIsInstance<BackupRecord.Pin>().map { it.targetTimestamp }
        assertEquals(listOf(T0 + 3), pinned, "pins in the archive")
        assertConsistent("late pin", archived)
    }

    @Test
    fun `a message inserted behind the cursor and pinned mid-scan is not archived as a dangling pin`() {
        val store = ScriptedStore(seeded())
        // After m3's page, before m4's: an out-of-order arrival sent before m0 lands behind A's cursor, then is pinned.
        store.on({ it.kind == "messages" && it.after?.id == "m3" }) { inner ->
            insert(inner, text("m-behind", A, PEER, T0 - 1))
            inner.putPin(A, "m-behind", T0 + 103)
        }

        val archived = backUp(store)

        assertEquals(1, store.fired.size, "the behind-cursor insert never ran: ${store.fired}")
        val messages = archived.records.filterIsInstance<BackupRecord.Message>().map { it.timestamp }
        assertEquals((0..5).map { T0 + it }, messages, "the behind-cursor message was scanned")
        val pinned = archived.records.filterIsInstance<BackupRecord.Pin>().map { it.targetTimestamp }
        assertEquals(listOf(T0 + 3), pinned, "pins in the archive")
        assertConsistent("behind-cursor pin", archived)
    }

    @Test
    fun `an unmutated store archives every row and the boundary changes nothing`() {
        val store = seeded()
        conversation(store, LATE, OTHER)
        insert(store, text("late-0", LATE, OTHER, T0 + 50))

        val archived = backUp(store)

        val kinds = archived.records.groupingBy { it::class.simpleName }.eachCount()
        val expected = mapOf("Header" to 1, "Conversation" to 2, "Message" to 7, "Reaction" to 2, "Pin" to 1)
        assertEquals(expected, kinds, "record counts")
        assertEquals(archived.records, BackupArchive().records(store, T0, BackupTier.Free), "paged vs whole records")
        assertConsistent("unmutated", archived)
    }

    @Test
    fun `a restore drops reactions and pins whose target is not archived instead of refusing the archive`() {
        val records =
            listOf(
                BackupRecord.Header(T0, BackupTier.Free),
                BackupRecord.Conversation(A, "direct", PEER, null, A, false, false, 0),
                BackupRecord.Message(A, PEER, T0, "kept", null, "read", null, emptyList()),
                BackupRecord.Reaction(A, T0, PEER, SELF, "+1"),
                BackupRecord.Reaction(A, T0 + 1, PEER, SELF, "gone"),
                BackupRecord.Pin(A, T0 + 1, PEER),
            )
        val archive = BackupArchive()
        val sealed = ByteArrayOutputStream()
        val length = archive.write(records, key, sealed)
        val fresh = InMemoryMessageStore()

        val open = { ByteArrayInputStream(sealed.toByteArray()) }

        val restored = archive.restore(length, open, key, FakeBackupServer.Inline(fresh))

        assertEquals(ArchiveRestore.Imported(1, 1), restored, "restore $restored")
        val rows = fresh.messages(A)
        assertEquals(listOf("kept"), rows.map { it.body }, "restored messages")
        assertEquals(listOf("+1"), fresh.reactions(rows.map { it.id }).values.flatten().map { it.emoji }, "reactions")
        assertTrue(fresh.pins(A).isEmpty(), "a pin of a missing message was restored: ${fresh.pins(A)}")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val A = "conv-a"
        const val LATE = "conv-late"
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
        const val OTHER = "00000000-0000-4000-8000-00000000000c"
    }
}
