package app.msgr.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.ConversationDao
import app.msgr.android.db.ConversationDeletion
import app.msgr.android.db.MessageDao
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.SettingsDao
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ConversationDeletionTest {
    @Test
    fun disbandPurgesThroughCutoffAndPersistsItsMarkerAcrossRetry() = runBlocking {
        val name = "conversation-disband-${UUID.randomUUID()}.db"
        val key = ByteArray(32).also(SecureRandom()::nextBytes)
        val sql = MsgrDb.openEncrypted(targetContext(), name, key)
        try {
            val conversations = ConversationDao(sql)
            val messages = MessageDao(sql, conversations)
            val deletion = ConversationDeletion(sql, conversations, messages, SettingsDao(sql))
            val peer = UUID.randomUUID().toString()
            val id = conversations.createOrOpenDirect(peer)
            withContext(MsgrDb.dispatcher) {
                for (timestamp in listOf(5L, 15L)) {
                    messages.insertMessage(
                        MessageRow(
                            id = "message-$timestamp",
                            conversationId = id,
                            senderAci = peer,
                            sentAt = timestamp,
                            receivedAt = timestamp,
                            body = "message",
                            status = MessageStatus.Delivered,
                        ),
                        incoming = true,
                    )
                }
            }

            assertEquals(listOf("message-5"), deletion.direct(peer, 10).map { it.id })
            assertEquals(emptyList<MessageRow>(), deletion.direct(peer, 10))
            withContext(MsgrDb.dispatcher) {
                assertEquals(10L, deletion.cutoff(peer))
                assertEquals(listOf("message-15"), messages.messages(id).map { it.id })
                assertEquals(1, conversations.conversationNow(id)?.unreadCount)
            }

            assertEquals(listOf("message-15"), deletion.direct(peer, 20).map { it.id })
            withContext(MsgrDb.dispatcher) {
                assertNull(conversations.conversationNow(id))
                assertEquals(emptyList<MessageRow>(), messages.messages(id))
            }
        } finally {
            sql.close()
            targetContext().deleteDatabase(name)
        }
        Unit
    }
}
