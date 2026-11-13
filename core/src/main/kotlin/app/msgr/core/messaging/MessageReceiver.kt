package app.msgr.core.messaging

import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.CallMessageType
import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.content.ReceiptType
import app.msgr.core.log.Logger
import app.msgr.core.profile.NicknameStore
import app.msgr.core.profile.ProfileKey
import app.msgr.core.store.IdentityVerificationStore
import org.signal.libsignal.protocol.DuplicateMessageException
import org.signal.libsignal.protocol.InvalidKeyException
import org.signal.libsignal.protocol.InvalidKeyIdException
import org.signal.libsignal.protocol.InvalidMessageException
import org.signal.libsignal.protocol.InvalidVersionException
import org.signal.libsignal.protocol.LegacyMessageException
import org.signal.libsignal.protocol.NoSessionException
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.UntrustedIdentityException
import org.signal.libsignal.protocol.message.PreKeySignalMessage
import org.signal.libsignal.protocol.message.SignalMessage
import org.signal.libsignal.protocol.state.SignalProtocolStore
import java.util.Base64
import java.util.UUID

/**
 * Decrypts and applies one incoming envelope (MSGR-3.6-ANDROID). A [EnvelopeType.PREKEY] envelope is a
 * PreKeySignalMessage; a `call` (MSGR-8.2-ANDROID) or `typing` (MSGR-3.19-ANDROID) envelope is either, by its bytes;
 * every other type is a SignalMessage (iOS tags everything it sends as ciphertext). Then, by
 * content kind:
 *
 * - text → stored, and a delivery receipt sent at once; when the conversation is on screen ([isOnScreen]) and
 *   read_receipts allows it, a read receipt too, and the row is marked read. A timed one keeps its timer but no
 *   expire_at until it is first read ([ExpiryRules], MSGR-5.2-ANDROID). The first text or attachment from an
 *   account with no conversation opens one as a message REQUEST (MSGR-5.6-ANDROID): while it is one, no delivery
 *   or read receipt is sent; [MessageRequests.accept] sends the held delivery receipts as one. A text's link preview
 *   (MSGR-5.12-ANDROID) is kept only when its url is one of the body's links, its thumbnail Pending like any
 *   attachment — the linked site is never contacted;
 * - receipt → this device's named messages move forward, never backwards ([MessageStatus.advance]); it never
 *   creates a conversation — one from an account with no conversation names nothing and changes nothing
 *   (MSGR-11.18-ANDROID), rather than adding an empty chat to the list;
 * - typing → the sender's entry in [typing] (auto-clearing after [TYPING_CLEAR_MS] on [clock]): its 1:1
 *   conversation's, or — with a groupId (MSGR-22.1-ANDROID) — that group's via [GroupInbound.onGroupTyping];
 * - timerUpdate → the conversation's timer, plus a timer row; like a receipt it never creates a conversation — from
 *   an account with no conversation there is no timer to set, so it is [ReceiveResult.Ignored] (MSGR-11.18-ANDROID),
 *   and so is a timer over [ExpiryRules.MAX_TIMER_SECONDS] (MSGR-5.2-ANDROID);
 * - sentSync (only from this account's own devices) → the text as an outgoing row, status sent, counting down from
 *   its sent_at like any outgoing row;
 * - attachment (MSGR-5.4-ANDROID) → a Voice, ViewOnce or Attachment row with its pointers Pending, stored like a text
 *   (same guid transaction, delivery receipt, read when on screen); the download runs later, outside the protocol lock;
 * - reaction / edit / pin (MSGR-5.6-ANDROID) → [MessageMutations] / [Pins] against a message of the sender's
 *   conversation; an unknown target or a refused edit is [ReceiveResult.Dropped], never stored or queued;
 * - call (MSGR-8.2-ANDROID, envelope type `call`) → [ReceiveResult.CallSignal], nothing stored; ignored from an
 *   account with no conversation or a message request, and an offer is ignored while the sender's changed safety
 *   number waits to be accepted (MSGR-11.33-ANDROID);
 * - nicknameSync (MSGR-18.4-ANDROID, only from this account's own devices) → the nickname store's newest-wins
 *   apply, nothing stored as a message; a `sync` envelope, like `call` and `typing`, may carry either libsignal form;
 * - story (MSGR-23.2-ANDROID, envelope type `story`, either libsignal form) → [StoryInbound]'s gate and the stories
 *   table, never a message row; an unreadable story document, or a `story` envelope carrying another kind, is
 *   [ReceiveResult.StoryDropped] — acknowledged, nothing stored;
 * - anything unreadable → an "Unsupported message" row; the envelope is never dropped. From an account with no
 *   conversation the row lands in a new conversation that is a message request, so content no one can read never
 *   adds a chat to the top of the main list (MSGR-11.18-ANDROID).
 *
 * Groups (MSGR-6.2-ANDROID): an envelope tagged with a group id is a sender-key message and goes to [GroupInbound]
 * undecrypted; the groupKey and senderKeyDistribution documents, which arrive 1:1, are decrypted here and handed over.
 *
 * A sender the user blocked (MSGR-5.6-ANDROID) is checked BEFORE decryption: its envelope is [ReceiveResult.Blocked]
 * — SessionCipher.decrypt never runs, nothing is stored — and [EnvelopeProcessor] acknowledges it like any other.
 *
 * A stored text or attachment that carries the peer's `profileKey` (MSGR-2.8-ANDROID) hands it to onProfileKey.
 *
 * Identity-key changes (MSGR-2.6-ANDROID): the sender's key is read before and after each successful decrypt. When
 * it changed, a [MessageKind.SafetyNumberChange] row is stored in the existing conversation just above the message,
 * and the new key is accepted for sending at once — unless the user had VERIFIED the old one, in which case it stays
 * flagged ([IdentityVerificationStore.isFlagged]) and sending is refused until the user accepts it. The comparison is
 * NOT saveIdentity's REPLACED_EXISTING: isTrustedIdentity(RECEIVING) has already rewritten the row by then, so
 * libsignal's own saveIdentity reports NEW_OR_UNCHANGED. A device id with no row yet is compared against the
 * account's primary-device key (MSGR-11.23-ANDROID), so a new device carrying a different key is not invisible.
 *
 * Blocking and NOT thread-safe, like [MessageSender]. Logs event names only, never content.
 */
// detekt LongParameterList: each collaborator is a distinct seam the tests replace; none is optional.
// TooManyFunctions: one private handler per content kind, which is the dispatch this class exists for.
@Suppress("LongParameterList", "TooManyFunctions")
class MessageReceiver(
    private val protocol: SignalProtocolStore,
    private val identities: IdentityVerificationStore,
    private val messages: MessageStore,
    private val sender: ContentSender,
    private val typing: TypingState,
    private val prefs: MessagingPrefs,
    private val selfAci: String,
    private val clock: () -> Long,
    private val isOnScreen: (conversationId: String) -> Boolean = { false },
    private val logger: Logger? = null,
    /**
     * A peer shared its profile key in a stored text or attachment (MSGR-2.8-ANDROID); :app stores it and fetches the
     * profile off the protocol lock. Never called for this account's own ACI.
     */
    private val onProfileKey: (sourceAci: String, key: ProfileKey) -> Unit = { _, _ -> },
    /** Groups (MSGR-6.2-ANDROID): group-tagged envelopes and the groupKey / senderKeyDistribution documents. */
    private val groups: GroupInbound? = null,
    /** MSGR-18.4-ANDROID: where a `nicknameSync` from this account's own devices is applied; null: ignored. */
    private val nicknames: NicknameStore? = null,
    /** MSGR-23.2-ANDROID: the acceptance gate and stories table a `story` document goes to; null: dropped. */
    private val stories: StoryInbound? = null,
) : EnvelopeReceiver {
    /**
     * Decrypts [envelope] and applies its content. Every row it stores records [IncomingEnvelope.guid] as processed
     * in the same transaction (MSGR-3.7-ANDROID), so a replay of the envelope is never decrypted again.
     */
    // detekt ReturnCount: three guard clauses (no sender, a group or blocked sender's envelope, no plaintext), each a
    // typed result, then the dispatch.
    @Suppress("ReturnCount")
    override fun process(envelope: IncomingEnvelope): ReceiveResult {
        val source = envelope.sourceAci ?: return ReceiveResult.DecryptFailed(DecryptFailure.Malformed)
        beforeDecrypt(envelope, source)?.let { return it }
        val address = SignalProtocolAddress(source, envelope.sourceDeviceId ?: PRIMARY_DEVICE_ID)
        val before = keyOnRecord(source, address)
        val wasVerified = identities.isVerified(source)
        val plaintext =
            when (val decrypted = decrypt(address, envelope)) {
                is Decrypted.Bytes -> decrypted.bytes
                is Decrypted.Failed -> {
                    logger?.warn(TAG, "decrypt_failed")
                    return ReceiveResult.DecryptFailed(decrypted.reason)
                }
            }
        val now = clock()
        val content = ContentCodec.decode(plaintext)
        checkIdentity(source, address, before, wasVerified, content.sentAt(envelope.timestamp, now), now)
        // MSGR-23.2-ANDROID: the relay's `story` tag never smuggles any other kind past the story gate.
        val smuggled = envelope.type == EnvelopeType.STORY && content !is Content.Story
        if (smuggled) return dropStory(StoryRefusal.Unreadable)
        return dispatch(source, address.deviceId, content, envelope, now)
    }

    /** Hands the decrypted [content] from [source]'s device [deviceId] to the handler for its kind. */
    private fun dispatch(
        source: String,
        deviceId: Int,
        content: Content,
        envelope: IncomingEnvelope,
        now: Long,
    ): ReceiveResult {
        val guid = envelope.guid
        return when (content) {
            is Content.Text -> onText(source, content, now, guid)
            is Content.Receipt -> onReceipt(source, content)
            is Content.Typing -> onTyping(source, content, now)
            is Content.TimerUpdate -> onTimer(source, content, now, guid)
            is Content.SentSync -> onSentSync(source, content, now, guid)
            is Content.Attachment -> onAttachment(source, content, now, guid)
            is Content.GroupKey, is Content.SenderKeyDistribution -> onGroupDocument(source, deviceId, content)
            // MSGR-5.6 mutations and MSGR-8.2 call signaling: content that acts on state, stored as no new row.
            is Content.Reaction, is Content.Edit, is Content.Pin, is Content.Call -> actOn(source, content)
            is Content.NicknameSync -> onNicknameSync(source, content)
            is Content.Story -> onStory(source, content, now)
            is Content.Unsupported -> onUnreadable(source, content, envelope.timestamp, now, guid)
        }
    }

    /**
     * An unreadable document: an "Unsupported message" row ([onUnsupported]) — except an unreadable `story`
     * (MSGR-23.2-ANDROID: both text and attachment, say), which is acknowledged and dropped with nothing stored.
     */
    private fun onUnreadable(
        source: String,
        content: Content.Unsupported,
        sentAt: Long,
        now: Long,
        guid: String,
    ): ReceiveResult = if (content.kind == ContentCodec.KIND_STORY) {
        dropStory(StoryRefusal.Unreadable)
    } else {
        onUnsupported(source, sentAt, now, guid)
    }

    /**
     * MSGR-23.2-ANDROID: a story never becomes a message row. A readable one goes to [stories]' acceptance gate; an
     * unreadable story document is dropped by [onUnreadable], and a `story` envelope carrying any other kind by
     * [process] — each acknowledged with nothing stored, never an "Unsupported message" row.
     */
    private fun onStory(
        source: String,
        story: Content.Story,
        now: Long,
    ): ReceiveResult = stories?.onStory(source, story, now) ?: dropStory(StoryRefusal.Unwired)

    private fun dropStory(reason: StoryRefusal): ReceiveResult {
        logger?.info(TAG, reason.event)
        return ReceiveResult.StoryDropped(reason)
    }

    /**
     * MSGR-18.4-ANDROID: a private nickname change is account state, so — like a sentSync — only this account's own
     * other devices may send it; from any other aci it is [ReceiveResult.Ignored] and nothing is stored. The store's
     * newest-wins rule decides the rest: an equal or older timestamp than the stored change is ignored too.
     */
    private fun onNicknameSync(
        source: String,
        document: Content.NicknameSync,
    ): ReceiveResult {
        val store = nicknames
        val event =
            when {
                source != selfAci -> "nickname_sync_foreign_ignored"
                store == null -> "nickname_sync_unwired_ignored"
                !store.apply(document.peerAci, document.nickname, document.timestamp) -> "nickname_sync_stale_ignored"
                else -> null
            }
        logger?.info(TAG, event ?: "nickname_sync_applied")
        return if (event == null) ReceiveResult.NicknameUpdated else ReceiveResult.Ignored
    }

    /**
     * The results settled before this receiver decrypts anything: a blocked sender's envelope — 1:1 or group — is
     * dropped as [ReceiveResult.Blocked] (MSGR-5.6-ANDROID), checked FIRST so a blocked member of a shared group is
     * never decrypted or stored either; then a group envelope goes to [GroupInbound] undecrypted (MSGR-6.2-ANDROID).
     * Null when [envelope] is a 1:1 envelope to decrypt here.
     */
    private fun beforeDecrypt(
        envelope: IncomingEnvelope,
        source: String,
    ): ReceiveResult? = when {
        messages.findDirectConversation(source)?.blocked == true -> {
            logger?.info(TAG, "envelope_from_blocked_dropped")
            ReceiveResult.Blocked
        }
        envelope.groupId != null -> onGroupEnvelope(envelope)
        else -> null
    }

    /** A reaction, edit or pin ([mutation]) or call signaling ([onCall]): kept out of [process] to keep it flat. */
    private fun actOn(
        source: String,
        content: Content,
    ): ReceiveResult = if (content is Content.Call) onCall(source, content) else mutation(source, content)

    /**
     * Call signaling (MSGR-8.2-ANDROID) is never stored: it is handed back as [ReceiveResult.CallSignal]. Only an
     * account the user already talks to may ring this device — from one with no conversation, or a message request,
     * it is [ReceiveResult.Ignored], so a stranger can never start a call.
     *
     * An OFFER from a peer whose changed safety number is still waiting to be accepted
     * ([IdentityVerificationStore.isFlagged]) is [ReceiveResult.Ignored] too (MSGR-11.33-ANDROID): the same gate that
     * turns off the outgoing call buttons, so neither direction starts a call on an unaccepted key. Answer, ICE and
     * hangup still pass, so a call already in progress can finish.
     */
    // detekt ReturnCount: two guard clauses (a stranger, a flagged peer's offer), each a typed result.
    @Suppress("ReturnCount")
    private fun onCall(
        source: String,
        call: Content.Call,
    ): ReceiveResult {
        val conversation = messages.findDirectConversation(source)
        if (conversation == null || conversation.request) {
            logger?.info(TAG, "call_from_stranger_ignored")
            return ReceiveResult.Ignored
        }
        if (call.type == CallMessageType.Offer && identities.isFlagged(source)) {
            logger?.info(TAG, "call_offer_changed_key_ignored")
            return ReceiveResult.Ignored
        }
        return ReceiveResult.CallSignal(source, call)
    }

    private val mutations = MessageMutations(messages, clock, logger)
    private val pins = Pins(messages, clock, logger)

    /**
     * A reaction, edit or pin from [source]: applied in [source]'s conversation only, never one it would create —
     * with no conversation there is no target, so it is dropped like any unknown target.
     */
    private fun mutation(
        source: String,
        content: Content,
    ): ReceiveResult {
        val conversation = messages.findDirectConversation(source)
        val result =
            when {
                conversation == null -> {
                    logger?.warn(TAG, DropReason.UnknownTarget.event)
                    MutationResult.Dropped(DropReason.UnknownTarget)
                }
                content is Content.Reaction -> mutations.applyReaction(conversation.id, source, content)
                content is Content.Edit -> mutations.applyEdit(conversation.id, source, content)
                content is Content.Pin -> pins.apply(conversation.id, content)
                else -> MutationResult.Dropped(DropReason.UnknownTarget)
            }
        return if (result is MutationResult.Applied) {
            ReceiveResult.MessageChanged(result.messageId)
        } else {
            ReceiveResult.Dropped
        }
    }

    /**
     * The key on record for [address], read BEFORE the decrypt; when that exact device has no row yet, the key on
     * record for [source]'s primary device (MSGR-11.23-ANDROID). Rows are per device but the account has one
     * identity key, so a verified contact appearing on a new device id with a different key is a change — while a
     * contact with no key on record at all is still trusted on first use, silently.
     */
    private fun keyOnRecord(
        source: String,
        address: SignalProtocolAddress,
    ): ByteArray? {
        // A primary-device envelope with no row (every first contact) has no other row to fall back to.
        val key =
            protocol.getIdentity(address)
                ?: if (address.deviceId == PRIMARY_DEVICE_ID) {
                    null
                } else {
                    protocol.getIdentity(SignalProtocolAddress(source, PRIMARY_DEVICE_ID))
                }
        return key?.serialize()
    }

    /**
     * Compares [address]'s identity key now with the one on record [before] the decrypt, and records a change
     * ([onIdentityChanged]); kept out of [process] so the dispatch stays one flat `when`.
     */
    // detekt LongParameterList: the per-envelope facts process() already holds; bundling them adds a type for one call.
    @Suppress("LongParameterList")
    private fun checkIdentity(
        source: String,
        address: SignalProtocolAddress,
        before: ByteArray?,
        wasVerified: Boolean,
        sentAt: Long,
        now: Long,
    ) {
        val after = protocol.getIdentity(address)?.serialize()
        if (before != null && after != null && !before.contentEquals(after)) {
            onIdentityChanged(source, after, wasVerified, sentAt, now)
        }
    }

    /**
     * [source]'s identity key changed to [newKey]. A contact the user never verified keeps working (the new key is
     * accepted, as Signal does); a verified one stays flagged until the user accepts. Either way the conversation —
     * only an existing one, a notice never creates a chat — gets the change notice at [sentAt], so it sorts just
     * above the message that brought the new key. The notice carries NO envelope guid: the content row (or
     * recordProcessed) records it, and a guid recorded here would make that insert a duplicate.
     */
    private fun onIdentityChanged(
        source: String,
        newKey: ByteArray,
        wasVerified: Boolean,
        sentAt: Long,
        now: Long,
    ) {
        logger?.info(TAG, "identity_changed")
        if (!wasVerified) identities.acceptIdentity(source, newKey)
        val conversation = messages.findDirectConversation(source) ?: return
        val notice =
            MessageRow(
                id = UUID.randomUUID().toString(),
                conversationId = conversation.id,
                senderAci = source,
                sentAt = sentAt,
                receivedAt = now,
                kind = MessageKind.SafetyNumberChange,
            )
        messages.insertMessage(notice, incoming = false)
    }

    /**
     * MSGR-22.1-ANDROID: a typing document without a groupId is a 1:1 signal for [source]'s direct conversation; one
     * with a groupId goes to the group half, which ignores a group it does not hold (no groups wired: ignored too).
     */
    private fun onTyping(
        source: String,
        document: Content.Typing,
        now: Long,
    ): ReceiveResult {
        if (document.groupId != null) return groups?.onGroupTyping(source, document, now) ?: ReceiveResult.Ignored
        typing.onReceived(TypingScope.Direct(source), source, document.action, now)
        return ReceiveResult.TypingUpdated
    }

    /** A sender-key message: the group half decrypts it; without one (no groups wired) it is ignored. */
    private fun onGroupEnvelope(envelope: IncomingEnvelope): ReceiveResult {
        val inbound = groups ?: return ReceiveResult.Ignored
        return inbound.onGroupEnvelope(envelope)
    }

    /** A groupKey or senderKeyDistribution document, handed to the group half. */
    private fun onGroupDocument(
        source: String,
        deviceId: Int,
        content: Content,
    ): ReceiveResult {
        val inbound = groups ?: return ReceiveResult.Ignored
        return when (content) {
            is Content.GroupKey -> inbound.onGroupKey(source, content)
            is Content.SenderKeyDistribution -> inbound.onSenderKeyDistribution(source, deviceId, content)
            else -> ReceiveResult.Ignored
        }
    }

    private fun onAttachment(
        source: String,
        document: Content.Attachment,
        now: Long,
        guid: String,
    ): ReceiveResult {
        val conversation = messages.directConversation(source, now, request = true)
        val kind = attachmentKind(document)
        val row =
            MessageRow(
                id = UUID.randomUUID().toString(),
                conversationId = conversation.id,
                senderAci = source,
                sentAt = document.timestamp,
                receivedAt = now,
                body = if (kind == MessageKind.Voice) document.attachments.single().durationMs.toString() else null,
                status = MessageStatus.Delivered,
                kind = kind,
                attachments =
                document.attachments.mapIndexed { index, pointer ->
                    StoredAttachment(index, pointer, AttachmentState.Pending)
                },
            ).let { ExpiryRules.incoming(it, document.expireTimerSeconds) }
        if (!messages.insertMessage(row, incoming = true, envelopeGuid = guid)) return ReceiveResult.Duplicate
        shareKey(source, document.profileKey)
        val startedCountdown = acknowledge(source, conversation, row, now)
        return ReceiveResult.Stored(row.id, startedCountdown = startedCountdown)
    }

    private fun onText(
        source: String,
        text: Content.Text,
        now: Long,
        guid: String,
    ): ReceiveResult {
        val conversation = messages.directConversation(source, now, request = true)
        val row =
            MessageRow(
                id = UUID.randomUUID().toString(),
                conversationId = conversation.id,
                senderAci = source,
                sentAt = text.timestamp,
                receivedAt = now,
                body = text.body,
                status = MessageStatus.Delivered,
                quote = text.quote,
            ).let { withPreview(it, text) }.let { ExpiryRules.incoming(it, text.expireTimerSeconds) }
        if (!messages.insertMessage(row, incoming = true, envelopeGuid = guid)) return ReceiveResult.Duplicate
        shareKey(source, text.profileKey)
        val startedCountdown = acknowledge(source, conversation, row, now)
        return ReceiveResult.Stored(row.id, startedCountdown = startedCountdown)
    }

    /**
     * [row] with [text]'s link preview (MSGR-5.12-ANDROID) when its url is exactly one of the body's links — its
     * thumbnail then Pending, downloaded later from the relay like any attachment; this receiver never contacts the
     * linked site. A preview naming anything else is dropped and the text stored as plain text.
     */
    private fun withPreview(
        row: MessageRow,
        text: Content.Text,
    ): MessageRow {
        val accepted = LinkPreviewRows.accepted(text.body, text.linkPreview)
        if (text.linkPreview != null && accepted == null) logger?.warn(TAG, "link_preview_not_in_body_dropped")
        return accepted?.let { LinkPreviewRows.attach(row, it, AttachmentState.Pending) } ?: row
    }

    /**
     * A message [row] from [source] was stored: its typing ends, and it gets a delivery receipt (and is read when on
     * screen, as [readOnArrival]) — unless [conversation] is a message request, whose receipts are held until Accept.
     * True when that read started [row]'s countdown (MSGR-11.26-ANDROID).
     */
    private fun acknowledge(
        source: String,
        conversation: ConversationRow,
        row: MessageRow,
        now: Long,
    ): Boolean {
        typing.clear(TypingScope.Direct(source), source)
        if (conversation.request) return false
        sendReceipt(source, ReceiptType.Delivery, listOf(row.sentAt), now)
        return readOnArrival(conversation, row, now)
    }

    private fun shareKey(
        source: String,
        key: ProfileKey?,
    ) {
        if (key != null && source != selfAci) onProfileKey(source, key)
    }

    /**
     * Marks [conversation] read when it is on screen, as [markRead]; true when that started [row]'s countdown — it
     * carries a timer and was read on arrival (MSGR-11.26-ANDROID: the one case an arrival moves the expiry job).
     */
    private fun readOnArrival(
        conversation: ConversationRow,
        row: MessageRow,
        now: Long,
    ): Boolean {
        if (!isOnScreen(conversation.id)) return false
        markRead(conversation, now)
        return row.expireTimerSeconds > 0
    }

    /** The conversation is on screen: its unread messages are read, and the peer hears so when the setting allows. */
    private fun markRead(
        conversation: ConversationRow,
        now: Long,
    ) {
        val peer = conversation.peerAci ?: return
        val read = messages.markIncomingRead(conversation.id, peer, now)
        if (read.isNotEmpty() && prefs.readReceipts()) sendReceipt(peer, ReceiptType.Read, read, now)
    }

    private fun onReceipt(
        source: String,
        receipt: Content.Receipt,
    ): ReceiveResult {
        // A receipt can only name messages this device stored, so with no conversation there is nothing to advance.
        val conversation = messages.findDirectConversation(source) ?: return ReceiveResult.StatusAdvanced(0)
        val target = if (receipt.type == ReceiptType.Read) MessageStatus.Read else MessageStatus.Delivered
        return ReceiveResult.StatusAdvanced(
            messages.advanceStatus(conversation.id, selfAci, receipt.timestamps, target),
        )
    }

    private fun onTimer(
        source: String,
        timer: Content.TimerUpdate,
        now: Long,
        guid: String,
    ): ReceiveResult {
        // A timer is a setting of an existing conversation; with none there is nothing to set (MSGR-11.18-ANDROID).
        // The peer's value obeys the same 0..4 weeks bound as a local change (Outbox.changeTimer); the codec already
        // refuses a negative one, so only an over-long timer reaches here, and it is refused, not stored.
        val conversation = messages.findDirectConversation(source)
        if (conversation == null || timer.expireTimerSeconds !in 0..ExpiryRules.MAX_TIMER_SECONDS) {
            return ReceiveResult.Ignored
        }
        messages.setExpireTimer(conversation.id, timer.expireTimerSeconds)
        val row =
            MessageRow(
                id = UUID.randomUUID().toString(),
                conversationId = conversation.id,
                senderAci = source,
                sentAt = timer.timestamp,
                receivedAt = now,
                body = timer.expireTimerSeconds.toString(),
                kind = MessageKind.TimerUpdate,
            )
        messages.insertMessage(row, incoming = true, envelopeGuid = guid)
        return ReceiveResult.TimerUpdated
    }

    private fun onSentSync(
        source: String,
        sync: Content.SentSync,
        now: Long,
        guid: String,
    ): ReceiveResult {
        // Only this account's own other devices may tell it what it sent.
        val inner = ContentCodec.decodeJson(sync.content)
        if (source != selfAci || inner !is Content.Text) return ReceiveResult.Ignored
        val conversation = messages.directConversation(sync.destinationAci, now)
        val row =
            MessageRow(
                id = UUID.randomUUID().toString(),
                conversationId = conversation.id,
                senderAci = selfAci,
                sentAt = inner.timestamp,
                receivedAt = now,
                body = inner.body,
                status = MessageStatus.Sent,
                quote = inner.quote,
            ).let { withPreview(it, inner) }.let { ExpiryRules.outgoing(it, inner.expireTimerSeconds) }
        val stored = messages.insertMessage(row, incoming = false, envelopeGuid = guid)
        // A synced outgoing row counts down from its sent_at at once (MSGR-11.26-ANDROID: the expiry job must hear).
        return if (stored) ReceiveResult.Stored(row.id, row.expireAt != null) else ReceiveResult.Duplicate
    }

    private fun onUnsupported(
        source: String,
        sentAt: Long,
        now: Long,
        guid: String,
    ): ReceiveResult {
        logger?.warn(TAG, "content_unsupported")
        // Never dropped, but from a stranger it only opens a message request, not a main-list chat
        // (MSGR-11.18-ANDROID).
        val conversation =
            messages.findDirectConversation(source) ?: messages.directConversation(source, now, request = true)
        val row =
            MessageRow(
                id = UUID.randomUUID().toString(),
                conversationId = conversation.id,
                senderAci = source,
                sentAt = sentAt,
                receivedAt = now,
                status = MessageStatus.Delivered,
                kind = MessageKind.Unsupported,
            )
        return if (messages.insertMessage(row, incoming = true, envelopeGuid = guid)) {
            ReceiveResult.Unsupported(row.id)
        } else {
            ReceiveResult.Duplicate
        }
    }

    private fun sendReceipt(
        peerAci: String,
        type: ReceiptType,
        timestamps: List<Long>,
        now: Long,
    ) {
        // A lost receipt only leaves the peer's tick behind; it is never worth failing the message that caused it.
        val result = sender.send(peerAci, Content.Receipt(type, timestamps), now)
        if (result != SendResult.Sent) logger?.warn(TAG, "receipt_send_failed")
    }

    private fun decrypt(
        address: SignalProtocolAddress,
        envelope: IncomingEnvelope,
    ): Decrypted = try {
        val bytes = Base64.getDecoder().decode(envelope.content)
        val cipher = SessionCipher(protocol, address)
        val preKey = preKeyMessage(envelope.type, bytes)
        when {
            preKey == null -> Decrypted.Bytes(cipher.decrypt(SignalMessage(bytes)))
            forgedSibling(address, preKey) -> Decrypted.Failed(DecryptFailure.UntrustedIdentity)
            else -> Decrypted.Bytes(cipher.decrypt(preKey))
        }
    } catch (_: IllegalArgumentException) {
        Decrypted.Failed(DecryptFailure.Malformed)
    } catch (_: DuplicateMessageException) {
        Decrypted.Failed(DecryptFailure.Duplicate)
    } catch (_: UntrustedIdentityException) {
        Decrypted.Failed(DecryptFailure.UntrustedIdentity)
    } catch (_: NoSessionException) {
        Decrypted.Failed(DecryptFailure.NoSession)
    } catch (_: InvalidMessageException) {
        Decrypted.Failed(DecryptFailure.Invalid)
    } catch (_: InvalidKeyIdException) {
        Decrypted.Failed(DecryptFailure.Invalid)
    } catch (_: InvalidKeyException) {
        Decrypted.Failed(DecryptFailure.Invalid)
    } catch (_: InvalidVersionException) {
        Decrypted.Failed(DecryptFailure.Invalid)
    } catch (_: LegacyMessageException) {
        Decrypted.Failed(DecryptFailure.Invalid)
    }

    /**
     * The PreKeySignalMessage an envelope of [type] carries, or null for a SignalMessage. A `call` envelope
     * (MSGR-8.2-ANDROID) or a `typing` envelope (MSGR-3.19-ANDROID) may carry either: the first one to a peer opens
     * the session, so it is a PreKeySignalMessage exactly when its bytes parse as one.
     */
    private fun preKeyMessage(
        type: String,
        bytes: ByteArray,
    ): PreKeySignalMessage? = when (type) {
        EnvelopeType.PREKEY -> PreKeySignalMessage(bytes)
        EnvelopeType.CALL, EnvelopeType.TYPING, EnvelopeType.SYNC, EnvelopeType.STORY -> preKeyMessageOrNull(bytes)
        else -> null
    }

    /**
     * MSGR-7.2-ANDROID: every linked device shares this account's identity key, so an own-aci PreKeySignalMessage
     * (prekey, call or typing envelope) under any other key is a forged sibling — refused before libsignal stores a
     * session or identity.
     */
    private fun forgedSibling(
        address: SignalProtocolAddress,
        preKey: PreKeySignalMessage,
    ): Boolean = address.name == selfAci && preKey.identityKey != protocol.identityKeyPair.publicKey

    /**
     * [bytes] as a PreKeySignalMessage, or null when they are not one (then they are read as a SignalMessage, whose
     * protobuf the PreKeySignalMessage parser refuses: field 1 differs in wire type). Parsing changes no state.
     */
    private fun preKeyMessageOrNull(bytes: ByteArray): PreKeySignalMessage? = try {
        PreKeySignalMessage(bytes)
    } catch (_: InvalidMessageException) {
        null
    } catch (_: InvalidVersionException) {
        null
    } catch (_: LegacyMessageException) {
        null
    } catch (_: InvalidKeyException) {
        null
    }

    /** One view-once image is a ViewOnce row, one voice note a Voice row; anything else is an Attachment row. */
    private fun attachmentKind(document: Content.Attachment): MessageKind {
        val single = document.attachments.singleOrNull()
        return when {
            single != null && single.viewOnce && single.isImage -> MessageKind.ViewOnce
            single != null && single.isVoice -> MessageKind.Voice
            else -> MessageKind.Attachment
        }
    }

    private sealed interface Decrypted {
        class Bytes(
            val bytes: ByteArray,
        ) : Decrypted

        class Failed(
            val reason: DecryptFailure,
        ) : Decrypted
    }

    private companion object {
        const val TAG = "msgr.receive"
        const val PRIMARY_DEVICE_ID = 1
    }
}

/** When the content says it was sent, so a change notice sorts with it; else [envelopeTimestamp] or [now]. */
private fun Content.sentAt(
    envelopeTimestamp: Long,
    now: Long,
): Long = when (this) {
    is Content.Text -> timestamp
    is Content.TimerUpdate -> timestamp
    is Content.SentSync -> timestamp
    is Content.Attachment -> timestamp
    is Content.Story -> timestamp
    is Content.Unsupported -> envelopeTimestamp
    // Typing, receipts, the group documents, reactions, edits, pins, call signaling and account state
    // (MSGR-18.4-ANDROID's nicknameSync) carry no sent time of their own.
    else -> now
}
