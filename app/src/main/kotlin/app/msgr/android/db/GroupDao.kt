package app.msgr.android.db

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.groups.GroupDistribution
import app.msgr.core.groups.GroupMember
import app.msgr.core.groups.GroupPermissions
import app.msgr.core.groups.GroupRecord
import app.msgr.core.groups.GroupRole
import app.msgr.core.groups.GroupState
import app.msgr.core.groups.GroupStatus
import app.msgr.core.groups.GroupStore
import app.msgr.core.groups.PermissionLevel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * msgr.db's groups and group_members tables (migration 0012, MSGR-6.2-ANDROID) as :core's [GroupStore], so the group
 * rules run unchanged over SQLCipher — the group key and the decrypted state included, which is why they live only
 * here, inside the encrypted database. Held equal to the in-memory store by GroupStoreContractTest (androidTest
 * SqlGroupStoreContractTest).
 *
 * The [GroupStore] calls are BLOCKING and must run on [MsgrDb.dispatcher], the one writer (Messaging wraps this class
 * with dbHopping). A group's conversation goes through [conversations], the only writer of that table. Every write here
 * bumps [version], so [observe] re-queries for the Group info screen.
 */
class GroupDao internal constructor(
    private val sql: SupportSQLiteDatabase,
    private val conversations: ConversationDao,
) : GroupStore {
    private val version = MutableStateFlow(0L)

    /** Group [id] as stored, re-emitted after every write (the Group info screen and the group composer). */
    fun observe(id: String): Flow<GroupRecord?> = version.map { withContext(MsgrDb.dispatcher) { group(id) } }

    override fun group(id: String): GroupRecord? {
        val members =
            sql.query(MEMBERS_SQL, arrayOf<Any?>(id)).use {
                buildList {
                    while (it.moveToNext()) {
                        GroupRole.fromWire(it.getString(1))?.let { role -> add(GroupMember(it.getString(0), role)) }
                    }
                }
            }
        val cursor = sql.query("$SELECT_GROUP WHERE id = ?", arrayOf<Any?>(id))
        return cursor.use { if (it.moveToFirst()) it.toRecord(members) else null }
    }

    override fun groups(): List<GroupRecord> {
        val cursor = sql.query("SELECT id FROM groups ORDER BY id")
        val ids = cursor.use { buildList { while (it.moveToNext()) add(it.getString(0)) } }
        return ids.mapNotNull(::group)
    }

    override fun putGroup(record: GroupRecord) {
        sql.beginTransaction()
        try {
            sql.execSQL(
                """INSERT OR REPLACE INTO groups (id, revision, add_members, send_messages, edit_info, pin_messages,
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
                    if (record.state != null) 1 else 0,
                    record.state?.name,
                    record.state?.description,
                    record.state?.avatarAttachmentId,
                    record.state?.timerSeconds ?: 0,
                    record.key,
                    record.distributionId.toString(),
                    record.status.sql,
                    record.senderKeySentTo.sorted().joinToString("\n").ifEmpty { null },
                    record.inviteLinkId,
                ),
            )
            sql.execSQL("DELETE FROM group_members WHERE group_id = ?", arrayOf<Any?>(record.id))
            record.members.forEachIndexed { position, member ->
                sql.execSQL(
                    "INSERT INTO group_members (group_id, aci, position, role) VALUES (?, ?, ?, ?)",
                    arrayOf<Any?>(record.id, member.aci, position, member.role.wire),
                )
            }
            sql.setTransactionSuccessful()
        } finally {
            sql.endTransaction()
        }
        version.update { it + 1 }
    }

    override fun groupConversation(
        groupId: String,
        title: String,
        timerSeconds: Int,
        now: Long,
    ): ConversationRow = conversations.groupConversationNow(groupId, title, timerSeconds, now)

    private companion object {
        const val MEMBERS_SQL = "SELECT aci, role FROM group_members WHERE group_id = ? ORDER BY position"

        const val SELECT_GROUP =
            """SELECT id, revision, add_members, send_messages, edit_info, pin_messages, invite_link_approval,
                has_state, name, description, avatar_attachment_id, timer_seconds, group_key, distribution_id, status,
                sender_key_sent_to, invite_link_id FROM groups"""

        fun Cursor.stringOrNull(index: Int): String? = if (isNull(index)) null else getString(index)

        /** A stored level; an unreadable one reads as admins only, the narrower permission. */
        fun Cursor.level(index: Int): PermissionLevel {
            val level = PermissionLevel.fromWire(getString(index))
            return level ?: PermissionLevel.Admins
        }

        fun Cursor.toRecord(members: List<GroupMember>): GroupRecord {
            val id = getString(Col.ID)
            val state =
                if (getInt(Col.HAS_STATE) != 0) {
                    GroupState(
                        name = stringOrNull(Col.NAME).orEmpty(),
                        description = stringOrNull(Col.DESCRIPTION).orEmpty(),
                        avatarAttachmentId = stringOrNull(Col.AVATAR),
                        timerSeconds = getInt(Col.TIMER),
                    )
                } else {
                    null
                }
            val distribution =
                runCatching { UUID.fromString(getString(Col.DISTRIBUTION)) }
                    .getOrElse { GroupDistribution.initialId(id) }
            return GroupRecord(
                id = id,
                revision = getInt(Col.REVISION),
                members = members,
                permissions =
                GroupPermissions(
                    addMembers = level(Col.ADD_MEMBERS),
                    sendMessages = level(Col.SEND_MESSAGES),
                    editInfo = level(Col.EDIT_INFO),
                    pinMessages = level(Col.PIN_MESSAGES),
                ),
                state = state,
                inviteLinkApproval = getInt(Col.APPROVAL) != 0,
                key = if (isNull(Col.KEY)) null else getBlob(Col.KEY),
                distributionId = distribution,
                status = GroupStatus.fromSql(stringOrNull(Col.STATUS)),
                senderKeySentTo = stringOrNull(Col.SENT_TO)?.split("\n")?.filter { it.isNotEmpty() }?.toSet().orEmpty(),
                inviteLinkId = stringOrNull(Col.LINK),
            )
        }
    }

    /** Column positions of [SELECT_GROUP]. */
    private object Col {
        const val ID = 0
        const val REVISION = 1
        const val ADD_MEMBERS = 2
        const val SEND_MESSAGES = 3
        const val EDIT_INFO = 4
        const val PIN_MESSAGES = 5
        const val APPROVAL = 6
        const val HAS_STATE = 7
        const val NAME = 8
        const val DESCRIPTION = 9
        const val AVATAR = 10
        const val TIMER = 11
        const val KEY = 12
        const val DISTRIBUTION = 13
        const val STATUS = 14
        const val SENT_TO = 15
        const val LINK = 16
    }
}
