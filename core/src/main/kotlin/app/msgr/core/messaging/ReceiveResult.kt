package app.msgr.core.messaging

import app.msgr.core.content.Content

/** What [MessageReceiver.process] did with one envelope; a value, never an exception, carrying no content. */
sealed interface ReceiveResult {
    /**
     * A text or attachment message was stored as message [messageId]. [startedCountdown] is true when storing it
     * started a disappearing-message countdown — a timed row read on arrival (its conversation on screen), or a synced
     * outgoing one — so :app wakes the expiry job for exactly those, not for every arrival (MSGR-11.26-ANDROID).
     * Required, not defaulted: a store path that forgot it would quietly leave a countdown unheard.
     */
    data class Stored(
        val messageId: String,
        val startedCountdown: Boolean,
    ) : ReceiveResult

    /** The envelope repeated a message already stored; nothing changed. */
    data object Duplicate : ReceiveResult

    /** A receipt moved [rows] of this device's own messages forward. */
    data class StatusAdvanced(
        val rows: Int,
    ) : ReceiveResult

    /** The peer's typing flag was set or cleared. */
    data object TypingUpdated : ReceiveResult

    /** The conversation's disappearing-message timer changed (and a timer row was stored). */
    data object TimerUpdated : ReceiveResult

    /**
     * A group's key, roster or sender key was applied (MSGR-6.2-ANDROID: a groupKey or senderKeyDistribution
     * document); no message row was stored.
     */
    data object GroupUpdated : ReceiveResult

    /**
     * MSGR-33.13-ANDROID: a groupDisband was confirmed by GET /groups/{id} answering 404, and the group was wiped from
     * this device — conversation, messages, keys, files and notifications. Nothing was stored, nothing is notified.
     */
    data object GroupWiped : ReceiveResult

    /**
     * A private nickname change from this account's own device was applied (MSGR-18.4-ANDROID: a `nicknameSync`
     * newer than the stored one); no message row was stored.
     */
    data object NicknameUpdated : ReceiveResult

    /**
     * A screenshotPolicy (MSGR-33.9-ANDROID) changed a direct chat's stored requirement — the peer's, or this
     * account's own through a sentSync. Never a notification candidate; the system row, if any, is stored already.
     */
    data object ScreenshotPolicyUpdated : ReceiveResult

    /** A screenshotLock (MSGR-33.9-ANDROID) updated one of the peer's devices' reported lock state; no row. */
    data object ScreenshotLockUpdated : ReceiveResult

    /** An unreadable document was stored as "Unsupported message" row [messageId]. */
    data class Unsupported(
        val messageId: String,
    ) : ReceiveResult

    /** Valid but not for this device to act on (e.g. a sentSync from someone else); nothing stored. */
    data object Ignored : ReceiveResult

    /**
     * A reaction, edit or pin (MSGR-5.6-ANDROID) changed message [messageId] — its reactions, body or pinned state.
     */
    data class MessageChanged(
        val messageId: String,
    ) : ReceiveResult

    /**
     * MSGR-19.4-ANDROID: peer [reactorAci]'s reaction newly set or changed its emoji on message [messageId], which THIS
     * account authored — the one reaction :app may raise a notification for. A replayed identical emoji, a remove, a
     * reaction to someone else's message and this account's own reactions stay [MessageChanged] (or are ignored), so
     * nothing re-notifies. Ids only, never the emoji. Both fields required: a path that forgot the reactor could not
     * re-check "never for the user's own reaction".
     */
    data class ReactionStored(
        val messageId: String,
        val reactorAci: String,
    ) : ReceiveResult

    /**
     * A reaction, edit or pin that does not apply (MSGR-5.6-ANDROID): an unknown target, an edit from someone other
     * than the author or past 24 h. Dropped — nothing stored, nothing queued for later — and logged as an event only.
     */
    data object Dropped : ReceiveResult

    /**
     * The sender is blocked (MSGR-5.6-ANDROID): the envelope was dropped BEFORE decryption — no session state moved,
     * nothing was stored — and [EnvelopeProcessor] records the guid so it is acknowledged like any handled envelope.
     */
    data object Blocked : ReceiveResult

    /**
     * A call signaling message (MSGR-8.2-ANDROID) from [peerAci], whose conversation exists and is not a request:
     * nothing is stored — the caller hands [call] to its call state machine. The one result that carries content,
     * because signaling is acted on at once and never persisted; its toString prints no SDP or candidate.
     */
    data class CallSignal(
        val peerAci: String,
        val call: Content.Call,
    ) : ReceiveResult {
        override fun toString(): String = "CallSignal(call=$call)"
    }

    /**
     * A story (MSGR-23.2-ANDROID) from [authorAci] posted at [timestamp] was stored in the stories table — never as a
     * message row. Carries ids only, no content.
     */
    data class StoryStored(
        val authorAci: String,
        val timestamp: Long,
    ) : ReceiveResult

    /**
     * A story envelope (MSGR-23.2-ANDROID) acknowledged and dropped before anything was stored, for [reason]: the
     * [EnvelopeProcessor] records its guid like any handled envelope, so it is acknowledged and never redelivered.
     */
    data class StoryDropped(
        val reason: StoryRefusal,
    ) : ReceiveResult

    /** libsignal could not decrypt it; nothing is stored here ([EnvelopeProcessor] records the guid quarantined). */
    data class DecryptFailed(
        val reason: DecryptFailure,
    ) : ReceiveResult
}

/**
 * Decrypts and applies one envelope (MSGR-3.7-ANDROID): the seam [EnvelopeProcessor] calls, which [MessageReceiver]
 * implements and tests replace to count decrypts.
 */
fun interface EnvelopeReceiver {
    /** Decrypts [envelope] and applies its content; never returns before the effect is stored. */
    fun process(envelope: IncomingEnvelope): ReceiveResult
}

/** Why an envelope did not decrypt. */
enum class DecryptFailure {
    /** No sender (sealed sender is not supported), not base64, or not a libsignal message. */
    Malformed,

    /** The ratchet already consumed this message's key: a replay. */
    Duplicate,

    /** The sender's identity key changed and is not trusted. */
    UntrustedIdentity,

    /** A SignalMessage for a session this device does not have. */
    NoSession,

    /** Any other libsignal refusal (bad MAC, unknown pre-key id, invalid key). */
    Invalid,
}

/** Why a story envelope was acknowledged and dropped (MSGR-23.2-ANDROID); each logs as its [event] name only. */
enum class StoryRefusal(
    val event: String,
) {
    /** Privacy's Stories switch is off: incoming stories are acknowledged and dropped. */
    SettingOff("story_dropped_setting_off"),

    /** No accepted (not a request), unblocked direct conversation with the author, and no group named. */
    NotAccepted("story_dropped_not_accepted"),

    /** The document names a group this device does not hold, has left, or the author is not an active member of. */
    NotGroupMember("story_dropped_not_group_member"),

    /** A story with the same (author_aci, timestamp) is already stored. */
    Duplicate("story_dropped_duplicate"),

    /** The document is not a readable story — e.g. both text and attachment — or a story envelope held another kind. */
    Unreadable("story_dropped_unreadable"),

    /** Its 24 h were already over when it arrived, so it would never render. */
    Expired("story_dropped_expired"),

    /** No story store is wired into this receiver. */
    Unwired("story_dropped_unwired"),
}

/**
 * The story half of receiving (MSGR-23.2-ANDROID), implemented by app.msgr.core.stories.StoryReceiver: the acceptance
 * gate and the stories table. A seam so the 1:1 receiver stays the one dispatch, as [GroupInbound] is.
 */
fun interface StoryInbound {
    /** [sourceAci] sent [story], decrypted at [now]: stored as [ReceiveResult.StoryStored] or dropped. */
    fun onStory(
        sourceAci: String,
        story: Content.Story,
        now: Long,
    ): ReceiveResult
}

/**
 * The group half of receiving (MSGR-6.2-ANDROID), implemented by app.msgr.core.groups.GroupReceiver: [MessageReceiver]
 * hands it every envelope tagged with a group id (a sender-key message) and the two group documents that arrive 1:1.
 * A seam so the 1:1 receiver stays the one dispatch and the group rules live in their own package.
 */
interface GroupInbound {
    /** Decrypts a group-tagged [envelope] with the sender's sender key and stores what it says. */
    fun onGroupEnvelope(envelope: IncomingEnvelope): ReceiveResult

    /** [sourceAci] sent a group's key and revision 1:1. */
    fun onGroupKey(
        sourceAci: String,
        document: Content.GroupKey,
    ): ReceiveResult

    /** Device [sourceDeviceId] of [sourceAci] sent its sender key for a group 1:1. */
    fun onSenderKeyDistribution(
        sourceAci: String,
        sourceDeviceId: Int,
        document: Content.SenderKeyDistribution,
    ): ReceiveResult

    /**
     * MSGR-22.1-ANDROID: [sourceAci] sent a typing document carrying a groupId 1:1, received at [at]. Applied to that
     * group's entry only when the group is on record and [sourceAci] is an active member; otherwise nothing changes.
     */
    fun onGroupTyping(
        sourceAci: String,
        document: Content.Typing,
        at: Long,
    ): ReceiveResult = ReceiveResult.Ignored

    /**
     * MSGR-33.13-ANDROID: [sourceAci] says group [document] was disbanded. Never acted on alone: the group half
     * confirms with GET /groups/{id} and wipes only on 404. It never creates or touches a 1:1 conversation or request.
     */
    fun onGroupDisband(
        sourceAci: String,
        document: Content.GroupDisband,
    ): ReceiveResult = ReceiveResult.Ignored

    /**
     * MSGR-3.22-ANDROID: this account's OWN other device sent [text] to group [groupId] (already checked to come from
     * the own aci). Stored as an outgoing, sent row in that group's conversation — only for a group on record that this
     * account is an active member of; any other group is [ReceiveResult.Ignored] with nothing created.
     */
    fun onGroupSentSync(
        groupId: String,
        text: Content.Text,
        now: Long,
        guid: String,
    ): ReceiveResult = ReceiveResult.Ignored
}
