package app.msgr.core.messaging

import app.msgr.core.messaging.RawArrival.Companion.OWN
import app.msgr.core.messaging.RawArrival.Companion.PEER
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-3.22-ANDROID regression: a document from this account's OWN other device that this build could not read used to
 * become a body-less "Unsupported message" row in Note to Self — an iOS or desktop linked device writes a group
 * `sentSync` (iOS: kind sentSync with a groupId and no destinationAci; desktop: kind groupSentSync) and account-state
 * documents (readSync, snapshotRequest, ...) that this build had no reader for. Now a group copy of a text is stored in
 * that group as a sent row, every other own-device document this build cannot read is acknowledged and stores nothing,
 * and a PEER's unreadable document is unchanged: one Unsupported row.
 */
class OwnDeviceSyncReceiveTest {
    private val now = 1_800_000_000_000L
    private val arrival = RawArrival { now }

    private fun copy(
        kind: String,
        groupId: String,
        body: String = BODY,
    ) = """{"content":{"body":"$body","kind":"text","timestamp":1800000780000,"v":1},""" +
        """"groupId":"$groupId","kind":"$kind","timestamp":1800000780000,"v":1}"""

    private fun List<ReceiveResult>.names() = map { it::class.simpleName }

    private fun assertNoNoteToSelfRows() {
        assertEquals(emptyList<MessageRow>(), arrival.directRows(OWN), "rows in Note to Self")
    }

    @Test
    fun `a group sent copy from the own tablet in the iOS form stores the text in the group as sent`() {
        val results = arrival.fromTablet(copy("sentSync", arrival.groupId))

        assertEquals(listOf<String?>("Stored"), results.names(), "results $results")
        val row = arrival.groupRows(arrival.groupId).single()
        assertEquals(MessageKind.Text, row.kind, "kind of the group row")
        assertEquals(MessageStatus.Sent, row.status, "status of the group row")
        assertEquals(OWN, row.senderAci, "sender of the group row")
        assertEquals(BODY, row.body, "body of the group row")
        assertEquals(1800000780000, row.sentAt, "sent_at of the group row")
        assertNoNoteToSelfRows()
    }

    @Test
    fun `a group sent copy in the desktop groupSentSync form stores the text in the group as sent`() {
        val results = arrival.fromTablet(copy("groupSentSync", arrival.groupId))

        assertEquals(listOf<String?>("Stored"), results.names(), "results $results")
        val row = arrival.groupRows(arrival.groupId).single()
        assertEquals(MessageKind.Text, row.kind, "kind of the group row")
        assertEquals(MessageStatus.Sent, row.status, "status of the group row")
        assertEquals(BODY, row.body, "body of the group row")
        assertNoNoteToSelfRows()
    }

    @Test
    fun `a group sent copy for a group not on record stores nothing`() {
        val unknown = "11111111-2222-4333-8444-555555555555"

        val results = arrival.fromTablet(copy("sentSync", unknown))

        assertEquals(listOf<String?>("Ignored"), results.names(), "results $results")
        assertNull(arrival.phone.party.messages.conversation(unknown), "a conversation was created for the group")
        assertNoNoteToSelfRows()
    }

    @Test
    fun `a group sent copy of anything but a text stores nothing`() {
        val reaction =
            """{"emoji":"x","kind":"reaction","remove":false,"targetAuthorAci":"$PEER","targetTimestamp":1,""" +
                """"timestamp":2,"v":1}"""
        val json = """{"content":$reaction,"groupId":"${arrival.groupId}","kind":"sentSync","timestamp":2,"v":1}"""

        val results = arrival.fromTablet(json)

        assertEquals(listOf<String?>("Ignored"), results.names(), "results $results")
        assertEquals(emptyList<MessageRow>(), arrival.groupRows(arrival.groupId), "group rows")
        assertNoNoteToSelfRows()
    }

    @Test
    fun `a readSync or snapshotRequest from the own tablet stores no row anywhere`() {
        val documents =
            listOf(
                """{"kind":"readSync","targetAuthorAci":"$PEER","timestamp":5,"timestamps":[1],"type":"read","v":1}""",
                """{"kind":"snapshotRequest","timestamp":6,"v":1}""",
                """{"blocked":true,"kind":"blockSync","peerAci":"$PEER","timestamp":7,"v":1}""",
            )
        for (document in documents) {
            val results = arrival.fromTablet(document)
            assertEquals(listOf<String?>("Ignored"), results.names(), "results $results for $document")
        }

        assertNoNoteToSelfRows()
        assertEquals(emptyList<MessageRow>(), arrival.directRows(PEER), "rows for the peer")
    }

    @Test
    fun `an unreadable document from a peer still stores one Unsupported row`() {
        val results = arrival.fromPeer("""{"kind":"snapshotRequest","timestamp":6,"v":1}""")

        assertEquals(listOf<String?>("Unsupported"), results.names(), "results $results")
        val rows = arrival.directRows(PEER).filter { it.kind == MessageKind.Unsupported }
        assertEquals(1, rows.size, "Unsupported rows in the peer's conversation")
        assertNull(rows.single().body, "an Unsupported row keeps no body")
        assertNoNoteToSelfRows()
    }

    @Test
    fun `diagnostics log only closed event names and never a body or the peer's kind string`() {
        val read =
            """{"kind":"readSync","targetAuthorAci":"$PEER","timestamp":5,"timestamps":[1],"type":"read","v":1}"""
        arrival.fromTablet(read)
        arrival.fromPeer("""{"body":7,"kind":"text","timestamp":6,"v":1}""")
        arrival.fromPeer("""{"kind":"forged\nevent_x","timestamp":6,"v":1}""")
        arrival.fromPeer("""{"timestamp":6,"v":1}""")
        arrival.fromTablet(copy("sentSync", arrival.groupId, body = "plain words"))

        val lines = arrival.phone.party.logger.lines
        val relevant = lines.filter { "unsupported" in it || "own_sync" in it }
        assertEquals(
            listOf(
                "msgr.receive own_sync_unreadable_ignored",
                "msgr.receive content_unsupported",
                "msgr.receive content_unsupported_text",
                "msgr.receive content_unsupported",
                "msgr.receive content_unsupported_unknown",
                "msgr.receive content_unsupported",
                "msgr.receive content_unsupported_none",
            ),
            relevant,
            "unsupported / own-sync events in order: $lines",
        )
        val leaked = lines.filter { "plain words" in it || "forged" in it || "event_x" in it || "readSync" in it }
        assertFalse(leaked.isNotEmpty(), "a body or the peer's own kind string was logged: $leaked")
        assertTrue(lines.isNotEmpty(), "the logger saw nothing at all")
    }

    private companion object {
        const val BODY = "see you at 7"
    }
}
