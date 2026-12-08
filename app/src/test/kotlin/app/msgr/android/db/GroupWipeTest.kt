package app.msgr.android.db

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.database.sqlite.SQLiteException
import androidx.core.app.NotificationCompat
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.SupportSQLiteStatement
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import app.msgr.android.attachments.EncryptedAttachmentStore
import app.msgr.android.messaging.AppGroupWiper
import app.msgr.android.notify.MessageNotifier
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Quote
import app.msgr.core.db.MsgrMigrations
import app.msgr.core.db.SchemaMigrator
import app.msgr.core.db.SqlExecutor
import app.msgr.core.groups.GroupClient
import app.msgr.core.groups.GroupDistribution
import app.msgr.core.groups.GroupManager
import app.msgr.core.groups.GroupMember
import app.msgr.core.groups.GroupReceiver
import app.msgr.core.groups.GroupRecord
import app.msgr.core.groups.GroupRole
import app.msgr.core.groups.GroupSender
import app.msgr.core.groups.GroupState
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.ContentSender
import app.msgr.core.messaging.EnvelopeOutcome
import app.msgr.core.messaging.EnvelopeProcessor
import app.msgr.core.messaging.IncomingEnvelope
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageReceiver
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessagingPrefs
import app.msgr.core.messaging.OwnDeviceSessions
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.StoredAttachment
import app.msgr.core.messaging.TypingState
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

/**
 * MSGR-33.13-ANDROID AC3: wiping a held group over the REAL repository classes — GroupDao, MessageDao, ConversationDao
 * and msgr.db's sender_keys table, every migration applied — on an in-memory database (Robolectric's SQLite: the DAOs
 * speak SupportSQLiteDatabase, so the SQL is msgr.db's own; SQLCipher's encryption is pinned on a device by
 * SqlGroupStoreContractTest's wipe case). The production [AppGroupWiper] runs the one transaction (counted at the
 * database seam, and rolled back whole by an injected mid-wipe fault), then deletes the attachment files under
 * filesDir and cancels the conversation's notifications through the real MessageNotifier. A group envelope that
 * arrives afterward goes through the production EnvelopeProcessor → MessageReceiver → GroupReceiver and is acknowledged
 * and dropped, recreating nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class GroupWipeTest {
    private lateinit var context: Application
    private lateinit var real: SupportSQLiteDatabase
    private lateinit var db: CountingDatabase
    private lateinit var conversations: ConversationDao
    private lateinit var messages: MessageDao
    private lateinit var groups: GroupDao
    private lateinit var files: EncryptedAttachmentStore
    private lateinit var notifications: NotificationManager
    private lateinit var wiper: AppGroupWiper

    @Before
    fun openDatabase() {
        context = RuntimeEnvironment.getApplication()
        val config =
            SupportSQLiteOpenHelper.Configuration
                .builder(context)
                .name(null)
                .callback(NoOpCallback)
                .build()
        real = FrameworkSQLiteOpenHelperFactory().create(config).writableDatabase
        SchemaMigrator(MsgrMigrations.ALL).migrate(Executor(real))
        db = CountingDatabase(real)
        conversations = ConversationDao(db)
        messages = MessageDao(db, conversations)
        groups = GroupDao(db, conversations, messages)
        files = EncryptedAttachmentStore(context)
        notifications = context.getSystemService(NotificationManager::class.java)
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        MessageNotifier.createChannel(context)
        wiper = AppGroupWiper(groups, files::deleteMessage) { MessageNotifier.cancel(context, it) }
    }

    @After
    fun closeDatabase() {
        notifications.cancelAll()
        real.close()
        File(context.filesDir, "attachments").deleteRecursively()
    }

    /** A held group with every kind of row, a draft, sender keys, files and a posted notification, plus a 1:1 chat. */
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
        val conversation = groups.groupConversation(GROUP, "Tenants Union", 0, T0)
        runBlocking { conversations.upsert(conversation.copy(draft = "unsent draft")) }
        val photo = row("m-photo", PEER, T0 + 1).copy(attachments = listOf(attachment()))
        listOf(
            photo,
            row("m-text", SELF, T0 + 2),
            row("m-system", SELF, T0 + 3).copy(kind = MessageKind.MembersAdded, body = "[\"Mara\"]"),
        ).forEach { check(messages.insertMessage(it, incoming = it.senderAci != SELF)) { "insert ${it.id}" } }
        messages.putReaction("m-photo", SELF, "👍")
        messages.putPin(GROUP, "m-text", T0 + 4)
        check(messages.applyEdit("m-text", "edited", T0 + 5)) { "edit" }
        groups.recordDistribution(GROUP, PEER, 1, MEMBER_DISTRIBUTION)
        groups.markDisbandPending(GROUP)
        listOf(OWN_DISTRIBUTION, MEMBER_DISTRIBUTION, GroupDistribution.initialId(GROUP), OTHER_DISTRIBUTION)
            .forEach { senderKey(it) }
        files.file("m-photo", 0).apply { parentFile?.mkdirs() }.writeBytes(ByteArray(64) { 1 })
        val direct = conversations.directConversationNow(PEER, T0)
        check(messages.insertMessage(row("d-text", PEER, T0 + 6, direct.id), incoming = true)) { "insert d-text" }
        val notification =
            NotificationCompat
                .Builder(context, MessageNotifier.CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentText("New message")
                .build()
        notifications.notify(GROUP, MESSAGE_NOTIFICATION_ID, notification)
    }

    private fun row(
        id: String,
        sender: String,
        sentAt: Long,
        conversationId: String = GROUP,
    ) = MessageRow(id, conversationId, sender, sentAt, receivedAt = sentAt, body = "body $id")

    private fun attachment() = StoredAttachment(
        0,
        AttachmentPointer("att-1", ByteArray(32), ByteArray(12), ByteArray(32), 64, "image/jpeg"),
        AttachmentState.Ready,
    )

    private fun senderKey(
        distribution: UUID,
        address: String = PEER,
    ) {
        real.execSQL(
            "INSERT INTO sender_keys (address, device_id, distribution_id, record) VALUES (?, 1, ?, ?)",
            arrayOf<Any?>(address, distribution.toString(), byteArrayOf(1, 2, 3)),
        )
    }

    private fun count(
        sql: String,
        vararg args: Any?,
    ): Long = real.query(sql, args).use { cursor ->
        check(cursor.moveToFirst()) { "no row for $sql" }
        cursor.getLong(0)
    }

    /**
     * The group's rows, table by table — every one must be 0 after a wipe, and none 0 before. [bookkeeping] false skips
     * group_distributions (the fault-injection case drops that table).
     */
    private fun groupRows(bookkeeping: Boolean = true): Map<String, Long> {
        val ids = "SELECT id FROM messages WHERE conversation_id = ?"
        val keys = listOf(OWN_DISTRIBUTION, MEMBER_DISTRIBUTION, GroupDistribution.initialId(GROUP))
        return buildMap {
            if (bookkeeping) {
                put("group_distributions", count("SELECT COUNT(*) FROM group_distributions WHERE group_id = ?", GROUP))
            }
            put("conversations (incl. the draft)", count("SELECT COUNT(*) FROM conversations WHERE id = ?", GROUP))
            put("messages (incl. system rows)", count("SELECT COUNT(*) FROM messages WHERE conversation_id = ?", GROUP))
            put("attachments", count("SELECT COUNT(*) FROM attachments WHERE message_id IN ($ids)", GROUP))
            put("reactions", count("SELECT COUNT(*) FROM reactions WHERE message_id IN ($ids)", GROUP))
            put("message_edits", count("SELECT COUNT(*) FROM message_edits WHERE message_id = 'm-text'"))
            put("pins", count("SELECT COUNT(*) FROM pins WHERE conversation_id = ?", GROUP))
            put("groups (the group key)", count("SELECT COUNT(*) FROM groups WHERE id = ?", GROUP))
            put("group_members", count("SELECT COUNT(*) FROM group_members WHERE group_id = ?", GROUP))
            val senderKeys = "SELECT COUNT(*) FROM sender_keys WHERE distribution_id IN (?, ?, ?)"
            put("sender_keys", count(senderKeys, *keys.map { it.toString() }.toTypedArray()))
            val pending = "SELECT COUNT(*) FROM group_disbands_pending WHERE group_id = ?"
            put("group_disbands_pending", count(pending, GROUP))
        }
    }

    @Test
    fun `a wipe deletes every row of the group in one transaction, then its files and notifications`() {
        seed()
        val before = groupRows()
        assertTrue("seeded rows $before", before.values.all { it > 0 })
        assertTrue("seeded file", files.file("m-photo", 0).isFile)
        assertEquals("posted notifications", 1, notifications.activeNotifications.size)
        db.transactions = 0

        val wiped = wiper.wipe(GROUP)

        assertNotNull("the wipe's answer", wiped)
        assertEquals("transactions the wipe ran", 1, db.transactions)
        assertEquals("wiped message ids", listOf("m-photo", "m-system", "m-text"), wiped?.messageIds?.sorted())
        val after = groupRows()
        assertTrue("rows left after the wipe: $after", after.values.all { it == 0L })
        assertFalse("the photo's file under filesDir/attachments", files.file("m-photo", 0).exists())
        assertFalse("the photo's directory", File(File(context.filesDir, "attachments"), "m-photo").exists())
        assertEquals("notifications left", 0, notifications.activeNotifications.size)
        assertEquals("another group's sender key", 1L, count(SENDER_KEY_BY_ID, OTHER_DISTRIBUTION.toString()))
        val direct = conversations.findDirectNow(PEER)
        assertEquals("the 1:1 chat's kind", ConversationKind.Direct, direct?.kind)
        assertEquals("the 1:1 chat's rows", listOf("d-text"), messages.messages(checkNotNull(direct).id).map { it.id })
        assertNull("a second wipe", wiper.wipe(GROUP))
    }

    /**
     * A distribution id filed under this group by one sender (here another group's id, as a hostile SKDM could name)
     * deletes only THAT sender's key for it: this device's own key and every other member's key for the other group's
     * id survive the wipe.
     */
    @Test
    fun `a wipe deletes only the recorded sender's key for a recorded id, never another group's keys`() {
        seed()
        groups.recordDistribution(GROUP, PEER, 1, OTHER_DISTRIBUTION)
        senderKey(OTHER_DISTRIBUTION, address = SELF)
        senderKey(OTHER_DISTRIBUTION, address = THIRD)

        wiper.wipe(GROUP)

        val keyOf = "SELECT COUNT(*) FROM sender_keys WHERE distribution_id = ? AND address = ?"
        val other = OTHER_DISTRIBUTION.toString()
        assertEquals("this device's own key for the other group", 1L, count(keyOf, other, SELF))
        assertEquals("another member's key for the other group", 1L, count(keyOf, other, THIRD))
        assertEquals("the recorded sender's key for the recorded id", 0L, count(keyOf, other, PEER))
    }

    @Test
    fun `a fault mid-wipe rolls the whole transaction back and deletes no file or notification`() {
        seed()
        val before = groupRows(bookkeeping = false)
        // Messages and their children are deleted before the sender keys; without this table that step throws.
        real.execSQL("DROP TABLE group_distributions")

        assertThrows(SQLiteException::class.java) { wiper.wipe(GROUP) }

        assertEquals("rows after a failed wipe", before, groupRows(bookkeeping = false))
        assertTrue("the photo's file after a failed wipe", files.file("m-photo", 0).isFile)
        assertEquals("notifications after a failed wipe", 1, notifications.activeNotifications.size)
    }

    /**
     * The wipe deletes the conversation's rows set-based: its statement count does not grow with the message count, and
     * the per-row quote scrub (a conversation-wide UPDATE per message, ~N²/2 row visits) never runs — every reply that
     * could quote a deleted row goes in the same transaction. Every child table of those messages is left empty.
     */
    @Test
    fun `a wipe deletes a long quoting thread set-based, with no per-message quote scrub`() {
        seed()
        val thread =
            (1..THREAD).map { i ->
                val sender = if (i % 2 == 0) SELF else PEER
                val quoted = if (i == 1) null else Quote(T0 + 100 + i - 1, PEER, "earlier")
                row("q-$i", sender, T0 + 100 + i).copy(quote = quoted)
            }
        thread.forEach { check(messages.insertMessage(it, incoming = it.senderAci != SELF)) { "insert ${it.id}" } }
        real.execSQL("INSERT INTO outbox (message_id, next_attempt_at) VALUES ('q-2', 0)")
        real.execSQL("INSERT INTO message_link_previews (message_id, url) VALUES ('q-3', 'https://example.org')")
        real.execSQL(
            """INSERT INTO message_story_quotes (message_id, author_aci, story_timestamp) VALUES ('q-4', ?, 1)""",
            arrayOf<Any?>(PEER),
        )
        db.executions = 0
        db.quoteScrubs = 0

        val wiped = wiper.wipe(GROUP)

        assertEquals("wiped message ids", THREAD + 3, wiped?.messageIds?.size)
        assertEquals("per-message quote scrubs the wipe ran", 0, db.quoteScrubs)
        assertTrue("compiled statements executed for $THREAD messages: ${db.executions}", db.executions < THREAD)
        val wipedIds = "message_id LIKE 'q-%' OR message_id IN ('m-photo', 'm-text', 'm-system')"
        val children =
            listOf("attachments", "outbox", "reactions", "message_edits", "pins", "message_link_previews")
                .plus("message_story_quotes")
                .associateWith { count("SELECT COUNT(*) FROM $it WHERE $wipedIds") }
        assertTrue("child rows left: $children", children.values.all { it == 0L })
        assertEquals("messages left", 0L, count("SELECT COUNT(*) FROM messages WHERE conversation_id = ?", GROUP))
    }

    @Test
    fun `a group envelope for the wiped group is acknowledged and dropped without recreating any row`() {
        seed()
        wiper.wipe(GROUP)
        val conversationsBefore = count("SELECT COUNT(*) FROM conversations")
        val processor = EnvelopeProcessor(receiver(), messages, { T0 })
        val late =
            IncomingEnvelope(
                guid = UUID.randomUUID().toString(),
                type = "ciphertext",
                sourceAci = PEER,
                sourceDeviceId = 1,
                timestamp = T0 + 10,
                content = "AAAA",
                groupId = GROUP,
            )

        val outcome = processor.process(late)

        assertEquals("the late envelope's outcome", EnvelopeOutcome.Ack(ReceiveResult.Ignored), outcome)
        assertTrue("the late envelope's guid is recorded (acknowledged)", messages.isProcessed(late.guid))
        assertTrue("rows recreated: ${groupRows()}", groupRows().values.all { it == 0L })
        assertEquals("conversations", conversationsBefore, count("SELECT COUNT(*) FROM conversations"))
    }

    /** The production receive path over these DAOs; the relay answers every group route 404 (the group is gone). */
    private fun receiver(): MessageReceiver {
        val protocol = SqlCipherProtocolStore(db)
        val gone =
            object : HttpTransport {
                override fun execute(request: HttpRequest): HttpResponse = HttpResponse(404, "{}")
            }
        val client = GroupClient(gone) { wiper.wipe(it) }
        val oneToOne = mock(ContentSender::class.java)
        val own = mock(OwnDeviceSessions::class.java)
        val sender = GroupSender(protocol, groups, client, oneToOne, SELF, ownSessions = own)
        val manager = GroupManager(groups, messages, client, sender, oneToOne, SELF, { T0 })
        val inbound = GroupReceiver(protocol, groups, messages, manager, client, SELF, { T0 }, wiper = wiper)
        val prefs = object : MessagingPrefs {}
        val typing = TypingState { T0 }
        return MessageReceiver(protocol, protocol, messages, oneToOne, typing, prefs, SELF, { T0 }, groups = inbound)
    }

    /**
     * Counts top-level transactions (a nested begin — MessageDao's, inside the wipe — is part of the outer one), every
     * execution of a compiled statement, and how many of those were MessageSql's per-message quote scrub.
     */
    private class CountingDatabase(
        private val inner: SupportSQLiteDatabase,
    ) : SupportSQLiteDatabase by inner {
        var transactions = 0
        var executions = 0
        var quoteScrubs = 0
        private var depth = 0

        override fun compileStatement(sql: String): SupportSQLiteStatement {
            val statement = inner.compileStatement(sql)
            val scrub = sql.contains("quote_text = NULL")
            return object : SupportSQLiteStatement by statement {
                override fun executeUpdateDelete(): Int {
                    executions++
                    if (scrub) quoteScrubs++
                    return statement.executeUpdateDelete()
                }
            }
        }

        override fun beginTransaction() {
            if (depth++ == 0) transactions++
            inner.beginTransaction()
        }

        override fun beginTransactionNonExclusive() {
            if (depth++ == 0) transactions++
            inner.beginTransactionNonExclusive()
        }

        override fun endTransaction() {
            depth--
            inner.endTransaction()
        }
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
        const val THIRD = "0c000000-0000-4000-8000-00000000000c"
        const val MESSAGE_NOTIFICATION_ID = 1
        const val THREAD = 40
        const val SENDER_KEY_BY_ID = "SELECT COUNT(*) FROM sender_keys WHERE distribution_id = ?"
        val OWN_DISTRIBUTION: UUID = UUID.fromString("11111111-2222-4333-8444-555555555555")
        val MEMBER_DISTRIBUTION: UUID = UUID.fromString("22222222-3333-4444-8555-666666666666")
        val OTHER_DISTRIBUTION: UUID = UUID.fromString("33333333-4444-4555-8666-777777777777")
    }
}
