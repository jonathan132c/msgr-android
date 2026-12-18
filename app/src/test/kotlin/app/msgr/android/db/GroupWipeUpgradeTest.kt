package app.msgr.android.db

import android.app.Application
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import app.msgr.core.db.MsgrMigrations
import app.msgr.core.db.SchemaMigrator
import app.msgr.core.db.SqlExecutor
import app.msgr.core.groups.GroupMember
import app.msgr.core.groups.GroupRecord
import app.msgr.core.groups.GroupRole
import app.msgr.core.groups.GroupState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * MSGR-33.13-ANDROID AC3 on an UPGRADED install: groups held at schema 21, whose members had already rotated their
 * sender keys to random ids (GroupDistribution.rotated) before migration 0022 existed, so no
 * SenderKeyDistributionMessage ever filed them in group_distributions. 0022 backfills them from the roster, and a
 * wipe then deletes every one of them, while a key another held group can claim, or a non-member's, survives.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class GroupWipeUpgradeTest {
    private lateinit var db: SupportSQLiteDatabase
    private lateinit var groups: GroupDao

    @Before
    fun openSchema21() {
        val config =
            SupportSQLiteOpenHelper.Configuration
                .builder(RuntimeEnvironment.getApplication())
                .name(null)
                .callback(NoOpCallback)
                .build()
        db = FrameworkSQLiteOpenHelperFactory().create(config).writableDatabase
        SchemaMigrator(MsgrMigrations.ALL.filter { it.version <= 21 }).migrate(Executor(db))
        val conversations = ConversationDao(db)
        groups = GroupDao(db, conversations, MessageDao(db, conversations))
    }

    @After
    fun closeDatabase() = db.close()

    /**
     * Writes the group as a schema-21 build did: today's [GroupDao.putGroup] also writes columns later migrations add
     * (0024's block_screenshotters), which a database held at 21 does not have yet.
     */
    private fun group(
        id: String,
        distribution: UUID,
        vararg members: String,
    ) {
        val record =
            GroupRecord(
                id = id,
                revision = 3,
                members = members.map { GroupMember(it, if (it == SELF) GroupRole.Admin else GroupRole.Member) },
                state = GroupState(id),
                key = ByteArray(32) { 0x22 },
                distributionId = distribution,
            )
        db.execSQL(
            """INSERT INTO groups (id, revision, add_members, send_messages, edit_info, pin_messages,
                invite_link_approval, has_state, name, description, avatar_attachment_id, timer_seconds, group_key,
                distribution_id, status, sender_key_sent_to, invite_link_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            arrayOf<Any?>(
                record.id,
                record.revision,
                record.permissions.addMembers.wire,
                record.permissions.sendMessages.wire,
                record.permissions.editInfo.wire,
                record.permissions.pinMessages.wire,
                if (record.inviteLinkApproval) 1 else 0,
                1,
                record.state?.name,
                record.state?.description,
                record.state?.avatarAttachmentId,
                record.state?.timerSeconds ?: 0,
                record.key,
                record.distributionId.toString(),
                record.status.sql,
                null,
                record.inviteLinkId,
            ),
        )
        record.members.forEachIndexed { position, member ->
            db.execSQL(
                "INSERT INTO group_members (group_id, aci, position, role) VALUES (?, ?, ?, ?)",
                arrayOf<Any?>(record.id, member.aci, position, member.role.wire),
            )
        }
    }

    private fun senderKey(
        address: String,
        distribution: UUID,
        device: Int = 1,
    ) = db.execSQL(
        "INSERT INTO sender_keys (address, device_id, distribution_id, record) VALUES (?, ?, ?, ?)",
        arrayOf<Any?>(address, device, distribution.toString(), byteArrayOf(9)),
    )

    private fun keys(
        address: String,
        distribution: UUID,
    ): Long = count(KEYS_OF, address, distribution.toString())

    private fun count(
        sql: String,
        vararg args: Any?,
    ): Long = db.query(sql, args).use { cursor ->
        check(cursor.moveToFirst()) { "no row for $sql" }
        cursor.getLong(0)
    }

    @Test
    fun `a wipe after the 0022 upgrade deletes every rotated sender key of the group's roster`() {
        group(GROUP, OWN, SELF, PEER, THIRD, SHARED)
        group(OTHER_GROUP, OTHER_OWN, SELF, FOURTH, SHARED)
        val peerRotated = UUID.randomUUID()
        val peerSecondDevice = UUID.randomUUID()
        val thirdRotated = UUID.randomUUID()
        val shared = UUID.randomUUID()
        val fourth = UUID.randomUUID()
        val stranger = UUID.randomUUID()
        senderKey(PEER, peerRotated)
        senderKey(PEER, peerSecondDevice, device = 2)
        senderKey(THIRD, thirdRotated)
        senderKey(SHARED, shared)
        senderKey(FOURTH, fourth)
        senderKey(STRANGER, stranger)
        senderKey(SELF, OWN)
        senderKey(SELF, OTHER_OWN)
        senderKey(PEER, OTHER_OWN)

        SchemaMigrator(MsgrMigrations.ALL).migrate(Executor(db))
        assertNotNull("the wipe's answer", groups.wipeGroup(GROUP))

        assertEquals("a member's rotated key", 0L, keys(PEER, peerRotated))
        assertEquals("a member's rotated key on its second device", 0L, keys(PEER, peerSecondDevice))
        assertEquals("another member's rotated key", 0L, keys(THIRD, thirdRotated))
        assertEquals("this device's own key for the group", 0L, keys(SELF, OWN))
        assertEquals("a key the other held group's member may hold for it", 1L, keys(SHARED, shared))
        assertEquals("the other group's member's key", 1L, keys(FOURTH, fourth))
        assertEquals("a non-member's key", 1L, keys(STRANGER, stranger))
        assertEquals("this device's key for the other group", 1L, keys(SELF, OTHER_OWN))
        assertEquals("a member's key under the other group's own id", 1L, keys(PEER, OTHER_OWN))
        val filed = count("SELECT COUNT(*) FROM group_distributions WHERE group_id = ?", GROUP)
        assertEquals("the group's filed ids", 0L, filed)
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
        const val KEYS_OF = "SELECT COUNT(*) FROM sender_keys WHERE address = ? AND distribution_id = ?"
        const val GROUP = "00000000-0000-4000-8000-0000000000aa"
        const val OTHER_GROUP = "00000000-0000-4000-8000-0000000000bb"
        const val SELF = "0a000000-0000-4000-8000-00000000000a"
        const val PEER = "0b000000-0000-4000-8000-00000000000b"
        const val THIRD = "0c000000-0000-4000-8000-00000000000c"
        const val SHARED = "0d000000-0000-4000-8000-00000000000d"
        const val FOURTH = "0e000000-0000-4000-8000-00000000000e"
        const val STRANGER = "0f000000-0000-4000-8000-00000000000f"
        val OWN: UUID = UUID.fromString("11111111-2222-4333-8444-555555555555")
        val OTHER_OWN: UUID = UUID.fromString("33333333-4444-4555-8666-777777777777")
    }
}
