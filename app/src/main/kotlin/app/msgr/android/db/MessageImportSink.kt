package app.msgr.android.db

import androidx.sqlite.db.SupportSQLiteDatabase
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.messaging.BackupImportSink
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.StoredPin
import app.msgr.core.messaging.StoredReaction

/**
 * MessageDao.importBackupStream's raw writes (MSGR-9.2-ANDROID), inside its one transaction: [writeRow] is MessageDao's
 * row-and-children write and [findMessage] its target lookup, so the restore goes through the same writes as a send.
 */
internal class MessageImportSink(
    private val sql: SupportSQLiteDatabase,
    private val conversations: ConversationDao,
    private val actions: ActionRows,
    private val writeRow: (MessageRow) -> Unit,
    private val findMessage: (conversationId: String, senderAci: String, sentAt: Long) -> MessageRow?,
) : BackupImportSink {
    override fun conversation(id: String): ConversationRow? = conversations.conversationNow(id)

    override fun conversationCount(): Int = sql.query("SELECT COUNT(*) FROM conversations")
        .use {
            it.moveToFirst()
            it.getInt(0)
        }

    override fun conversation(row: ConversationRow) = conversations.importNow(listOf(row))

    override fun message(row: MessageRow) = writeRow(row)

    override fun findMessage(
        conversationId: String,
        senderAci: String,
        sentAt: Long,
    ): MessageRow? = findMessage.invoke(conversationId, senderAci, sentAt)

    override fun reaction(reaction: StoredReaction) = actions.putReaction(
        reaction.messageId,
        reaction.authorAci,
        reaction.emoji,
    )

    override fun pin(pin: StoredPin) = actions.putPin(pin.conversationId, pin.messageId, pin.pinnedAt)
}
