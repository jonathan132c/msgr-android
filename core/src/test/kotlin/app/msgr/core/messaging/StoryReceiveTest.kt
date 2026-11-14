package app.msgr.core.messaging

import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryJson
import app.msgr.core.content.StoryText
import app.msgr.core.groups.GroupMember
import app.msgr.core.groups.GroupRecord
import app.msgr.core.groups.GroupRole
import app.msgr.core.groups.GroupStatus
import app.msgr.core.stories.StoryReceiver
import app.msgr.core.stories.StoryRules
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import java.util.Base64

/**
 * MSGR-23.2-ANDROID AC3 + AC4's receive half over the [FakeRelay] two-device harness: Mara's real MessageSender
 * encrypts a story under envelope type `story` (its first one a PreKeySignalMessage, read by its bytes), and this
 * device's real MessageReceiver hands it to the StoryReceiver gate. Every refusal is a [ReceiveResult.StoryDropped]
 * the EnvelopeProcessor acknowledges, with nothing stored — not in stories and not as a message row.
 */
class StoryReceiveTest {
    private val now = T
    private val clock = { now }
    private val relay = FakeRelay()
    private val me = Party(ME, relay, clock)
    private val mara = Party(MARA, relay, clock)
    private val processor = EnvelopeProcessor(me.receiver, me.messages, clock)

    /** Mara sends [story]; this device processes what arrived through the EnvelopeProcessor. */
    private fun fromMara(story: Content.Story): List<EnvelopeOutcome> {
        assertEquals(SendResult.Sent, mara.sender.send(ME, story, now), "Mara's send")
        return processArrived()
    }

    private fun processArrived(): List<EnvelopeOutcome> {
        val envelopes = relay.drain(ME, 1)
        envelopes.forEach { assertEquals(EnvelopeType.STORY, it.type, "the envelope's type tag") }
        return envelopes.map { processor.process(it) }
    }

    private fun accepted() = me.messages.directConversation(MARA, now, request = false)

    private fun assertNothingStored(label: String) {
        assertEquals(emptyList<Any>(), me.stories.all(), "$label: stories")
        val rows = me.messages.findDirectConversation(MARA)?.let { me.messages.messages(it.id) }.orEmpty()
        assertEquals(emptyList<MessageRow>(), rows, "$label: message rows")
    }

    @Test
    fun `an accepted contact's story is stored with its 24 h expiry and no message row`() {
        accepted()

        val outcomes = fromMara(TEXT_STORY)

        assertEquals(listOf(EnvelopeOutcome.Ack(ReceiveResult.StoryStored(MARA, T))), outcomes, "outcomes")
        val stored = me.stories.all().single()
        assertEquals(TEXT_STORY.text, stored.text, "text face")
        assertEquals(TEXT_STORY.caption, stored.caption, "caption")
        assertEquals(TEXT_STORY.linkUrl, stored.linkUrl, "link")
        assertEquals(T + StoryRules.LIFETIME_MS, stored.expiresAt, "expires_at = min(timestamp, received) + 24 h")
        assertEquals(false, stored.viewed, "a new story is unviewed")
        assertEquals(emptyList<MessageRow>(), me.messages.messages(accepted().id), "message rows")
    }

    @Test
    fun `a story from a blocked aci is acknowledged and nothing is stored`() {
        accepted()
        me.messages.setBlocked(MARA, true, now)

        val outcomes = fromMara(TEXT_STORY)

        assertEquals(listOf(EnvelopeOutcome.Ack(ReceiveResult.Blocked)), outcomes, "outcomes")
        assertNothingStored("blocked")
    }

    @Test
    fun `a story from a message request conversation is acknowledged and nothing is stored`() {
        me.messages.directConversation(MARA, now, request = true)

        val outcomes = fromMara(TEXT_STORY)

        assertEquals(dropped(StoryRefusal.NotAccepted), outcomes, "outcomes")
        assertNothingStored("request")
    }

    @Test
    fun `a story from a stranger opens no conversation and stores nothing`() {
        val outcomes = fromMara(TEXT_STORY)

        assertEquals(dropped(StoryRefusal.NotAccepted), outcomes, "outcomes")
        assertEquals(null, me.messages.findDirectConversation(MARA), "a conversation was opened")
        assertEquals(emptyList<Any>(), me.stories.all(), "stories")
    }

    @Test
    fun `a story naming a group the sender is not in is acknowledged and nothing is stored`() {
        me.storyGroups.putGroup(group(GroupMember(ME, GroupRole.Admin), GroupMember(JONAS, GroupRole.Member)))

        val outcomes = fromMara(TEXT_STORY.copy(groupId = GROUP))

        assertEquals(dropped(StoryRefusal.NotGroupMember), outcomes, "outcomes")
        assertNothingStored("not a member")
    }

    @Test
    fun `a current member's group story is stored even without a direct conversation`() {
        me.storyGroups.putGroup(group(GroupMember(ME, GroupRole.Admin), GroupMember(MARA, GroupRole.Member)))

        val outcomes = fromMara(TEXT_STORY.copy(groupId = GROUP))

        assertEquals(listOf(EnvelopeOutcome.Ack(ReceiveResult.StoryStored(MARA, T))), outcomes, "outcomes")
        assertEquals(GROUP, me.stories.all().single().groupId, "stored group")
    }

    @Test
    fun `a pending member, a left group and an unknown group are all refused`() {
        me.storyGroups.putGroup(group(GroupMember(ME, GroupRole.Admin), GroupMember(MARA, GroupRole.Pending)))
        val pending = fromMara(TEXT_STORY.copy(groupId = GROUP))
        me.storyGroups.putGroup(group(GroupMember(MARA, GroupRole.Member)).copy(status = GroupStatus.Left))
        val left = fromMara(TEXT_STORY.copy(timestamp = T + 1, groupId = GROUP))
        val unknown = fromMara(TEXT_STORY.copy(timestamp = T + 2, groupId = "another-group"))

        listOf(pending, left, unknown).forEach {
            assertEquals(dropped(StoryRefusal.NotGroupMember), it, "outcomes")
        }
        assertEquals(emptyList<Any>(), me.stories.all(), "stories")
    }

    @Test
    fun `a duplicate author and timestamp is acknowledged and stored once`() {
        accepted()

        fromMara(TEXT_STORY)
        val again = fromMara(TEXT_STORY.copy(caption = "changed"))

        assertEquals(dropped(StoryRefusal.Duplicate), again, "second outcome")
        assertEquals("See you there", me.stories.all().single().caption, "the first story is kept")
    }

    /** AC4: "exactly one of" — the both-text-and-attachment document reaches the receiver and nothing is stored. */
    @Test
    fun `a document carrying both text and attachment is acknowledged and nothing is stored`() {
        accepted()
        fromMara(TEXT_STORY)
        val text = """"text":{"body":"x","background":"#3E6B14","font":"body"}"""
        val attachment = """"attachment":${StoryJson.pointerJson(PHOTO.attachments.single())}"""
        sendRaw("""{"v":1,"kind":"story","timestamp":${T + 5},$text,$attachment}""")

        val outcomes = processArrived()

        assertEquals(dropped(StoryRefusal.Unreadable), outcomes, "outcomes")
        assertEquals(listOf(T), me.stories.all().map { it.timestamp }, "only the earlier valid story is stored")
        assertEquals(emptyList<MessageRow>(), me.messages.messages(accepted().id), "no Unsupported message row")
    }

    @Test
    fun `a story envelope carrying a text is dropped, never stored as a message`() {
        accepted()
        fromMara(TEXT_STORY)
        sendRaw("""{"v":1,"kind":"text","timestamp":${T + 9},"body":"smuggled"}""")

        val outcomes = processArrived()

        assertEquals(dropped(StoryRefusal.Unreadable), outcomes, "outcomes")
        assertEquals(emptyList<MessageRow>(), me.messages.messages(accepted().id), "message rows")
    }

    @Test
    fun `with Stories off an incoming story is acknowledged and dropped`() {
        accepted()
        me.storiesOn = false

        val off = fromMara(TEXT_STORY)
        me.storiesOn = true
        val on = fromMara(TEXT_STORY.copy(timestamp = T + 1))

        assertEquals(dropped(StoryRefusal.SettingOff), off, "while off")
        assertEquals(listOf(EnvelopeOutcome.Ack(ReceiveResult.StoryStored(MARA, T + 1))), on, "back on")
        assertEquals(listOf(T + 1), me.stories.all().map { it.timestamp }, "stories")
    }

    /**
     * MSGR-11.156-ANDROID: the switch flips between the gate's check and the insert (a story that passed enabled()
     * just before the flip and stores after Privacy's clear). The receiver re-reads the switch once the row is in and
     * takes it back out, so nothing outlives the off. Pre-fix this was StoryStored with the row kept for 24 h.
     */
    @Test
    fun `a story stored after the switch turned off between the gate and the insert is removed again`() {
        accepted()
        val reads = mutableListOf<Boolean>()
        val enabled = {
            // On at the gate's check, off by the time anything reads it again: the flip landed during the insert.
            val on = reads.isEmpty()
            reads += on
            on
        }
        val receiver = StoryReceiver(me.stories, me.messages, me.storyGroups, enabled, me.logger)

        val result = receiver.onStory(MARA, TEXT_STORY, now)

        assertEquals(ReceiveResult.StoryDropped(StoryRefusal.SettingOff), result, "result (switch reads $reads)")
        assertEquals(emptyList<Any>(), me.stories.all(), "stories left after the off")
        assertTrue("msgr.stories ${StoryRefusal.SettingOff.event}" in me.logger.lines, "events ${me.logger.lines}")
    }

    @Test
    fun `a story stored while the switch stays on is kept after the re-check`() {
        accepted()
        var reads = 0
        val enabled = {
            reads += 1
            true
        }
        val receiver = StoryReceiver(me.stories, me.messages, me.storyGroups, enabled, me.logger)

        val result = receiver.onStory(MARA, TEXT_STORY, now)

        assertEquals(ReceiveResult.StoryStored(MARA, T), result, "result")
        assertEquals(listOf(T), me.stories.all().map { it.timestamp }, "stories")
        assertEquals(2, reads, "the switch is read at the gate and once more after the insert")
    }

    @Test
    fun `a story whose 24 h are over on arrival is dropped`() {
        accepted()

        val outcomes = fromMara(TEXT_STORY.copy(timestamp = T - StoryRules.LIFETIME_MS))

        assertEquals(dropped(StoryRefusal.Expired), outcomes, "outcomes")
        assertEquals(emptyList<Any>(), me.stories.all(), "stories")
    }

    @Test
    fun `an attachment story keeps its pointer only, and logs carry no content`() {
        accepted()

        fromMara(Content.Story(T, attachment = PHOTO.attachments.single(), caption = "secret caption"))
        fromMara(TEXT_STORY.copy(timestamp = T + 1, groupId = GROUP))

        assertEquals(PHOTO.attachments.single(), me.stories.all().last().attachment, "pointer")
        val lines = me.logger.lines.joinToString("\n")
        listOf("secret caption", "Rally at noon", "example.org", PHOTO.attachments.single().attachmentId).forEach {
            assertTrue(it !in lines, "'$it' reached a log line: $lines")
        }
        assertTrue("msgr.stories story_stored" in me.logger.lines, "events ${me.logger.lines}")
        assertTrue("msgr.stories ${StoryRefusal.NotGroupMember.event}" in me.logger.lines, "events ${me.logger.lines}")
    }

    /** Mara encrypts [json] (padded) to this device under her session and tags it `story`. */
    private fun sendRaw(json: String) {
        val bytes = ContentCodec.pad(json.toByteArray(Charsets.UTF_8))
        val ciphertext = SessionCipher(mara.protocol, SignalProtocolAddress(ME, 1)).encrypt(bytes)
        relay.deliver(
            ME,
            1,
            IncomingEnvelope(
                guid = "raw-${json.hashCode()}",
                type = EnvelopeType.STORY,
                sourceAci = MARA,
                sourceDeviceId = 1,
                timestamp = now,
                content = Base64.getEncoder().encodeToString(ciphertext.serialize()),
            ),
        )
    }

    private fun dropped(reason: StoryRefusal) = listOf(EnvelopeOutcome.Ack(ReceiveResult.StoryDropped(reason)))

    private fun group(vararg members: GroupMember) = GroupRecord(GROUP, revision = 1, members = members.toList())

    private companion object {
        const val T = 1_767_225_600_000L
        const val ME = "00000000-0000-4000-8000-0000000000a1"
        const val MARA = "00000000-0000-4000-8000-0000000000b2"
        const val JONAS = "00000000-0000-4000-8000-0000000000c3"
        const val GROUP = "5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e"

        val TEXT_STORY =
            Content.Story(
                timestamp = T,
                text = StoryText("Rally at noon", "#3E6B14", StoryFont.Display),
                caption = "See you there",
                linkUrl = "https://example.org/rally",
            )

        val PHOTO =
            Content.Attachment(
                T,
                listOf(
                    AttachmentPointer(
                        attachmentId = "5b0e4c1a-2f3d-4e6a-9b8c-7d1e0f2a3b4c",
                        key = ByteArray(32) { 0x11 },
                        nonce = ByteArray(12) { 0x22 },
                        digest = ByteArray(32) { 0x33 },
                        size = 48_213,
                        contentType = "image/jpeg",
                    ),
                ),
            )
    }
}
