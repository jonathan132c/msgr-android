package app.msgr.core.groups

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.content.TypingAction
import app.msgr.core.messaging.EnvelopeType
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.MessagingPrefs
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.TYPING_CLEAR_MS
import app.msgr.core.messaging.TypingScope
import app.msgr.core.messaging.TypingSender
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.groups.GroupCipher
import java.io.File
import java.util.Base64

/**
 * Group typing (MSGR-22.1-ANDROID AC3/AC7) over three members on real libsignal stores, [FakeRelay] and
 * [FakeGroupServer], on a pinned clock: A's group composer produces ONE typing document carrying the group's id
 * through the MSGR-6.2 group send path (GroupSender.send — one PUT /groups/{id}/messages), whose decrypted bytes are
 * docs/content-schema.md's `typing-started-group` vector byte for byte; the 1:1 composer's cadence holds; a member
 * files it under the group's entry, a message from A clears it, and an unknown groupId changes nothing.
 */
class GroupTypingTest {
    private var now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val server = FakeGroupServer(relay)
    private val a = GroupParty(A, relay, clock)
    private val b = GroupParty(B, relay, clock)
    private val c = GroupParty(C, relay, clock)

    private var indicators = true
    private val prefs =
        object : MessagingPrefs {
            override fun typingIndicators() = indicators
        }
    private val produced = mutableListOf<Content.Typing>()
    private val outcomes = mutableListOf<GroupOutcome>()
    private val direct = mutableListOf<Content.Typing>()

    /** A's composer, wired as :app wires it: the group branch through A's own GroupSender. */
    private val composer =
        TypingSender(prefs, clock, sendGroup = ::sendGroup) { _, content -> direct += content }

    private fun sendGroup(
        groupId: String,
        content: Content.Typing,
    ) {
        produced += content
        outcomes += a.sender.send(groupId, content, content.timestamp)
    }

    private fun createGroup(): String {
        val created = a.manager.create(NAME, "", listOf(B, C))
        assertTrue(created is GroupOutcome.Created, "create answered $created")
        listOf(b, c).forEach { it.pump() }
        return (created as GroupOutcome.Created).groupId
    }

    private fun row(groupId: String) = ConversationRow(id = groupId, kind = ConversationKind.Group, title = NAME)

    /** The `typing-started-group` vector's JSON, as docs/content-schema.md publishes it. */
    private fun vector(name: String): String {
        val path = checkNotNull(System.getProperty("msgr.contentSchema")) { "msgr.contentSchema is not set" }
        val fence = Regex("```json vector=$name [^\\n]*\\n(.*?)\\n```", RegexOption.DOT_MATCHES_ALL)
        return checkNotNull(fence.find(File(path).readText(Charsets.UTF_8))) { "no vector $name" }.groupValues[1]
    }

    @Test
    fun `one keystroke produces one started document with the groupId through the group send path, byte for byte`() {
        val groupId = createGroup()
        val batches = server.batches(groupId).size

        composer.onTextChanged(row(groupId), "h")

        assertEquals(listOf(Content.Typing(TypingAction.Started, T0, groupId)), produced, "documents produced")
        assertEquals(listOf<GroupOutcome>(GroupOutcome.Done), outcomes, "group send outcomes")
        assertTrue(direct.isEmpty(), "a group keystroke went 1:1: $direct")
        assertEquals(batches + 1, server.batches(groupId).size, "PUT /groups/{id}/messages batches")
        val wire = server.batches(groupId).last().messages.map { it.content }.toSet().single()
        val cipher = GroupCipher(b.party.protocol, SignalProtocolAddress(A, 1))
        val plaintext = cipher.decrypt(Base64.getDecoder().decode(wire))
        // The published vector, with this group's server-minted id and this clock's time in its two value slots.
        val expected = vector("typing-started-group").replace(VECTOR_GROUP, groupId).replace("$VECTOR_T0", "$T0")
        assertArrayEquals(ContentCodec.pad(expected.toByteArray(Charsets.UTF_8)), plaintext, String(plaintext))
        assertEquals(160, plaintext.size, "padded document length")
    }

    @Test
    fun `the group composer keeps the 1-1 cadence - 9,999 ms silent, 10,000 ms again, stopped on empty and on send`() {
        val groupId = createGroup()
        val group = row(groupId)

        composer.onTextChanged(group, "h")
        now = T0 + 9_999
        composer.onTextChanged(group, "he")
        assertEquals(1, produced.size, "documents by 9,999 ms: $produced")
        now = T0 + 10_000
        composer.onTextChanged(group, "hel")
        now = T0 + 10_500
        composer.onTextChanged(group, "")
        composer.onTextChanged(group, "x")
        composer.onSent(group)

        val started = TypingAction.Started
        val stopped = TypingAction.Stopped
        assertEquals(listOf(started, started, stopped, started, stopped), produced.map { it.action }, "actions")
        assertTrue(produced.all { it.groupId == groupId }, "a document lacks the groupId: $produced")
        assertTrue(outcomes.all { it == GroupOutcome.Done }, "group sends: $outcomes")
    }

    @Test
    fun `nothing is produced with typing_indicators off or for a muted, request or blocked group`() {
        val groupId = createGroup()
        val group = row(groupId)

        indicators = false
        composer.onTextChanged(group, "h")
        indicators = true
        listOf(group.copy(muted = true), group.copy(request = true), group.copy(blocked = true)).forEach {
            composer.onTextChanged(it, "h")
            composer.onSent(it)
        }

        assertTrue(produced.isEmpty() && direct.isEmpty(), "produced $produced / $direct")
    }

    @Test
    fun `a member files the typing under the group's entry, never a row, and A's message clears it`() {
        val groupId = createGroup()

        composer.onTextChanged(row(groupId), "h")

        assertEquals(listOf(ReceiveResult.TypingUpdated), c.pump(), "C processed the typing")
        assertEquals(listOf(A), c.typing.typers(TypingScope.Group(groupId)), "C's group entry")
        assertFalse(c.typing.isTyping(A), "the group typing leaked into A's 1:1 entry at C")
        assertTrue(c.party.messages.messages(groupId).isEmpty(), "a typing document became a row")

        now += 1_000
        assertEquals(GroupOutcome.Done, a.manager.send(groupId, "hello"), "A's text")
        assertTrue(c.pump().single() is ReceiveResult.Stored, "C stored A's text")
        assertEquals(emptyList<String>(), c.typing.typers(TypingScope.Group(groupId)), "entry after A's message")
    }

    /**
     * MSGR-3.21-ANDROID: the relay's push wake reads only the item `type` (MSGR-3.19), so a group typing tagged
     * `ciphertext` reached a backgrounded member as a notifiable message. Started and stopped are separate PUTs, each
     * checked on every member device's item; a group text keeps `ciphertext`; C still processes the retagged envelopes.
     */
    @Test
    fun `group typing started and stopped carry type typing on every item, while a group text stays ciphertext`() {
        val groupId = createGroup()
        val group = row(groupId)

        composer.onTextChanged(group, "h")
        val started = server.batches(groupId).last().messages
        assertEquals(listOf(ReceiveResult.TypingUpdated), c.pump(), "C's handling of the started envelope")
        composer.onTextChanged(group, "")
        val stopped = server.batches(groupId).last().messages
        assertEquals(listOf(ReceiveResult.TypingUpdated), c.pump(), "C's handling of the stopped envelope")

        assertEquals(listOf(TypingAction.Started, TypingAction.Stopped), produced.map { it.action }, "actions")
        assertEquals(setOf(B, C), started.map { it.destinationAci }.toSet(), "started batch recipients")
        assertEquals(listOf(EnvelopeType.TYPING, EnvelopeType.TYPING), started.map { it.type }, "started item types")
        assertEquals(listOf(EnvelopeType.TYPING, EnvelopeType.TYPING), stopped.map { it.type }, "stopped item types")
        assertEquals(emptyList<String>(), c.typing.typers(TypingScope.Group(groupId)), "C's entry after stopped")
        assertTrue(c.party.messages.messages(groupId).isEmpty(), "a typing document became a row")

        now += 1_000
        assertEquals(GroupOutcome.Done, a.manager.send(groupId, "hello"), "A's text")
        val text = server.batches(groupId).last().messages
        assertEquals(listOf(EnvelopeType.CIPHERTEXT, EnvelopeType.CIPHERTEXT), text.map { it.type }, "text types")
        assertTrue(c.pump().single() is ReceiveResult.Stored, "C stored A's text")
    }

    @Test
    fun `a member's group entry clears 15 s after the last started`() {
        val groupId = createGroup()
        composer.onTextChanged(row(groupId), "h")
        c.pump()

        now = T0 + TYPING_CLEAR_MS - 1
        assertEquals(listOf(A), c.typing.typers(TypingScope.Group(groupId)), "entry at 14,999 ms")
        now = T0 + TYPING_CLEAR_MS
        assertEquals(emptyList<String>(), c.typing.typers(TypingScope.Group(groupId)), "entry at 15,000 ms")
    }

    @Test
    fun `a typing with an unknown groupId changes no entry, while the known group's 1-1 copy does`() {
        val groupId = createGroup()
        val before = c.typing.snapshot()

        a.party.sender.send(C, Content.Typing(TypingAction.Started, now, UNKNOWN_GROUP), now)

        assertEquals(listOf(ReceiveResult.Ignored), c.pump(), "C's handling of an unknown groupId")
        assertEquals(before, c.typing.snapshot(), "the typing map changed for an unknown groupId")
        assertTrue(c.party.messages.conversation(UNKNOWN_GROUP) == null, "an unknown groupId opened a conversation")

        a.party.sender.send(C, Content.Typing(TypingAction.Started, now, groupId), now)
        assertEquals(listOf(ReceiveResult.TypingUpdated), c.pump(), "C's handling of the known group's typing")
        assertEquals(mapOf(TypingScope.Group(groupId) to listOf(A)), c.typing.snapshot(), "C's map")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val VECTOR_T0 = 1_700_000_000_000L
        const val VECTOR_GROUP = "5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e"
        const val UNKNOWN_GROUP = "9f9f9f9f-0000-4000-8000-000000000999"
        const val A = "0a000000-0000-4000-8000-00000000000a"
        const val B = "0b000000-0000-4000-8000-00000000000b"
        const val C = "0c000000-0000-4000-8000-00000000000c"
        const val NAME = "Tenants Union"
    }
}
