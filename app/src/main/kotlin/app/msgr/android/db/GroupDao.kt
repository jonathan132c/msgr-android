package app.msgr.android.db

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.groups.GroupDistribution
import app.msgr.core.groups.GroupMember
import app.msgr.core.groups.GroupPermissions
import app.msgr.core.groups.GroupRecord
import app.msgr.core.groups.GroupRole
import app.msgr.core.groups.GroupState
import app.msgr.core.groups.GroupStatus
import app.msgr.core.groups.GroupStore
import app.msgr.core.groups.GroupWipe
import app.msgr.core.groups.PermissionLevel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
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
 * bumps [version], so [observe] re-queries for the Group info screen. MSGR-33.13-ANDROID: migration 0022's
 * group_distributions and group_disbands_pending are this class's too, and [wipeGroup] deletes a disbanded group.
 */
// detekt TooManyFunctions: the GroupStore seam, one interface on purpose, plus its row readers.
@Suppress("TooManyFunctions")
class GroupDao internal constructor(
    private val sql: SupportSQLiteDatabase,
    private val conversations: ConversationDao,
    /** MSGR-33.13-ANDROID: the messages table's one writer, through which a disbanded group's rows are deleted. */
    private val messages: MessageDao,
    private val settings: SettingsDao? = null,
) : GroupStore {
    private val version = MutableStateFlow(0L)

    /** Group [id] as stored, re-emitted after every write (the Group info screen and the group composer). */
    fun observe(id: String): Flow<GroupRecord?> = version.map { withContext(MsgrDb.dispatcher) { group(id) } }

    /** Every stored group, re-read only after a group write (MSGR-23.8: the story composer's Send to rows). */
    fun observeAll(): Flow<List<GroupRecord>> = version.map { withContext(MsgrDb.dispatcher) { groups() } }

    /** The ids of the groups whose screenshot requirement is on (MSGR-33.9-ANDROID), re-read after every write. */
    val blockingGroups: Flow<Set<String>> =
        version
            .map {
                withContext(MsgrDb.dispatcher) {
                    sql.query("SELECT id FROM groups WHERE block_screenshotters = 1").use { cursor ->
                        buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
                    }
                }
            }.distinctUntilChanged()

    /**
     * Whether group [id]'s screenshot requirement is on (MSGR-33.9-ANDROID), read as that one column — never the whole
     * record and its roster. False for a group not on record. Blocking: run it on [MsgrDb.dispatcher].
     */
    fun blocksScreenshotters(id: String): Boolean = sql
        .query("SELECT block_screenshotters FROM groups WHERE id = ?", arrayOf<Any?>(id))
        .use { it.moveToFirst() && it.getInt(0) != 0 }

    /** [blocksScreenshotters] for group [id], re-read after every write (the conversation screen's lock). */
    fun blocksScreenshottersFlow(id: String): Flow<Boolean> = version
        .map { withContext(MsgrDb.dispatcher) { blocksScreenshotters(id) } }
        .distinctUntilChanged()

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
                    distribution_id, status, sender_key_sent_to, invite_link_id, block_screenshotters)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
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
                    if (record.blockScreenshotters) 1 else 0,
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

    override fun recordDistribution(
        groupId: String,
        address: String,
        deviceId: Int,
        distributionId: UUID,
    ) {
        sql.execSQL(
            """INSERT OR IGNORE INTO group_distributions (group_id, address, device_id, distribution_id)
                VALUES (?, ?, ?, ?)""",
            arrayOf<Any?>(groupId, address, deviceId, distributionId.toString()),
        )
    }

    /**
     * MSGR-33.13-ANDROID: the database half of wiping a disbanded group, as ONE transaction: the conversation's message
     * ids are read first (the caller deletes their files after the commit, ExpiryWorker's order), then every row of
     * theirs goes through [MessageDao.deleteConversationMessages] (attachments, outbox, reactions, edits, pins,
     * previews, story quotes, set-based with no per-row quote scrub — nested, so inside this transaction), then any pin
     * still filed under the conversation, the sender keys
     * recorded for the group — each exactly its (address, device, distribution id), so an id another group shares keeps
     * that group's keys, and none another group also files (DELETE_SENDER_KEYS) — plus every key of its own and initial
     * ids, the roster and the group row (its
     * key), the bookkeeping rows, and the conversation itself through [ConversationDao] — no system row is written.
     * Keys held before migration 0022 are recorded by its backfill. Declined: an SKDM processed while the group record
     * is not yet held (GroupReceiver's `sender_key_unfiled`) is not filed, since filing it on the sender's word alone
     * would let a 1:1 sender name another group's distribution id under a group it can get wiped.
     */
    override fun isWiped(groupId: String): Boolean = sql.query(
        "SELECT 1 FROM settings WHERE key = ?",
        arrayOf<Any?>(wipedKey(groupId)),
    ).use { it.moveToFirst() }

    private fun wipedKey(groupId: String) = "wiped_group:${groupId.lowercase()}"

    override fun wipeGroup(groupId: String): GroupWipe? {
        var wiped: GroupWipe? = null
        sql.beginTransaction()
        try {
            val record = group(groupId)
            val conversation = conversations.conversationNow(groupId)?.takeIf { it.kind == ConversationKind.Group }
            if (record != null || conversation != null) {
                val ids = messageIdsNow(groupId)
                messages.deleteConversationMessages(groupId)
                sql.execSQL("DELETE FROM pins WHERE conversation_id = ?", arrayOf<Any?>(groupId))
                val own = record?.distributionId ?: GroupDistribution.initialId(groupId)
                sql.execSQL(DELETE_SENDER_KEYS, arrayOf<Any?>(groupId, own.toString(), initial(groupId)))
                sql.execSQL("DELETE FROM group_members WHERE group_id = ?", arrayOf<Any?>(groupId))
                sql.execSQL("DELETE FROM groups WHERE id = ?", arrayOf<Any?>(groupId))
                conversations.deleteGroupConversationNow(groupId)
                wiped = GroupWipe(groupId, ids)
            }
            sql.execSQL("DELETE FROM group_distributions WHERE group_id = ?", arrayOf<Any?>(groupId))
            sql.execSQL("DELETE FROM group_disbands_pending WHERE group_id = ?", arrayOf<Any?>(groupId))
            settings?.putNow(wipedKey(groupId), "1")
            sql.setTransactionSuccessful()
        } finally {
            sql.endTransaction()
        }
        if (wiped != null) version.update { it + 1 }
        return wiped
    }

    override fun markDisbandPending(groupId: String) {
        sql.execSQL("INSERT OR IGNORE INTO group_disbands_pending (group_id) VALUES (?)", arrayOf<Any?>(groupId))
    }

    override fun clearDisbandPending(groupId: String) {
        sql.execSQL("DELETE FROM group_disbands_pending WHERE group_id = ?", arrayOf<Any?>(groupId))
    }

    override fun disbandsPending(): List<String> = sql
        .query("SELECT group_id FROM group_disbands_pending ORDER BY group_id")
        .use { buildList { while (it.moveToNext()) add(it.getString(0)) } }

    /** Every message id of conversation [conversationId], system rows included. */
    private fun messageIdsNow(conversationId: String): List<String> = sql
        .query("SELECT id FROM messages WHERE conversation_id = ?", arrayOf<Any?>(conversationId))
        .use { buildList { while (it.moveToNext()) add(it.getString(0)) } }

    private companion object {
        /**
         * ?1 the group id (its recorded (address, device, distribution id) rows), ?2 its own distribution id, ?3 its
         * initial one — both derived from this device's own record, never from a sender's word. A recorded row is kept
         * when another group also files it (0022's backfill files a shared member's keys under each of its groups) or
         * when it is another held group's own distribution id: that key may still serve that group.
         */
        const val DELETE_SENDER_KEYS =
            """DELETE FROM sender_keys WHERE distribution_id IN (?2, ?3)
                OR (EXISTS (SELECT 1 FROM group_distributions d WHERE d.group_id = ?1
                    AND d.address = sender_keys.address AND d.device_id = sender_keys.device_id
                    AND d.distribution_id = sender_keys.distribution_id)
                AND NOT EXISTS (SELECT 1 FROM group_distributions o WHERE o.group_id <> ?1
                    AND o.address = sender_keys.address AND o.device_id = sender_keys.device_id
                    AND o.distribution_id = sender_keys.distribution_id)
                AND sender_keys.distribution_id NOT IN (SELECT distribution_id FROM groups WHERE id <> ?1))"""

        fun initial(groupId: String): String = GroupDistribution.initialId(groupId).toString()

        const val MEMBERS_SQL = "SELECT aci, role FROM group_members WHERE group_id = ? ORDER BY position"

        const val SELECT_GROUP =
            """SELECT id, revision, add_members, send_messages, edit_info, pin_messages, invite_link_approval,
                has_state, name, description, avatar_attachment_id, timer_seconds, group_key, distribution_id, status,
                sender_key_sent_to, invite_link_id, block_screenshotters FROM groups"""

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
                blockScreenshotters = getInt(Col.BLOCK_SCREENSHOTTERS) != 0,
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
        const val BLOCK_SCREENSHOTTERS = 17
    }
}
