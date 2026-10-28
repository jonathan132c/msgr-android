package app.msgr.android

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.ConversationDao
import app.msgr.android.db.MessageDao
import app.msgr.android.db.MsgrDb
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.StoredAttachment
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import java.util.UUID

/**
 * MSGR-2.11-ANDROID: an archive carries a direct conversation's title derived without the device contact name, and
 * the restore (ConversationDao.importNow over SQLCipher) prefers what this device knows — ProfileDao's titleFor — and
 * otherwise keeps that archived human title, so the chat list and its photos preview never show the raw aci.
 */
@RunWith(AndroidJUnit4::class)
class RestoredDirectTitleTest {
    private val name = "restore-title-${UUID.randomUUID()}.db"
    private val db: SupportSQLiteDatabase =
        MsgrDb.openEncrypted(targetContext(), name, ByteArray(KEY_BYTES).also(SecureRandom()::nextBytes))
    private val conversations =
        ConversationDao(db).also { dao -> dao.titleFor = { aci -> KNOWN_NAME.takeIf { aci == KNOWN } } }
    private val store = MessageDao(db, conversations)

    @After
    fun deleteDatabase() {
        db.close()
        targetContext().deleteDatabase(name)
    }

    @Test
    fun aRestoredDirectConversationTakesTheLocalTitleAndItsPhotosPreviewNamesItNeverTheAci() {
        val photos =
            MessageRow(
                "photos",
                "known",
                KNOWN,
                T0,
                status = MessageStatus.Read,
                kind = MessageKind.Attachment,
                attachments = (0 until PHOTOS).map { StoredAttachment(it, pointer("p$it"), AttachmentState.Pending) },
            )
        val imported =
            store.importBackupStream { sink ->
                sink.conversation(ConversationRow("known", ConversationKind.Direct, peerAci = KNOWN, title = KNOWN))
                sink.conversation(
                    ConversationRow("other", ConversationKind.Direct, peerAci = OTHER, title = OTHER_ARCHIVED),
                )
                sink.conversation(ConversationRow("group", ConversationKind.Group, title = GROUP_TITLE))
                sink.archiveMessage(photos)
            }

        assertTrue("the restore was refused", imported)
        val titles = store.allConversations().associate { it.id to it.title }
        val expected = mapOf("known" to KNOWN_NAME, "other" to OTHER_ARCHIVED, "group" to GROUP_TITLE)
        assertEquals("restored titles $titles", expected, titles)
        assertFalse("a restored title is a raw aci: $titles", titles.values.any { it == KNOWN || it == OTHER })
        val known = checkNotNull(store.conversation("known")) { "the known conversation was not restored" }
        val preview = ChatListFormat.preview(known).text
        assertEquals("restored preview $preview", "$KNOWN_NAME sent $PHOTOS photos", preview)
        assertFalse("the preview shows the raw aci: $preview", KNOWN in preview)
    }

    private fun pointer(id: String) = AttachmentPointer(
        attachmentId = id,
        key = ByteArray(32) { 1 },
        nonce = ByteArray(12) { 2 },
        digest = ByteArray(32) { 3 },
        size = 1_000,
        contentType = "image/jpeg",
        width = 4,
        height = 3,
    )

    private companion object {
        const val KEY_BYTES = 32
        const val T0 = 1_700_000_000_000L
        const val PHOTOS = 2
        const val KNOWN = "00000000-0000-4000-8000-00000000000b"
        const val OTHER = "00000000-0000-4000-8000-00000000000c"
        const val KNOWN_NAME = "Ana"
        const val OTHER_ARCHIVED = "bea.42"
        const val GROUP_TITLE = "Team"
    }
}
