package app.msgr.core.conversation

import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.time.ZoneId

class ConversationFormatTest {
    private val zone = ZoneId.of("Europe/London")
    private val format = ConversationFormat(zone)
    private val at1402 = LocalDateTime.of(2026, 3, 2, 14, 2).atZone(zone).toInstant().toEpochMilli()

    private fun outgoing(
        status: MessageStatus,
        editedAt: Long? = null,
    ) = MessageRow(
        id = "m",
        conversationId = "c",
        senderAci = "self",
        sentAt = at1402,
        body = "b",
        status = status,
        editedAt = editedAt,
    )

    @Test
    fun `the outgoing meta line is edited, time and status`() {
        assertEquals("Edited · 14:02 · Read", format.outgoingMeta(outgoing(MessageStatus.Read, at1402 + 1)), "edited")
        assertEquals("14:02 · Sent", format.outgoingMeta(outgoing(MessageStatus.Sent)), "sent")
        assertEquals("14:02 · Delivered", format.outgoingMeta(outgoing(MessageStatus.Delivered)), "delivered")
        assertEquals("14:02 · Sending", format.outgoingMeta(outgoing(MessageStatus.Sending)), "sending")
        assertEquals("Not sent · tap to retry", format.outgoingMeta(outgoing(MessageStatus.Failed)), "failed")
    }

    /** MSGR-5.6-ANDROID: an incoming bubble the sender edited says so before its time. */
    @Test
    fun `the incoming meta line is the time, prefixed Edited once edited`() {
        val incoming = outgoing(MessageStatus.Delivered).copy(senderAci = "peer")

        assertEquals("14:02", format.incomingMeta(incoming), "unedited")
        assertEquals("Edited · 14:02", format.incomingMeta(incoming.copy(editedAt = at1402 + 1)), "edited")
    }

    @Test
    fun `times are HH mm in the injected zone`() {
        assertEquals("14:02", format.time(at1402), "London")
        assertEquals("09:02", ConversationFormat(ZoneId.of("America/New_York")).time(at1402), "New York")
    }

    @Test
    fun `timer labels use the largest exact unit`() {
        val labels =
            mapOf(
                604_800 to "1 week",
                1_209_600 to "2 weeks",
                86_400 to "1 day",
                172_800 to "2 days",
                3_600 to "1 hour",
                28_800 to "8 hours",
                300 to "5 minutes",
                30 to "30 seconds",
                1 to "1 second",
                0 to "off",
            )

        labels.forEach { (seconds, label) ->
            assertEquals(label, ConversationFormat.timerLabel(seconds), "$seconds s")
        }
    }

    private fun utcMillis(
        hour: Int,
        minute: Int,
        second: Int = 0,
        nano: Int = 0,
    ) = LocalDateTime.of(2026, 12, 3, hour, minute, second, nano).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()

    /** MSGR-11.262-ANDROID: the wait until the label's "Today" changes is counted to the local midnight. */
    @Test
    fun `the wait to the next local midnight is exact and never zero`() {
        val utc = ConversationFormat(ZoneId.of("UTC"))

        assertEquals(60_000L, utc.millisUntilNextDay(utcMillis(23, 59)), "23:59:00")
        assertEquals(1L, utc.millisUntilNextDay(utcMillis(23, 59, 59, 999_000_000)), "23:59:59.999")
        assertEquals(86_400_000L, utc.millisUntilNextDay(utcMillis(0, 0)), "exactly 00:00:00.000 is a whole day")
    }

    @Test
    fun `the label day changes at local midnight and not before`() {
        val utc = ConversationFormat(ZoneId.of("UTC"))
        val lastMilli = utc.labelDay(utcMillis(23, 59, 59, 999_000_000))
        val midnight = utc.labelDay(utcMillis(0, 0) + 86_400_000L)

        assertEquals(lastMilli + 1, midnight, "23:59:59.999 is day $lastMilli, the next 00:00:00.000 is day $midnight")
        assertEquals(utc.labelDay(utcMillis(0, 0)), lastMilli, "00:00 and 23:59:59.999 share a day")
    }

    @Test
    fun `a daylight saving day ends at its own midnight`() {
        val london = ConversationFormat(ZoneId.of("Europe/London"))
        val springForward = LocalDateTime.of(2026, 3, 29, 0, 30).atZone(zone).toInstant().toEpochMilli()
        val fallBack = LocalDateTime.of(2026, 10, 25, 0, 30).atZone(zone).toInstant().toEpochMilli()

        assertEquals(22.5 * 3_600_000, london.millisUntilNextDay(springForward).toDouble(), "the 23-hour day")
        assertEquals(24.5 * 3_600_000, london.millisUntilNextDay(fallBack).toDouble(), "the 25-hour day")
    }

    @Test
    fun `the first name is the first word of the title`() {
        assertEquals("Mara", ConversationFormat.firstName("Mara Okafor"), "two words")
        assertEquals("Dad", ConversationFormat.firstName(" Dad "), "one word")
        assertEquals("", ConversationFormat.firstName(""), "empty")
    }
}
