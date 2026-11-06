package app.msgr.android.notify

import app.msgr.android.messaging.AttachmentSendOutcome
import app.msgr.core.messaging.EnvelopeOutcome
import app.msgr.core.messaging.ReceiveResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-20.1-ANDROID with a fake player on a pinned clock: one incoming tone per arrival, five arrivals inside one
 * second play one, the window expiring at exactly 1,000 ms; mute, ringer and app lock silence it; the outgoing tone
 * plays exactly once per send, never for an empty composer, an edit's save, a refused attachment or a delivery
 * receipt.
 */
class MessageSoundsTest {
    private class RecordingOutput : MessageSoundOutput {
        var incoming = 0
        var outgoing = 0

        override fun incoming() {
            incoming++
        }

        override fun outgoing() {
            outgoing++
        }
    }

    private val output = RecordingOutput()
    private var now = 10_000L
    private var ringerNormal = true
    private val player = MessageSoundPlayer(output, ringerNormal = { ringerNormal }, now = { now })

    private fun arrival(
        muted: Boolean = false,
        isGroup: Boolean = false,
        mentionsSelf: Boolean = false,
        locked: Boolean = false,
    ) = player.incoming(muted, isGroup, mentionsSelf, locked)

    @Test
    fun `a message from Mara plays the incoming tone exactly once`() {
        assertTrue(arrival(), "played")

        assertEquals(1, output.incoming, "incoming plays")
        assertEquals(0, output.outgoing, "outgoing plays")
    }

    @Test
    fun `five messages within one second play one incoming tone`() {
        listOf(0L, 200L, 400L, 700L, 999L).forEach { offset ->
            now = 10_000L + offset
            arrival()
        }

        assertEquals(1, output.incoming, "incoming plays for five arrivals in 999 ms")
    }

    @Test
    fun `the window is measured from the last tone played and expires at 1,000 ms`() {
        arrival()
        now += 999
        assertFalse(arrival(), "999 ms later the window is still open")
        assertEquals(1, output.incoming, "plays after 999 ms")

        now += 1
        assertTrue(arrival(), "1,000 ms after the first tone the window expired")
        assertEquals(2, output.incoming, "plays after 1,000 ms")

        now += 500
        assertFalse(arrival(), "500 ms after the second tone")
        assertEquals(2, output.incoming, "plays after the folded third arrival")
    }

    @Test
    fun `a silenced arrival neither plays nor opens a window`() {
        assertFalse(arrival(muted = true), "muted direct")
        assertFalse(arrival(locked = true), "app locked")
        ringerNormal = false
        assertFalse(arrival(), "ringer silent or vibrate")
        assertEquals(0, output.incoming, "plays while silenced")

        ringerNormal = true
        assertTrue(arrival(), "the next allowed arrival in the same instant")
        assertEquals(1, output.incoming, "plays once allowed")
    }

    @Test
    fun `a muted group mentioning this user still sounds`() {
        assertTrue(arrival(muted = true, isGroup = true, mentionsSelf = true), "mentioned")
        assertEquals(1, output.incoming, "incoming plays")
    }

    @Test
    fun `each non-empty text send plays the outgoing tone exactly once, never coalesced`() {
        assertTrue(player.sentText("hello", editing = false), "first send")
        assertTrue(player.sentText("again", editing = false), "second send in the same instant")

        assertEquals(2, output.outgoing, "outgoing plays for two sends")
        assertEquals(0, output.incoming, "incoming plays")
    }

    @Test
    fun `an empty composer or an edit's save plays nothing`() {
        assertFalse(player.sentText("", editing = false), "empty")
        assertFalse(player.sentText("   ", editing = false), "blank")
        assertFalse(player.sentText("fixed typo", editing = true), "edit")

        assertEquals(0, output.outgoing, "outgoing plays")
    }

    @Test
    fun `a queued attachment plays once, a refused one never`() {
        AttachmentSendOutcome.entries.forEach(player::sentAttachment)

        assertEquals(1, output.outgoing, "outgoing plays for Queued, TooLarge and Failed")
    }

    @Test
    fun `the later delivery receipt plays nothing`() {
        player.sentText("hello", editing = false)
        val receipt = EnvelopeOutcome.Ack(ReceiveResult.StatusAdvanced(1))

        // The incoming path (InAppBannerFeed.offer) starts with this candidacy: a receipt never reaches the player.
        assertNull(NotificationGate.candidate(receipt, foreground = false), "receipt candidacy")
        assertEquals(1, output.outgoing, "outgoing plays after the receipt")
        assertEquals(0, output.incoming, "incoming plays after the receipt")
    }

    @Test
    fun `the player prints nothing it was given`() {
        assertEquals("MessageSoundPlayer", player.toString(), "toString")
    }
}
