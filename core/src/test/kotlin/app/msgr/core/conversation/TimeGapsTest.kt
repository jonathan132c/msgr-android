package app.msgr.core.conversation

import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** MSGR-34.1-ANDROID AC1: the spacing rule between two consecutive messages, on plain epoch milliseconds. */
class TimeGapsTest {
    private val start = 1_000_000_000_000L
    private val self = "00000000-0000-4000-8000-0000000000a0"
    private val peer = "00000000-0000-4000-8000-0000000000b0"

    private fun after(
        minutes: Int = 0,
        seconds: Int = 0,
        millis: Int = 0,
    ): Long = start + minutes * 60_000L + seconds * 1_000L + millis

    private fun gap(sentAt: Long): TimeGap = TimeGaps.between(start, sentAt)

    @Test
    fun `19 minutes 59 seconds keeps the default spacing and no label`() {
        val g = gap(after(minutes = 19, seconds = 59))
        assertEquals(TimeGap.Default, g, "19:59 gave $g")
        assertNull(g.dp, "the default carries no size of its own, got ${g.dp}")
        assertFalse(g.labelled, "19:59 must not be labelled")
    }

    @Test
    fun `exactly 20 minutes is a 12 dp gap with no label`() {
        val g = gap(after(minutes = 20))
        assertEquals(12, g.dp, "20:00 gave $g")
        assertFalse(g.labelled, "20:00 must not be labelled")
    }

    @Test
    fun `exactly 2 hours is still a 12 dp gap with no label`() {
        val g = gap(after(minutes = 120))
        assertEquals(12, g.dp, "2:00:00 gave $g")
        assertFalse(g.labelled, "2:00:00 must not be labelled")
    }

    @Test
    fun `2 hours 1 second is a 20 dp gap with a label`() {
        val g = gap(after(minutes = 120, seconds = 1))
        assertEquals(20, g.dp, "2:00:01 gave $g")
        assertTrue(g.labelled, "2:00:01 must be labelled")
    }

    @Test
    fun `the first message of a conversation is labelled`() {
        val g = TimeGaps.between(null as Long?, start)
        assertTrue(g.labelled, "no previous message gave $g")
        assertEquals(20, g.dp, "no previous message gave $g")
    }

    @Test
    fun `one millisecond either side of each threshold`() {
        assertEquals(TimeGap.Default, gap(after(minutes = 20) - 1), "20:00 - 1 ms")
        assertEquals(TimeGap.Wide, gap(after(minutes = 20) + 1), "20:00 + 1 ms")
        assertEquals(TimeGap.Wide, gap(after(minutes = 120) - 1), "2:00:00 - 1 ms")
        assertEquals(TimeGap.Labelled, gap(after(minutes = 120) + 1), "2:00:00 + 1 ms")
    }

    @Test
    fun `a message stamped before its predecessor keeps the default spacing`() {
        val g = gap(start - 5 * 60_000L)
        assertEquals(TimeGap.Default, g, "a skewed clock 5 minutes back gave $g")
    }

    @Test
    fun `no message kind or direction changes the outcome`() {
        val cases =
            listOf(
                after(minutes = 19, seconds = 59),
                after(minutes = 20),
                after(minutes = 120),
                after(minutes = 120, seconds = 1),
            )
        val senders = listOf(self, peer)
        val combinations =
            MessageKind.entries.flatMap { kind ->
                senders.flatMap { previousSender -> senders.map { sender -> Triple(kind, previousSender, sender) } }
            }
        for ((kind, previousSender, sender) in combinations) {
            val previous = row("p", previousSender, start, kind)
            for (sentAt in cases) {
                val actual = TimeGaps.between(previous, row("m", sender, sentAt, kind))
                assertEquals(
                    gap(sentAt),
                    actual,
                    "kind=$kind previous=${previousSender == self} sender=${sender == self} " +
                        "sentAt=+${sentAt - start} ms gave $actual",
                )
            }
            val first = TimeGaps.between(null as MessageRow?, row("m", sender, start, kind))
            assertEquals(TimeGap.Labelled, first, "kind=$kind first message gave $first")
        }
    }

    private fun row(
        id: String,
        sender: String,
        sentAt: Long,
        kind: MessageKind,
    ) = MessageRow(id = id, conversationId = "c", senderAci = sender, sentAt = sentAt, kind = kind)
}
