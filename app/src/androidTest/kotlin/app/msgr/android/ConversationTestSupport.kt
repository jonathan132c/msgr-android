package app.msgr.android

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Quote
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.StoredAttachment
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.ZoneOffset

/** The Conversation artboard's chat, as test data (MSGR-3.6-ANDROID): Mara Okafor with a 1-week timer. */
object ConversationFixture {
    /** A week in seconds: "Disappears after 1 week". */
    const val WEEK_SECONDS = 604_800

    /** Mara's ACI; this device's is [SERVED_ACI] (SeededCredentialsRule). */
    const val MARA_ACI = "00000000-0000-4000-8000-0000000000b0"

    /** 2026-03-02 at [hour]:[minute] UTC, in epoch ms; the screen tests format times in UTC. */
    fun at(
        hour: Int,
        minute: Int,
    ): Long = LocalDateTime.of(2026, 3, 2, hour, minute).toInstant(ZoneOffset.UTC).toEpochMilli()

    /** The conversation row. */
    fun conversation(id: String = "mara"): ConversationRow = ConversationRow(
        id = id,
        peerAci = MARA_ACI,
        title = "Mara Okafor",
        previewKind = "text",
        previewText = "Call me when you're free",
        lastMessageAt = at(14, 6),
        expireTimerSeconds = WEEK_SECONDS,
    )

    /** The artboard's messages, oldest first, sent between this device ([selfAci]) and Mara. */
    fun messages(
        conversationId: String,
        selfAci: String,
    ): List<MessageRow> = listOf(
        MessageRow(
            id = "timer",
            conversationId = conversationId,
            senderAci = selfAci,
            sentAt = at(13, 50),
            body = WEEK_SECONDS.toString(),
            kind = MessageKind.TimerUpdate,
        ),
        MessageRow(
            id = "draft",
            conversationId = conversationId,
            senderAci = MARA_ACI,
            sentAt = at(13, 58),
            body = "Did the draft agreement come through?",
            status = MessageStatus.Read,
        ),
        MessageRow(
            id = "reply",
            conversationId = conversationId,
            senderAci = selfAci,
            sentAt = at(14, 2),
            body = "Yes, reading it now. Sending notes tonight.",
            status = MessageStatus.Read,
            quote = Quote(at(13, 58), MARA_ACI, "Did the draft agreement come through?"),
            editedAt = at(14, 3),
        ),
        MessageRow(
            id = "voice",
            conversationId = conversationId,
            senderAci = MARA_ACI,
            sentAt = at(14, 4),
            body = "42000",
            status = MessageStatus.Read,
            kind = MessageKind.Voice,
        ),
        MessageRow(
            id = "viewOnce",
            conversationId = conversationId,
            senderAci = selfAci,
            sentAt = at(14, 5),
            status = MessageStatus.Sent,
            kind = MessageKind.ViewOnce,
        ),
        MessageRow(
            id = "call",
            conversationId = conversationId,
            senderAci = MARA_ACI,
            sentAt = at(14, 6),
            body = "Call me when you're free",
            status = MessageStatus.Read,
        ),
    )
}

/**
 * Taps the header's avatar (MSGR-18.1-ANDROID): the left end of the avatar-and-name block, clear of the timer
 * subtitle's 44dp target, which overhangs the block's vertical centre and would take a centred click.
 */
fun SemanticsNodeInteraction.tapHeaderAvatar(): SemanticsNodeInteraction = performTouchInput {
    click(Offset(MsgrDimens.conversationAvatarSize.toPx() / 2, centerY))
}

/** A view-once JPEG pointer for screen tests: [attachmentPointer] with viewOnce set, the same filler key material. */
fun viewOncePointer(id: String): AttachmentPointer = attachmentPointer(id).copy(viewOnce = true)

/**
 * Writes the fixture conversation and its messages into the app's own msgr.db through the DAOs — never raw SQL — so
 * the change Flows fire exactly as production writes do. Messages are stored as already read (incoming = false), so
 * opening the screen has nothing to mark read and sends nothing.
 */
fun seedConversationFixture(selfAci: String = SERVED_ACI): ConversationRow = runBlocking {
    val conversation = ConversationFixture.conversation()
    conversationDao().upsert(conversation)
    withContext(MsgrDb.dispatcher) {
        val messages = MsgrDb.get(targetContext()).messages
        ConversationFixture.messages(conversation.id, selfAci).forEach { messages.insertMessage(it, incoming = false) }
    }
    conversation
}

/** How many rows [mixedHeightMessages] builds: over the 80 MSGR-3.12-ANDROID asks for, inside one MESSAGE_PAGE window. */
const val MIXED_HEIGHT_COUNT = 84

/**
 * MSGR-3.12-ANDROID: [count] text rows, oldest first, alternating between Mara and this device ([selfAci]), whose
 * heights genuinely differ — one-liners, two-line bodies, multi-paragraph bodies, and every fifth row quoting the one
 * before it — so keyboard and composer resizing is exercised over an uneven list, not a ruler of equal rows. Ids are
 * "h0".."h<count-1>"; each body starts "Row <i>", and every fourth row's body is exactly that.
 */
fun mixedHeightMessages(
    conversationId: String,
    selfAci: String,
    count: Int = MIXED_HEIGHT_COUNT,
): List<MessageRow> {
    val start = ConversationFixture.at(8, 0)
    val sender = { i: Int -> if (i % 2 == 0) ConversationFixture.MARA_ACI else selfAci }
    return List(count) { i ->
        MessageRow(
            id = "h$i",
            conversationId = conversationId,
            senderAci = sender(i),
            sentAt = start + i * 60_000L,
            body = mixedHeightBody(i),
            status = MessageStatus.Read,
            quote = if (i % 5 == 4) Quote(start + (i - 1) * 60_000L, sender(i - 1), mixedHeightBody(i - 1)) else null,
        )
    }
}

private fun mixedHeightBody(i: Int): String = when (i % 4) {
    0 -> "Row $i"
    1 -> "Row $i: a reply long enough to wrap onto a second line of a phone-width bubble."
    2 -> "Row $i: " + "a paragraph that keeps going well past the width of one line. ".repeat(4) + "\n\nA second paragraph."
    else -> "Row $i, short again"
}

/**
 * The fixture conversation holding [mixedHeightMessages] instead of the artboard's six, written through the DAOs
 * like [seedConversationFixture] (already read, so opening it marks nothing and sends nothing).
 */
fun seedMixedHeightConversation(selfAci: String = SERVED_ACI): ConversationRow = runBlocking {
    val conversation = ConversationFixture.conversation()
    conversationDao().upsert(conversation)
    withContext(MsgrDb.dispatcher) {
        val messages = MsgrDb.get(targetContext()).messages
        mixedHeightMessages(conversation.id, selfAci).forEach { messages.insertMessage(it, incoming = false) }
    }
    conversation
}

/** Rows the MSGR-3.13-ANDROID screen tests seed: over the 80 the ticket asks for, inside one MESSAGE_PAGE window. */
const val RETENTION_SCREEN_COUNT = 96

/** Rows the MSGR-3.13-ANDROID route test seeds: past one MESSAGE_PAGE (100), so the oldest page loads on scroll. */
const val RETENTION_ROUTE_COUNT = 120

/**
 * MSGR-3.13-ANDROID: [count] rows, oldest first, ids "h0".."h<count-1>", with EXPIRY DISABLED — every row carries
 * expireTimerSeconds = 0 and no expire_at, and every row is already read — so under ExpiryRules nothing in it can
 * legitimately disappear: any row missing from the screen is a retention defect, never a timer. The mix:
 * - text rows of [mixedHeightBody]'s heights (one-liners, wrapped, multi-paragraph), every fifth one quoting the row
 *   before it;
 * - system rows: a timer row ("disappearing messages off", body 0) at every i % 10 == 3 and a safety-number notice at
 *   every i % 30 == 13 in place of that timer row;
 * - attachment placeholders at every i % 10 == 7: a view-once photo (i % 20 == 7) or a voice note (i % 20 == 17),
 *   stored with NO attachment row, so nothing downloads, decrypts or consumes them — the placeholder is the only form
 *   they ever render in. With [withAttachments] the view-once slots are instead photo rows ([MessageKind.Attachment])
 *   holding one Pending [attachmentPointer] each, for screen tests that change a placeholder's height; never seeded
 *   into msgr.db, where the attachment runtime would try to download them.
 *
 * The first and last rows (h0 and h<count-1>) are always text: the "seeded first and last message" of the ticket.
 * Outgoing rows (this device, [selfAci]) take [outgoingStatus], so a receipt can still move them forward.
 */
fun retentionMessages(
    conversationId: String,
    selfAci: String,
    count: Int = RETENTION_SCREEN_COUNT,
    withAttachments: Boolean = false,
    outgoingStatus: MessageStatus = MessageStatus.Read,
): List<MessageRow> {
    val start = ConversationFixture.at(6, 0)
    val sender = { i: Int -> if (i % 2 == 0) ConversationFixture.MARA_ACI else selfAci }
    return List(count) { i ->
        val base =
            MessageRow(
                id = "h$i",
                conversationId = conversationId,
                senderAci = sender(i),
                sentAt = start + i * 60_000L,
                status = if (sender(i) == selfAci) outgoingStatus else MessageStatus.Read,
                expireTimerSeconds = 0,
            )
        val text = i == 0 || i == count - 1
        when {
            text -> base.copy(body = mixedHeightBody(i))
            i % 30 == 13 ->
                base.copy(senderAci = ConversationFixture.MARA_ACI, kind = MessageKind.SafetyNumberChange, status = null)
            i % 10 == 3 -> base.copy(body = "0", kind = MessageKind.TimerUpdate, status = null)
            i % 20 == 7 && withAttachments ->
                base.copy(
                    kind = MessageKind.Attachment,
                    attachments = listOf(StoredAttachment(0, attachmentPointer("h$i"), AttachmentState.Pending)),
                )
            i % 20 == 7 -> base.copy(kind = MessageKind.ViewOnce)
            i % 20 == 17 -> base.copy(body = "42000", kind = MessageKind.Voice)
            i % 5 == 4 ->
                base.copy(
                    body = mixedHeightBody(i),
                    quote = Quote(start + (i - 1) * 60_000L, sender(i - 1), mixedHeightBody(i - 1)),
                )
            else -> base.copy(body = mixedHeightBody(i))
        }
    }
}

/** A photo (not view-once) JPEG pointer for screen tests; its key material is filler, never opened. */
fun attachmentPointer(id: String): AttachmentPointer = AttachmentPointer(
    attachmentId = "att-$id",
    key = ByteArray(32),
    nonce = ByteArray(12),
    digest = ByteArray(32),
    size = 1_000,
    contentType = "image/jpeg",
    viewOnce = false,
)

/**
 * MSGR-3.13-ANDROID: the fixture conversation, expiry OFF (expireTimerSeconds = 0), holding [count]
 * [retentionMessages] (no attachment rows), written through the DAOs on the single writer like
 * [seedMixedHeightConversation]: already read, so opening it marks nothing and sends nothing. Outgoing rows are Sent,
 * so a test can move them forward with a receipt.
 */
fun seedRetentionConversation(
    count: Int = RETENTION_ROUTE_COUNT,
    selfAci: String = SERVED_ACI,
): List<MessageRow> = runBlocking {
    val conversation = ConversationFixture.conversation().copy(expireTimerSeconds = 0)
    conversationDao().upsert(conversation)
    val rows = retentionMessages(conversation.id, selfAci, count, outgoingStatus = MessageStatus.Sent)
    withContext(MsgrDb.dispatcher) {
        val messages = MsgrDb.get(targetContext()).messages
        rows.forEach { check(messages.insertMessage(it, incoming = false)) { "seeding ${it.id} was refused" } }
    }
    rows
}
