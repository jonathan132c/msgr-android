package app.msgr.core.messaging

import app.msgr.core.content.Content
import app.msgr.core.content.LinkPreview
import app.msgr.core.content.Quote
import app.msgr.core.profile.ProfileKey
import app.msgr.core.profile.ProfileKeyShare
import app.msgr.core.screenshots.RequirementDirection
import app.msgr.core.screenshots.ScreenshotPolicyStore
import app.msgr.core.screenshots.ScreenshotPrivacy
import java.util.UUID

/**
 * Outgoing messages and their retries (MSGR-3.6-ANDROID; attachments since MSGR-5.4-ANDROID): a message is stored
 * first (status sending) and sent
 * from the outbox table, so a send that fails — offline, a refused batch — is retried without the user doing
 * anything, and survives a restart.
 *
 * The schedule, as AC6 states it: a message gets five attempts in total, at +1, +2, +4, +8 and +16 s after it was
 * queued ([ATTEMPT_AT_MS]); when the fifth fails the row becomes failed. There is no extra immediate send before the
 * first attempt — that would make six. [retry] (tap to retry) re-enqueues the SAME row on the same schedule, with its
 * attempt count reset and its original sent_at, which is also the content timestamp every attempt sends — so
 * receipts and quotes keep naming the one message.
 *
 * An attachment message ([enqueueAttachment]) is queued only once its ciphertext is uploaded, so an attempt sends
 * just the pointer document; the encrypted outbox files are handed to [deleteOutboxFile] once the send is over —
 * Sent, Failed after the last attempt, or abandoned because its conversation lost its peer (MSGR-11.22-ANDROID).
 * Nothing reads them after the upload: a tap-to-retry re-sends only the pointer, whose ciphertext is already in the
 * object store. Known limit: a message row deleted while queued takes its file names with it, so those files stay.
 *
 * Disappearing messages (MSGR-5.2-ANDROID): every queued row is stamped with its conversation's timer at enqueue, so
 * its countdown starts at its sent_at ([ExpiryRules.outgoing]); [changeTimer] queues the one timerUpdate a timer change
 * sends, on the same schedule and retries as a text.
 *
 * Runs on the injected [clock]; nothing here sleeps — [runDue] returns when the next attempt is due and :app's
 * runner waits for that. A failed attempt's next try is a full gap after the failure, not after [runDue] started,
 * so a slow relay cannot collapse the schedule (MSGR-11.18-ANDROID).
 *
 * Blocking and NOT thread-safe as a whole. [enqueue] writes only a messages row and an outbox row, each one store
 * call, so :app may run it outside the protocol lock (MSGR-11.18-ANDROID): a concurrent [runDue] never attempts it
 * before its message row exists, and it is not due for [ATTEMPT_AT_MS][0]. [runDue] and [retry] stay serialized
 * with the rest of the protocol work — [retry]'s re-queue must not interleave with an attempt that is marking the
 * same row failed and removing its outbox row. If [enqueue] ever touches the protocol store it must move back
 * under the lock.
 */
// detekt TooManyFunctions: one enqueue per message shape (text, preview text, story reply, timer, attachment) over the
// one schedule; splitting them would split the schedule the class exists to own. LongParameterList: the outbox's
// collaborators — store, sender, clock, the screenshot requirements (required), profile key share, file deleter.
@Suppress("TooManyFunctions", "LongParameterList")
class Outbox(
    private val messages: MessageStore,
    private val sender: ContentSender,
    private val selfAci: String,
    private val clock: () -> Long,
    /**
     * MSGR-33.9-ANDROID: this account's screenshot requirement of each peer. REQUIRED, never defaulted: a text sent
     * without it would silently stop re-asserting the requirement it exists to carry.
     */
    private val screenshots: ScreenshotPolicyStore,
    /**
     * Shares this account's profile key in the first document sent to each peer (MSGR-2.8-ANDROID); null sends none.
     * Asked on EVERY attempt and told only after [SendResult.Sent], so a failed or retried first message still
     * carries the key.
     */
    private val profileKeys: ProfileKeyShare? = null,
    /** Deletes one encrypted outbox file by name (MSGR-5.4-ANDROID); :app removes it from attachments/outbox. */
    private val deleteOutboxFile: (String) -> Unit = {},
) {
    /**
     * Stores a text message from this device in [conversationId] (status sending, sent_at now) and makes its first
     * attempt due at +[ATTEMPT_AT_MS][0]. Returns the stored row.
     */
    fun enqueue(
        conversationId: String,
        body: String,
        quote: Quote? = null,
    ): MessageRow = enqueue(conversationId, body, quote, preview = null)

    /**
     * [enqueue] with the link preview the user generated for this draft (MSGR-5.12-ANDROID), stored with the row so
     * every attempt and retry sends the identical document. Its thumbnail, already uploaded, is a Ready attachment
     * of the row (this device keeps the local copy under [id]); [outboxFile] is its encrypted upload file, deleted once
     * the send is over. [preview] must name a link of [body] ([LinkPreviewRows.accepted]); one that does not is not
     * sent.
     */
    // detekt LongParameterList: the text's fields plus the preview's thumbnail bookkeeping; all but two defaulted.
    @Suppress("LongParameterList")
    fun enqueue(
        conversationId: String,
        body: String,
        quote: Quote?,
        preview: LinkPreview?,
        outboxFile: String? = null,
        id: String = UUID.randomUUID().toString(),
    ): MessageRow {
        val now = clock()
        val row =
            MessageRow(
                id = id,
                conversationId = conversationId,
                senderAci = selfAci,
                sentAt = now,
                body = body,
                status = MessageStatus.Sending,
                quote = quote,
            )
        val withPreview =
            LinkPreviewRows.accepted(body, preview)
                ?.let { LinkPreviewRows.attach(row, it, AttachmentState.Ready, outboxFile) }
                ?: row
        return queue(ExpiryRules.outgoing(withPreview, timerOf(conversationId)))
    }

    /**
     * MSGR-23.5-ANDROID: stores a reply to the story [quote] names as an outgoing text of [conversationId] — the story
     * author's direct conversation — with the quote on the row, so every attempt and retry sends the same
     * `storyContext` ([attempt]). Same schedule as [enqueue].
     */
    fun enqueueStoryReply(
        conversationId: String,
        body: String,
        quote: StoredStoryQuote,
    ): MessageRow {
        val row =
            MessageRow(
                id = UUID.randomUUID().toString(),
                conversationId = conversationId,
                senderAci = selfAci,
                sentAt = clock(),
                body = body,
                status = MessageStatus.Sending,
                storyQuote = quote,
            )
        return queue(ExpiryRules.outgoing(row, timerOf(conversationId)))
    }

    /**
     * The user changed [conversationId]'s disappearing-message timer to [seconds] (0 = off, at most
     * [ExpiryRules.MAX_TIMER_SECONDS]) on this device (MSGR-5.2-ANDROID): the conversation's timer changes at once,
     * one outgoing [MessageKind.TimerUpdate] row records it ("You set disappearing messages to …"), and that row is
     * queued so exactly one timerUpdate document reaches the peer, retried like a text. Returns the row.
     */
    fun changeTimer(
        conversationId: String,
        seconds: Int,
    ): MessageRow {
        require(seconds in 0..ExpiryRules.MAX_TIMER_SECONDS) { "timer out of range: $seconds" }
        val now = clock()
        messages.setExpireTimer(conversationId, seconds)
        val row =
            MessageRow(
                id = UUID.randomUUID().toString(),
                conversationId = conversationId,
                senderAci = selfAci,
                sentAt = now,
                body = seconds.toString(),
                status = MessageStatus.Sending,
                kind = MessageKind.TimerUpdate,
            )
        return queue(row)
    }

    /**
     * The user turned this account's screenshot requirement of [peerAci] [required] in [conversationId]
     * (MSGR-33.9-ANDROID): the stored 'mine' changes at once, ONE outgoing [MessageKind.ScreenshotPolicy] row
     * ("You required screenshot blocking") records it, and that row is queued so exactly one screenshotPolicy reaches
     * the peer's devices (and, as a sentSync, this account's others), retried on the outbox schedule like a text — a
     * failed send never loses an "off". Its timestamp is `max(now, stored + 1)`, so a newer decision always outranks an
     * older one even on a clock that stood still. Returns null, sending nothing, when the requirement already reads
     * [required].
     */
    fun changeScreenshotPolicy(
        conversationId: String,
        peerAci: String,
        required: Boolean,
    ): MessageRow? {
        val stored = screenshots.requirement(peerAci, RequirementDirection.Mine)
        if ((stored?.required ?: false) == required) return null
        val at = maxOf(clock(), (stored?.updatedAt ?: Long.MIN_VALUE) + 1)
        screenshots.applyRequirement(peerAci, RequirementDirection.Mine, required, at)
        val row =
            MessageRow(
                id = UUID.randomUUID().toString(),
                conversationId = conversationId,
                senderAci = selfAci,
                sentAt = at,
                body = ScreenshotPrivacy.body(required),
                status = MessageStatus.Sending,
                kind = MessageKind.ScreenshotPolicy,
            )
        return queue(row)
    }

    /** The timer [conversationId] has now (0 when it is gone). */
    private fun timerOf(conversationId: String): Int = messages.conversation(conversationId)?.expireTimerSeconds ?: 0

    /** Stores [row] and makes its first attempt due at +[ATTEMPT_AT_MS][0] after its sent_at. */
    private fun queue(row: MessageRow): MessageRow {
        messages.insertMessage(row, incoming = false)
        messages.putOutbox(OutboxEntry(row.id, attempts = 0, nextAttemptAt = row.sentAt + ATTEMPT_AT_MS.first()))
        return row
    }

    /**
     * Stores an attachment message of [kind] (Voice, ViewOnce or Attachment) from this device in [conversationId] with
     * its already-uploaded [attachments] (status sending, sent_at now) and makes its first attempt due on the same
     * schedule as text. [body] is a voice note's duration in ms; [id] lets the caller name the row before it exists
     * (it stores the local copies under that id first).
     */
    fun enqueueAttachment(
        conversationId: String,
        kind: MessageKind,
        attachments: List<StoredAttachment>,
        body: String? = null,
        id: String = UUID.randomUUID().toString(),
    ): MessageRow {
        require(kind in ATTACHMENT_KINDS) { "not an attachment kind: $kind" }
        require(attachments.isNotEmpty()) { "an attachment message needs an attachment" }
        val row =
            MessageRow(
                id = id,
                conversationId = conversationId,
                senderAci = selfAci,
                sentAt = clock(),
                body = body,
                status = MessageStatus.Sending,
                kind = kind,
                attachments = attachments,
            )
        return queue(ExpiryRules.outgoing(row, timerOf(conversationId)))
    }

    /**
     * Sends every message due at [now], in due order. Returns when the next attempt is due (epoch ms), or null when
     * the outbox is empty.
     */
    fun runDue(now: Long = clock()): Long? {
        messages.dueOutbox(now).forEach { attempt(it, now) }
        return messages.nextOutboxAttemptAt()
    }

    /** Tap to retry: a failed message goes back into the outbox on the enqueue schedule, with its attempts reset. */
    fun retry(messageId: String): Boolean {
        if (!messages.retryFailed(messageId)) return false
        messages.putOutbox(OutboxEntry(messageId, attempts = 0, nextAttemptAt = clock() + ATTEMPT_AT_MS.first()))
        return true
    }

    // detekt ReturnCount: a vanished row, a blocked peer and a sent message each end the attempt early.
    @Suppress("ReturnCount")
    private fun attempt(
        entry: OutboxEntry,
        now: Long,
    ) {
        val row = messages.message(entry.messageId)
        val conversation = row?.let { messages.conversation(it.conversationId) }
        val peer = conversation?.peerAci
        if (row == null || peer == null) {
            // The message or its conversation was deleted while queued: nothing left to send it to. With the row gone
            // its outbox file names are gone too, so only a surviving row's files can be deleted here.
            row?.let { messages.advanceStatus(it.id, MessageStatus.Failed) }
            messages.removeOutbox(entry.messageId)
            row?.let(::deleteOutboxFiles)
            return
        }
        // The timer the row was queued under (MSGR-5.2-ANDROID) — the chat's at enqueue — so the peer counts down by
        // the same timer as this device's own copy, even when the chat's timer changed while the row waited.
        val timer = row.expireTimerSeconds.takeIf { it > 0 }
        // A timer change carries no profile key: the key travels with the first text or attachment. Neither does a Note
        // to Self (MSGR-3.20-ANDROID): this account holds its own key, and recording it as "shared" with itself would
        // write a contact row for the own aci.
        // MSGR-33.9-ANDROID: nor does a screenshot policy.
        val carriesKey = row.kind != MessageKind.TimerUpdate && row.kind != MessageKind.ScreenshotPolicy
        val profileKey = profileKeys?.takeIf { carriesKey && peer != selfAci }?.keyFor(peer)
        val content = contentOf(row, peer, timer, profileKey)
        val result = sender.send(peer, content, row.sentAt)
        if (result == SendResult.Blocked) {
            // MSGR-5.6-ANDROID: a blocked peer is never retried; the message fails now, and tap-to-retry fails again.
            messages.advanceStatus(row.id, MessageStatus.Failed)
            messages.removeOutbox(row.id)
            return
        }
        if (result == SendResult.Sent) {
            if (profileKey != null) profileKeys?.shared(peer)
            messages.advanceStatus(row.id, MessageStatus.Sent)
            messages.removeOutbox(row.id)
            deleteOutboxFiles(row)
            return
        }
        // attempts = how many attempts failed before this one; this one makes it attempts + 1.
        val failures = entry.attempts + 1
        if (failures >= ATTEMPT_AT_MS.size) {
            messages.advanceStatus(row.id, MessageStatus.Failed)
            messages.removeOutbox(row.id)
            deleteOutboxFiles(row)
        } else {
            // Spaced by the gap between the two scheduled offsets, measured from when this attempt FAILED
            // (MSGR-11.18-ANDROID): a send that hangs longer than the gap would otherwise be due again at once. An
            // on-time instant send (clock() == now) still lands exactly on ATTEMPT_AT_MS; maxOf keeps an explicit
            // [runDue] time that is ahead of the clock.
            val gap = ATTEMPT_AT_MS[failures] - ATTEMPT_AT_MS[failures - 1]
            messages.putOutbox(entry.copy(attempts = failures, nextAttemptAt = maxOf(now, clock()) + gap))
        }
    }

    /** The content document [row] sends to [peer], by its kind. */
    private fun contentOf(
        row: MessageRow,
        peer: String,
        timer: Int?,
        profileKey: ProfileKey?,
    ): Content = when (row.kind) {
        in ATTACHMENT_KINDS -> {
            val pointers = row.attachments.sortedBy { it.index }.map { it.pointer }
            // MSGR-31.19-ANDROID: a captioned photo or video travels with its caption; a voice row's body is its
            // duration in ms, which is not a caption and never goes on the wire.
            Content.Attachment(row.sentAt, pointers, timer, profileKey, attachmentCaption(row.kind, row.body))
        }
        MessageKind.TimerUpdate -> Content.TimerUpdate(row.sentAt, row.body?.toIntOrNull() ?: 0)
        // MSGR-33.9-ANDROID: the screenshot requirement as it was when the toggle was made.
        MessageKind.ScreenshotPolicy -> Content.ScreenshotPolicy(row.sentAt, ScreenshotPrivacy.requiredOf(row.body))
        else -> textOf(row, peer, timer, profileKey)
    }

    /**
     * The text document [row] sends to [peer]. MSGR-33.9-ANDROID: it carries `blockScreenshotters` while this
     * account's requirement of [peer] is on, read AT ATTEMPT TIME — a retry after the user turned it off must not
     * re-assert it, and one after it was turned on must.
     */
    private fun textOf(
        row: MessageRow,
        peer: String,
        timer: Int?,
        profileKey: ProfileKey?,
    ) = Content.Text(
        row.sentAt,
        row.body.orEmpty(),
        row.quote,
        timer,
        profileKey,
        linkPreview = LinkPreviewRows.content(row),
        storyContext = row.storyQuote?.context,
        blockScreenshotters = screenshots.mine(peer),
    )

    /** Hands [row]'s encrypted outbox files to [deleteOutboxFile]: its send is over, so nothing reads them again. */
    private fun deleteOutboxFiles(row: MessageRow) {
        row.attachments.mapNotNull { it.outboxFile }.forEach(deleteOutboxFile)
    }

    /** The attempt schedule. */
    companion object {
        /**
         * The caption an attachment of [kind] sends (MSGR-31.19-ANDROID): the row's [body] for an ordinary
         * [MessageKind.Attachment], and (MSGR-31.20-ANDROID) for a camera view-once photo, which carries the typed
         * caption like any capture (the picker's view-once rows have a null body, so their bytes do not change). A
         * voice note's body is its duration and never a caption.
         */
        fun attachmentCaption(
            kind: MessageKind,
            body: String?,
        ): String? {
            val captioned = kind == MessageKind.Attachment || kind == MessageKind.ViewOnce
            return body?.takeIf { captioned && it.isNotBlank() }
        }

        /** When attempt n (1-based) runs, measured from enqueue (or retry): +1, +2, +4, +8, +16 s. Five attempts. */
        val ATTEMPT_AT_MS: List<Long> = listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L)

        /** The kinds whose attempt sends a [Content.Attachment] document. */
        val ATTACHMENT_KINDS: Set<MessageKind> = setOf(MessageKind.Voice, MessageKind.ViewOnce, MessageKind.Attachment)
    }
}
