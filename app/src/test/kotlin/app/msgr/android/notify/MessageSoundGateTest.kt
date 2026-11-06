package app.msgr.android.notify

import app.msgr.android.messaging.AttachmentSendOutcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-20.1-ANDROID's rules, with no player: which arrivals and sends may sound, and the one-second incoming window.
 * The suppression matrix mirrors InAppBannerGate's (lock, mute, muted group mention) minus the screen — the open
 * conversation still sounds — plus the ringer.
 */
class MessageSoundGateTest {
    private fun incoming(
        ringerNormal: Boolean = true,
        locked: Boolean = false,
        muted: Boolean = false,
        isGroup: Boolean = false,
        mentionsSelf: Boolean = false,
    ) = MessageSoundGate.incoming(ringerNormal, locked, muted, isGroup, mentionsSelf)

    @Test
    fun `an unmuted message with the ringer on normal and the app unlocked sounds`() {
        assertTrue(incoming(), "direct")
        assertTrue(incoming(isGroup = true), "group")
    }

    @Test
    fun `a muted direct conversation is silent`() {
        assertFalse(incoming(muted = true), "muted direct")
        assertFalse(incoming(muted = true, mentionsSelf = true), "muted direct, mention flag ignored")
    }

    @Test
    fun `a muted group sounds only for a mention of this user`() {
        assertTrue(incoming(muted = true, isGroup = true, mentionsSelf = true), "muted group, mentioned")
        assertFalse(incoming(muted = true, isGroup = true, mentionsSelf = false), "muted group, not mentioned")
    }

    @Test
    fun `the ringer on silent or vibrate silences every tone`() {
        assertFalse(incoming(ringerNormal = false), "incoming")
        assertFalse(incoming(ringerNormal = false, muted = true, isGroup = true, mentionsSelf = true), "mention")
        assertFalse(MessageSoundGate.outgoingText(ringerNormal = false, "hi", editing = false), "outgoing text")
        assertFalse(
            MessageSoundGate.outgoingAttachment(ringerNormal = false, AttachmentSendOutcome.Queued),
            "outgoing attachment",
        )
    }

    @Test
    fun `nothing sounds while the app lock requires authentication`() {
        assertFalse(incoming(locked = true), "locked")
        assertFalse(incoming(locked = true, muted = true, isGroup = true, mentionsSelf = true), "locked mention")
    }

    @Test
    fun `the incoming window folds a tone strictly inside one second of the last one`() {
        assertFalse(MessageSoundGate.coalesced(lastPlayedAt = null, now = 0), "first tone")
        assertTrue(MessageSoundGate.coalesced(lastPlayedAt = 5_000, now = 5_000), "same instant")
        assertTrue(MessageSoundGate.coalesced(lastPlayedAt = 5_000, now = 5_999), "999 ms later: window still open")
        assertFalse(MessageSoundGate.coalesced(lastPlayedAt = 5_000, now = 6_000), "1,000 ms later: window expired")
        assertEquals(1_000L, MessageSoundGate.INCOMING_WINDOW_MS, "window")
    }

    @Test
    fun `a non-empty text sounds, an empty one or an edit's save does not`() {
        assertTrue(MessageSoundGate.outgoingText(ringerNormal = true, "hi", editing = false), "text")
        assertFalse(MessageSoundGate.outgoingText(ringerNormal = true, "", editing = false), "empty")
        assertFalse(MessageSoundGate.outgoingText(ringerNormal = true, "  \n ", editing = false), "blank")
        assertFalse(MessageSoundGate.outgoingText(ringerNormal = true, "fixed", editing = true), "edit")
    }

    @Test
    fun `only an attachment send that reached the outbox sounds`() {
        val sounds =
            AttachmentSendOutcome.entries.associateWith { MessageSoundGate.outgoingAttachment(ringerNormal = true, it) }

        assertEquals(
            mapOf(
                AttachmentSendOutcome.Queued to true,
                AttachmentSendOutcome.TooLarge to false,
                AttachmentSendOutcome.Failed to false,
            ),
            sounds,
            "per outcome",
        )
    }
}
