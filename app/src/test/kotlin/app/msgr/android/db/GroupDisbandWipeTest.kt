package app.msgr.android.db

import android.app.Application
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import app.msgr.android.attachments.EncryptedAttachmentStore
import app.msgr.android.messaging.AppGroupWiper
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.ContentCodec
import app.msgr.core.db.MsgrMigrations
import app.msgr.core.db.SchemaMigrator
import app.msgr.core.db.SqlExecutor
import app.msgr.core.groups.GroupClient
import app.msgr.core.groups.GroupDisband
import app.msgr.core.groups.GroupDistribution
import app.msgr.core.groups.GroupFailure
import app.msgr.core.groups.GroupMember
import app.msgr.core.groups.GroupOutcome
import app.msgr.core.groups.GroupRecord
import app.msgr.core.groups.GroupRole
import app.msgr.core.groups.GroupState
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.ContentSender
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.SendResult
import app.msgr.core.messaging.StoredAttachment
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * MSGR-33.3-ANDROID AC3/AC4 over the REAL repository classes — GroupDao, MessageDao, ConversationDao and msgr.db's
 * sender_keys table, every migration applied — on Robolectric's in-memory SQLite (GroupWipeTest's harness), with the
 * production [GroupDisband] and [AppGroupWiper]: after a 204 the group's conversation, messages, attachment rows and
 * files under filesDir, group key, roster and sender keys are gone, and one groupDisband went to each roster account;
 * after a 403 or no answer every row and file is still there and no groupDisband was sent.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class GroupDisbandWipeTest {
    private lateinit var context: Application
    private lateinit var db: SupportSQLiteDatabase
    private lateinit var groups: GroupDao
    private lateinit var messages: MessageDao
    private lateinit var files: EncryptedAttachmentStore
    private val requests = mutableListOf<HttpRequest>()
    private val documents = mutableListOf<Pair<String, String>>()
    private val cancelled = mutableListOf<String>()

    @Before
    fun openDatabase() {
        context = RuntimeEnvironment.getApplication()
        val config =
            SupportSQLiteOpenHelper.Configuration
                .builder(context)
                .name(null)
                .callback(NoOpCallback)
                .build()
        db = FrameworkSQLiteOpenHelperFactory().create(config).writableDatabase
        SchemaMigrator(MsgrMigrations.ALL).migrate(Executor(db))
        val conversations = ConversationDao(db)
        messages = MessageDao(db, conversations)
        groups = GroupDao(db, conversations, messages)
        files = EncryptedAttachmentStore(context)
    }

    @After
    fun closeDatabase() {
        db.close()
        File(context.filesDir, "attachments").deleteRecursively()
    }

    /** The admin's held group: a photo with its file, a text, a reaction, a pin, sender keys. */
    private fun seed() {
        groups.putGroup(
            GroupRecord(
                id = GROUP,
                revision = 4,
                members = listOf(GroupMember(SELF, GroupRole.Admin), GroupMember(PEER, GroupRole.Member)),
                state = GroupState("Tenants Union"),
                key = ByteArray(32) { 0x55 },
                distributionId = OWN_DISTRIBUTION,
            ),
        )
        groups.groupConversation(GROUP, "Tenants Union", 0, T0)
        val pointer = AttachmentPointer("att-1", ByteArray(32), ByteArray(12), ByteArray(32), 64, "image/jpeg")
        val photo =
            MessageRow("m-photo", GROUP, PEER, T0 + 1, receivedAt = T0 + 1, body = "photo")
                .copy(attachments = listOf(StoredAttachment(0, pointer, AttachmentState.Ready)))
        check(messages.insertMessage(photo, incoming = true)) { "insert photo" }
        val text = MessageRow("m-text", GROUP, SELF, T0 + 2, receivedAt = T0 + 2, body = "hello")
        check(messages.insertMessage(text, incoming = false)) { "insert text" }
        messages.putReaction("m-photo", SELF, "👍")
        messages.putPin(GROUP, "m-text", T0 + 3)
        groups.recordDistribution(GROUP, PEER, 1, MEMBER_DISTRIBUTION)
        listOf(OWN_DISTRIBUTION, MEMBER_DISTRIBUTION, GroupDistribution.initialId(GROUP)).forEach { id ->
            db.execSQL(
                "INSERT INTO sender_keys (address, device_id, distribution_id, record) VALUES (?, 1, ?, ?)",
                arrayOf<Any?>(PEER, id.toString(), byteArrayOf(1, 2, 3)),
            )
        }
        files.file("m-photo", 0).apply { parentFile?.mkdirs() }.writeBytes(ByteArray(64) { 1 })
    }

    /** The production disband over these DAOs; the relay answers DELETE with [answer] (a throw: no answer). */
    private fun disband(answer: () -> HttpResponse): GroupOutcome {
        val relay =
            object : HttpTransport {
                override fun execute(request: HttpRequest): HttpResponse {
                    requests += request
                    return answer()
                }
            }
        val wiper = AppGroupWiper(groups, files::deleteMessage) { cancelled += it }
        val client = GroupClient(relay) { wiper.wipe(it) }
        val oneToOne =
            ContentSender { peer, content, _ ->
                documents += peer to ContentCodec.encodeJson(content)
                SendResult.Sent
            }
        return GroupDisband(groups, client, oneToOne, wiper, SELF, { T0 }).disband(GROUP)
    }

    private fun count(
        sql: String,
        vararg args: Any?,
    ): Long = db.query(sql, args).use { cursor ->
        check(cursor.moveToFirst()) { "no row for $sql" }
        cursor.getLong(0)
    }

    /** The group's rows, table by table. */
    private fun groupRows(): Map<String, Long> {
        val ids = "SELECT id FROM messages WHERE conversation_id = ?"
        val keys = listOf(OWN_DISTRIBUTION, MEMBER_DISTRIBUTION, GroupDistribution.initialId(GROUP))
        return mapOf(
            "conversations" to count("SELECT COUNT(*) FROM conversations WHERE id = ?", GROUP),
            "messages" to count("SELECT COUNT(*) FROM messages WHERE conversation_id = ?", GROUP),
            "attachments" to count("SELECT COUNT(*) FROM attachments WHERE message_id IN ($ids)", GROUP),
            "reactions" to count("SELECT COUNT(*) FROM reactions WHERE message_id IN ($ids)", GROUP),
            "pins" to count("SELECT COUNT(*) FROM pins WHERE conversation_id = ?", GROUP),
            "groups (the group key)" to count("SELECT COUNT(*) FROM groups WHERE id = ?", GROUP),
            "group_members" to count("SELECT COUNT(*) FROM group_members WHERE group_id = ?", GROUP),
            "sender_keys" to
                count(
                    "SELECT COUNT(*) FROM sender_keys WHERE distribution_id IN (?, ?, ?)",
                    *keys.map { it.toString() }.toTypedArray(),
                ),
        )
    }

    @Test
    fun `a 204 sends the groupDisband to the roster and wipes the group's rows, keys and files`() {
        seed()
        val before = groupRows()
        assertTrue("seeded rows $before", before.values.all { it > 0 })

        val outcome = disband { HttpResponse(204, "") }

        assertEquals("the disband", GroupOutcome.Done, outcome)
        assertEquals("requests", listOf(HttpMethod.DELETE to "/groups/$GROUP"), requests.map { it.method to it.path })
        val expected = """{"groupId":"$GROUP","kind":"groupDisband","timestamp":$T0,"v":1}"""
        assertEquals("documents", listOf(SELF to expected, PEER to expected), documents.sortedBy { it.first })
        val after = groupRows()
        assertTrue("rows left after the disband: $after", after.values.all { it == 0L })
        assertFalse("the photo's file under filesDir/attachments", files.file("m-photo", 0).exists())
        assertEquals("notifications cancelled", listOf(GROUP), cancelled)
    }

    @Test
    fun `a 403 sends nothing and keeps every row, key and file`() {
        seed()
        val before = groupRows()

        val outcome = disband { HttpResponse(403, """{"error":{"code":"FORBIDDEN"}}""") }

        assertEquals("the disband", GroupFailure.NotAllowed, outcome)
        assertKept(before, "after a 403")
    }

    @Test
    fun `no answer sends nothing and keeps every row, key and file`() {
        seed()
        val before = groupRows()

        val outcome = disband { throw IOException("offline") }

        assertEquals("the disband", GroupFailure.NetworkUnavailable, outcome)
        assertKept(before, "after no answer")
    }

    private fun assertKept(
        before: Map<String, Long>,
        why: String,
    ) {
        assertEquals("$why: requests", 1, requests.size)
        assertEquals("$why: documents sent", emptyList<Any>(), documents)
        assertEquals("$why: rows", before, groupRows())
        assertTrue("$why: the photo's file", files.file("m-photo", 0).isFile)
        assertEquals("$why: notifications cancelled", emptyList<String>(), cancelled)
    }

    /** msgr.db's migrator over the test database, as MsgrDb runs it. */
    private class Executor(
        private val db: SupportSQLiteDatabase,
    ) : SqlExecutor {
        override fun execSQL(
            sql: String,
            args: Array<out Any?>,
        ) {
            if (args.isEmpty()) db.execSQL(sql) else db.execSQL(sql, args)
        }

        override fun queryLong(sql: String): Long? = db.query(sql).use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
        }

        override fun <T> inTransaction(block: () -> T): T {
            db.beginTransaction()
            try {
                return block().also { db.setTransactionSuccessful() }
            } finally {
                db.endTransaction()
            }
        }
    }

    private object NoOpCallback : SupportSQLiteOpenHelper.Callback(1) {
        override fun onCreate(db: SupportSQLiteDatabase) = Unit

        override fun onUpgrade(
            db: SupportSQLiteDatabase,
            oldVersion: Int,
            newVersion: Int,
        ) = Unit
    }

    private companion object {
        const val T0 = 1_800_000_000_000L
        const val GROUP = "00000000-0000-4000-8000-0000000000aa"
        const val SELF = "0a000000-0000-4000-8000-00000000000a"
        const val PEER = "0b000000-0000-4000-8000-00000000000b"
        val OWN_DISTRIBUTION: UUID = UUID.fromString("11111111-2222-4333-8444-555555555555")
        val MEMBER_DISTRIBUTION: UUID = UUID.fromString("22222222-3333-4444-8555-666666666666")
    }
}
