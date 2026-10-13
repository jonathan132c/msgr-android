package app.msgr.android

import app.msgr.android.db.MsgrDb
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Quote
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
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

/** A view-once JPEG pointer for screen tests; its key material is filler, never opened. */
fun viewOncePointer(id: String): AttachmentPointer = AttachmentPointer(
    attachmentId = "att-$id",
    key = ByteArray(32),
    nonce = ByteArray(12),
    digest = ByteArray(32),
    size = 1_000,
    contentType = "image/jpeg",
    viewOnce = true,
)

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
