package app.msgr.android.notify

import app.msgr.android.messaging.AttachmentSendOutcome

/**
 * When the in-app message tones play (MSGR-20.1-ANDROID), free of Android types so every rule is a plain JVM test
 * (MessageSoundGateTest), beside [InAppBannerGate] rather than inside it: the banner hides itself over the open
 * conversation, the sound does not. Takes no message text, guid or sender, so there is nothing here to log.
 */
internal object MessageSoundGate {
    /** A drain of several messages inside this window plays one incoming tone, measured from the last one played. */
    const val INCOMING_WINDOW_MS = 1_000L

    /**
     * True when a received message may play the incoming tone: only with the ringer on normal ([ringerNormal]), never
     * while the app lock requires authentication ([locked]), and never for a muted conversation — except a muted
     * GROUP's message that mentions this user, the same exception the banner makes. Deliberately no screen input: the
     * conversation on top of the back stack still sounds, banner or not.
     */
    fun incoming(
        ringerNormal: Boolean,
        locked: Boolean,
        muted: Boolean,
        isGroup: Boolean,
        mentionsSelf: Boolean,
    ): Boolean = when {
        !ringerNormal -> false
        locked -> false
        muted -> isGroup && mentionsSelf
        else -> true
    }

    /**
     * True when an incoming tone at [now] falls inside the window of the last one played at [lastPlayedAt] (null:
     * none yet) and is therefore folded into it: strictly below [INCOMING_WINDOW_MS] later.
     */
    fun coalesced(
        lastPlayedAt: Long?,
        now: Long,
    ): Boolean = lastPlayedAt != null && now - lastPlayedAt < INCOMING_WINDOW_MS

    /**
     * True when Send hands a text to the outbox: a non-blank [body] (trimmed, as onSend sends it) that is not the save
     * of an edit ([editing]). Never with the ringer off normal.
     */
    fun outgoingText(
        ringerNormal: Boolean,
        body: String,
        editing: Boolean,
    ): Boolean = ringerNormal && !editing && body.isNotBlank()

    /**
     * True when an attachment send reached the outbox ([AttachmentSendOutcome.Queued]); a refused one (too large, or
     * failed before the enqueue) stays silent. Never with the ringer off normal.
     */
    fun outgoingAttachment(
        ringerNormal: Boolean,
        outcome: AttachmentSendOutcome,
    ): Boolean = ringerNormal && outcome == AttachmentSendOutcome.Queued
}
