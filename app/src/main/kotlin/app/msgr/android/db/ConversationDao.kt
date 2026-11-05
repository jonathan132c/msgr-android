package app.msgr.android.db

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.chatlist.DeletedFolder
import app.msgr.core.chatlist.FolderRecord
import app.msgr.core.chatlist.MessagePreviewLine
import app.msgr.core.messaging.ConversationScanRow
import app.msgr.core.profile.ContactTitle
import app.msgr.core.settings.SettingKeys
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * The chat list's view of msgr.db (MSGR-3.5-ANDROID): the conversations and folders tables of migration 0002 (plus
 * 0004's disappearing-message timer, seeded from the settings table's default_timer_s since MSGR-5.2-ANDROID, and
 * 0010's `blocked`, MSGR-5.6-ANDROID).
 *
 * There is no Room here, so change notification is explicit: every write goes through this class, runs on
 * [MsgrDb.dispatcher] (the one writer) and then bumps [version]; [conversations] and [folders] re-query on each bump.
 * A write that bypassed this class would never reach the screen — so nothing else touches these tables. MessageDao
 * changes previews, unread counts and timers through this class's blocking `…Now` functions for the same reason.
 */
// detekt TooManyFunctions: the chat list's writes plus the blocking half MessageDao needs; one class keeps one writer.
@Suppress("TooManyFunctions")
class ConversationDao internal constructor(
    private val sql: SupportSQLiteDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val version = MutableStateFlow(0L)

    /** How many writes this DAO has announced; tests pin that a batch announces once (MSGR-11.24-ANDROID). */
    internal val writes: StateFlow<Long> get() = version

    /**
     * The title a NEW direct conversation with an account starts with (MSGR-2.8-ANDROID: ProfileDao's ContactTitle
     * result when the account is already known), else "Unknown" (MSGR-18.4-ANDROID: never its aci). MsgrDb sets it
     * once, right after construction.
     */
    internal var titleFor: (peerAci: String) -> String? = { null }

    /**
     * The title a direct conversation with an account is ARCHIVED under (MSGR-2.11-ANDROID: ProfileDao's ContactTitle
     * without the address-book name, which never leaves the device), or null when nothing is known about the account
     * — then the stored title, which cannot be an address-book name, is archived. MsgrDb sets it once.
     */
    internal var archiveTitleFor: (peerAci: String) -> String? = { null }

    /**
     * Writes one settings row on the caller's thread, inside its write (MSGR-11.88-ANDROID: the Note to Self deletion
     * marker). MsgrDb sets it once to SettingsDao.putNow, so SettingsDao stays that table's only writer and its Flow
     * re-reads; the default writes the same row directly, for a DAO built without one.
     */
    internal var putSetting: (key: String, value: String) -> Unit = { key, value ->
        sql.execSQL("INSERT OR REPLACE INTO settings (key, value) VALUES (?, ?)", arrayOf<Any?>(key, value))
    }

    /** Every conversation, pinned first and then most recent first; re-emitted after every write. */
    val conversations: Flow<List<ConversationRow>> = version.map { onDb { sql.queryConversations() } }

    /** Folder names in their chip order (Work, Family, then any the user adds). */
    val folders: Flow<List<String>> = version.map { onDb { sql.queryFolders() } }

    /**
     * How many conversations each folder holds, by name (MSGR-3.14-ANDROID: "N chats"); re-emitted after every write.
     */
    val folderCounts: Flow<Map<String, Int>> = version.map { onDb { FolderRows.chatCounts(sql) } }

    /** Conversation [id], or null when there is none; re-emitted after every write (the conversation header). */
    fun conversation(id: String): Flow<ConversationRow?> = version.map { onDb { conversationNow(id) } }

    /** Inserts [row], or replaces the row with the same id. */
    suspend fun upsert(row: ConversationRow) = write {
        sql.execSQL(
            """INSERT OR REPLACE INTO conversations (id, kind, peer_aci, title, pinned, folder, muted, request,
                unread_count, preview_kind, preview_text, preview_meta, last_message_at, draft, expire_timer_seconds,
                blocked)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            arrayOf<Any?>(
                row.id,
                row.kind.sql,
                row.peerAci,
                row.title,
                row.pinned.asInt(),
                row.folder,
                row.muted.asInt(),
                row.request.asInt(),
                row.unreadCount,
                row.previewKind,
                row.previewText,
                row.previewMeta,
                row.lastMessageAt,
                row.draft,
                row.expireTimerSeconds,
                row.blocked.asInt(),
            ),
        )
    }

    /** Pins or unpins [id]; pinned rows sort above all others. */
    suspend fun setPinned(
        id: String,
        pinned: Boolean,
    ) = write { sql.execSQL("UPDATE conversations SET pinned = ? WHERE id = ?", arrayOf<Any?>(pinned.asInt(), id)) }

    /** Mutes or unmutes [id]. */
    suspend fun setMuted(
        id: String,
        muted: Boolean,
    ) = write { sql.execSQL("UPDATE conversations SET muted = ? WHERE id = ?", arrayOf<Any?>(muted.asInt(), id)) }

    /** Clears [id]'s unread count (locally; the conversation screen's read receipts go through Messaging). */
    suspend fun markRead(id: String) = write { clearUnreadNow(id) }

    /** Files [id] under [folder], or takes it out of every folder when null. */
    suspend fun moveToFolder(
        id: String,
        folder: String?,
    ) = write { sql.execSQL("UPDATE conversations SET folder = ? WHERE id = ?", arrayOf<Any?>(folder, id)) }

    /**
     * Deletes [id] from this device only; nothing is sent to anyone. Deleting Note to Self also records its aci under
     * [SettingKeys.NOTE_TO_SELF_DELETED] in the same transaction (MSGR-11.88-ANDROID), so the runtime's seed
     * ([seedSelfConversationNow]) no longer brings it back on the next launch.
     */
    suspend fun delete(id: String) = write {
        sql.beginTransaction()
        try {
            val deletedSelf = conversationNow(id)?.takeIf { it.kind == ConversationKind.Self }
            sql.execSQL("DELETE FROM conversations WHERE id = ?", arrayOf<Any?>(id))
            if (deletedSelf != null) {
                putSetting(SettingKeys.NOTE_TO_SELF_DELETED, deletedSelf.peerAci ?: PEERLESS_SELF_DELETED)
            }
            sql.setTransactionSuccessful()
        } finally {
            sql.endTransaction()
        }
    }

    /**
     * The id of the direct conversation with [peerAci], creating it (titled by [titleFor], else "Unknown", until
     * a name exists) when there is none. One direct conversation per peer: a second call opens the first.
     */
    suspend fun createOrOpenDirect(peerAci: String): String = write { directConversationNow(peerAci, clock()).id }

    // The blocking half (MSGR-3.6-ANDROID): what MessageDao — the messaging rules' store — changes in conversations.
    // Each runs on the caller's thread, which must be MsgrDb.dispatcher (MessageDao is only ever called there), and
    // bumps [version] so the chat list and the conversation header re-read.

    /** Conversation [id] now, or null. Call on [MsgrDb.dispatcher]. */
    internal fun conversationNow(id: String): ConversationRow? = sql
        .query("$SELECT_CONVERSATIONS WHERE id = ?", arrayOf<Any?>(id))
        .use { if (it.moveToFirst()) it.toRow() else null }

    /**
     * Each of [ids] that exists, by id, in as few queries as SQLite's bound-variable cap allows (MSGR-11.45-ANDROID:
     * the Calls tab's history resolves its rows' conversations here at once, not one [conversationNow] per row). Call
     * on [MsgrDb.dispatcher].
     */
    internal fun conversationsNow(ids: Collection<String>): Map<String, ConversationRow> = buildMap {
        ids.distinct().chunked(MAX_IDS_PER_QUERY).forEach { chunk ->
            val placeholders = chunk.joinToString(", ") { "?" }
            sql
                .query("$SELECT_CONVERSATIONS WHERE id IN ($placeholders)", chunk.toTypedArray<Any?>())
                .use { cursor ->
                    while (cursor.moveToNext()) {
                        val row = cursor.toRow()
                        put(row.id, row)
                    }
                }
        }
    }

    /**
     * The direct conversation with [peerAci], or null; never creates one. For this account's own aci that is the Note
     * to Self row ([selfConversationNow], MSGR-3.20-ANDROID), so a sentSync naming the own aci, or opening the own
     * account from New message, lands in it rather than in a second, direct row. Call on [MsgrDb.dispatcher].
     */
    internal fun findDirectNow(peerAci: String): ConversationRow? = sql
        .query(
            "$SELECT_CONVERSATIONS WHERE kind IN (?, ?) AND peer_aci = ? ORDER BY kind = ? DESC LIMIT 1",
            arrayOf<Any?>(ConversationKind.Direct.sql, ConversationKind.Self.sql, peerAci, ConversationKind.Self.sql),
        ).use { if (it.moveToFirst()) it.toRow() else null }

    /**
     * The Note to Self conversation of [selfAci] (MSGR-3.20-ANDROID). msgr.db belongs to one account, so any kind-self
     * row is it (a restored one with no peer gets [selfAci] as its peer, so sends reach the own aci); with none, one is
     * created: kind 'self', peer = the own aci, pinned, never a request, no stored title (:core's ChatListFormat titles
     * every kind-self row "Note to Self"), no last_message_at until its first message (so it sorts below pinned chats
     * with messages), default_timer_s as its timer. A second call returns the first. Before MSGR-3.20 nothing ever
     * created the row, so a registered account had no Note to Self in its chat list. This is the explicit-intent
     * creator (MSGR-11.88-ANDROID): creating the row clears [SettingKeys.NOTE_TO_SELF_DELETED]; the runtime's seed goes
     * through [seedSelfConversationNow] instead, which respects a deletion. Call on [MsgrDb.dispatcher].
     */
    internal fun selfConversationNow(selfAci: String): ConversationRow {
        val existing =
            sql
                .query(
                    "$SELECT_CONVERSATIONS WHERE kind = ? ORDER BY peer_aci = ? DESC, rowid LIMIT 1",
                    arrayOf<Any?>(ConversationKind.Self.sql, selfAci),
                ).use { if (it.moveToFirst()) it.toRow() else null }
        if (existing != null && existing.peerAci == selfAci) return existing
        val id = existing?.id ?: UUID.randomUUID().toString()
        if (existing != null) {
            sql.execSQL("UPDATE conversations SET peer_aci = ? WHERE id = ?", arrayOf<Any?>(selfAci, id))
        } else {
            sql.execSQL(
                """INSERT INTO conversations (id, kind, peer_aci, title, pinned, request, expire_timer_seconds)
                    VALUES (?, ?, ?, NULL, 1, 0, ?)""",
                arrayOf<Any?>(id, ConversationKind.Self.sql, selfAci, defaultTimerNow()),
            )
            if (deletedSelfAciNow() != null) putSetting(SettingKeys.NOTE_TO_SELF_DELETED, "")
        }
        changed()
        return checkNotNull(conversationNow(id)) { "self conversation vanished after write" }
    }

    /**
     * The runtime's Note to Self seed (MSGR-11.88-ANDROID; Messaging calls it on every runtime build): an existing
     * kind-self row is returned exactly as [selfConversationNow] returns it (a peerless one is still adopted), and
     * with none it is created, unless the user deleted it from the chat list ([SettingKeys.NOTE_TO_SELF_DELETED] set):
     * then nothing is written and the answer is null, so a deletion sticks across launches. Call on
     * [MsgrDb.dispatcher].
     */
    internal fun seedSelfConversationNow(selfAci: String): ConversationRow? {
        val hasSelfRow =
            sql
                .query(
                    "SELECT 1 FROM conversations WHERE kind = ? LIMIT 1",
                    arrayOf<Any?>(ConversationKind.Self.sql),
                ).use { it.moveToFirst() }
        return if (!hasSelfRow && deletedSelfAciNow() != null) null else selfConversationNow(selfAci)
    }

    /**
     * The aci whose Note to Self the user deleted ([SettingKeys.NOTE_TO_SELF_DELETED]), or null while none is: read on
     * the same writer, like [defaultTimerNow]. A deleted peerless row reads as [PEERLESS_SELF_DELETED].
     */
    private fun deletedSelfAciNow(): String? = sql
        .query("SELECT value FROM settings WHERE key = ?", arrayOf<Any?>(SettingKeys.NOTE_TO_SELF_DELETED))
        .use { if (it.moveToFirst()) it.stringOrNull(0) else null }
        ?.takeIf { it.isNotEmpty() }

    /**
     * The direct conversation with [peerAci], created at [now] when there is none — as a message request when
     * [request] is set (MSGR-11.18-ANDROID), with default_timer_s as its timer (MSGR-5.2-ANDROID). For the aci whose
     * Note to Self the user deleted (MSGR-11.88-ANDROID), that is an explicit return to it — a sentSync naming the own
     * aci, or opening the own account from New message — so the kind-self row is recreated ([selfConversationNow]),
     * never a direct row with the own aci as its peer. Call on [MsgrDb.dispatcher].
     */
    internal fun directConversationNow(
        peerAci: String,
        now: Long,
        request: Boolean = false,
    ): ConversationRow {
        val existing =
            findDirectNow(peerAci) ?: if (peerAci == deletedSelfAciNow()) selfConversationNow(peerAci) else null
        if (existing != null) return existing
        val id = UUID.randomUUID().toString()
        sql.execSQL(
            """INSERT INTO conversations (id, kind, peer_aci, title, last_message_at, request, expire_timer_seconds)
                VALUES (?, ?, ?, ?, ?, ?, ?)""",
            arrayOf<Any?>(
                id,
                ConversationKind.Direct.sql,
                peerAci,
                // MSGR-18.4-ANDROID: an account nothing is known about is "Unknown" — never its aci.
                titleFor(peerAci) ?: ContactTitle.UNKNOWN,
                now,
                request.asInt(),
                defaultTimerNow(),
            ),
        )
        changed()
        return checkNotNull(conversationNow(id)) { "conversation vanished after insert" }
    }

    /**
     * The conversation of group [groupId] (MSGR-6.2-ANDROID): its id IS the group id, kind 'group', no peer. Created at
     * [now] when there is none; an existing one is retitled and re-timed only when [title] or [timerSeconds] differ, so
     * a group message never bumps the chat list for nothing. Call on [MsgrDb.dispatcher].
     */
    internal fun groupConversationNow(
        groupId: String,
        title: String,
        timerSeconds: Int,
        now: Long,
    ): ConversationRow {
        val existing = conversationNow(groupId)
        if (existing != null && existing.title == title && existing.expireTimerSeconds == timerSeconds) return existing
        if (existing == null) {
            sql.execSQL(
                """INSERT INTO conversations (id, kind, title, last_message_at, expire_timer_seconds)
                    VALUES (?, ?, ?, ?, ?)""",
                arrayOf<Any?>(groupId, ConversationKind.Group.sql, title, now, timerSeconds),
            )
        } else {
            sql.execSQL(
                "UPDATE conversations SET title = ?, expire_timer_seconds = ? WHERE id = ?",
                arrayOf<Any?>(title, timerSeconds, groupId),
            )
        }
        changed()
        return checkNotNull(conversationNow(groupId)) { "group conversation vanished after write" }
    }

    /**
     * A message landed in [id]: [preview] (MSGR-5.4-ANDROID: kind, text and meta, from :core's MessagePreview) becomes
     * its preview, last_message_at moves forward to [sentAt], and an [incoming] one counts as unread. Call on
     * [MsgrDb.dispatcher].
     */
    internal fun recordMessageNow(
        id: String,
        preview: MessagePreviewLine,
        sentAt: Long,
        incoming: Boolean,
    ) {
        sql.execSQL(
            """UPDATE conversations SET preview_kind = ?, preview_text = ?, preview_meta = ?,
                last_message_at = MAX(COALESCE(last_message_at, ?), ?), unread_count = unread_count + ?
                WHERE id = ?""",
            arrayOf<Any?>(
                preview.kind.sql,
                preview.text,
                preview.metaJson,
                sentAt,
                sentAt,
                if (incoming) 1 else 0,
                id,
            ),
        )
        changed()
    }

    /**
     * default_timer_s from msgr.db's settings table (MSGR-5.2-ANDROID), the timer a new conversation starts with:
     * read here, on the same writer, in the same open database — never through the settings Flow. Absent or
     * unreadable means 0 (off), Settings' own default.
     */
    private fun defaultTimerNow(): Int = sql
        .query("SELECT value FROM settings WHERE key = ?", arrayOf<Any?>(SettingKeys.DEFAULT_TIMER_S))
        .use { if (it.moveToFirst()) it.stringOrNull(0) else null }
        ?.toLongOrNull()
        ?.coerceIn(0L, Int.MAX_VALUE.toLong())
        ?.toInt() ?: 0

    /**
     * Sets [id]'s preview to [preview], or clears it (MSGR-5.2-ANDROID: rewritten from the newest message left after an
     * expiry); last_message_at and the unread count stay. Call on [MsgrDb.dispatcher].
     */
    internal fun setPreviewNow(
        id: String,
        preview: MessagePreviewLine?,
    ) {
        sql.execSQL(
            "UPDATE conversations SET preview_kind = ?, preview_text = ?, preview_meta = ? WHERE id = ?",
            arrayOf<Any?>(preview?.kind?.sql, preview?.text, preview?.metaJson, id),
        )
        changed()
    }

    /**
     * [setPreviewNow] for every conversation of [previews] in ONE transaction with ONE [version] bump
     * (MSGR-11.26-ANDROID): an expiry pass over K conversations re-runs the chat-list query once, not K times. Empty: a
     * no-op. Call on [MsgrDb.dispatcher].
     */
    internal fun setPreviewsNow(previews: Map<String, MessagePreviewLine?>) {
        if (previews.isEmpty()) return
        sql.beginTransaction()
        try {
            previews.forEach { (id, preview) ->
                sql.execSQL(
                    "UPDATE conversations SET preview_kind = ?, preview_text = ?, preview_meta = ? WHERE id = ?",
                    arrayOf<Any?>(preview?.kind?.sql, preview?.text, preview?.metaJson, id),
                )
            }
            sql.setTransactionSuccessful()
        } finally {
            sql.endTransaction()
        }
        changed()
    }

    /** Clears [id]'s unread count. Call on [MsgrDb.dispatcher]. */
    internal fun clearUnreadNow(id: String) {
        sql.execSQL("UPDATE conversations SET unread_count = 0 WHERE id = ?", arrayOf<Any?>(id))
        changed()
    }

    /** Sets [id]'s disappearing-message timer (0 = off). Call on [MsgrDb.dispatcher]. */
    internal fun setExpireTimerNow(
        id: String,
        seconds: Int,
    ) {
        sql.execSQL("UPDATE conversations SET expire_timer_seconds = ? WHERE id = ?", arrayOf<Any?>(seconds, id))
        changed()
    }

    /** Sets whether [id] is a message request (MSGR-5.6-ANDROID: Accept clears it). Call on [MsgrDb.dispatcher]. */
    internal fun setRequestNow(
        id: String,
        request: Boolean,
    ) {
        sql.execSQL("UPDATE conversations SET request = ? WHERE id = ?", arrayOf<Any?>(request.asInt(), id))
        changed()
    }

    /**
     * Sets conversations.blocked for the direct conversation with [peerAci] (MSGR-5.6-ANDROID); blocking an aci with
     * no conversation creates one at [now] as a request to hold the flag, unblocking one is a no-op. Call on
     * [MsgrDb.dispatcher].
     */
    internal fun setBlockedNow(
        peerAci: String,
        blocked: Boolean,
        now: Long,
    ) {
        if (!blocked && findDirectNow(peerAci) == null) return
        val id = directConversationNow(peerAci, now, request = true).id
        sql.execSQL("UPDATE conversations SET blocked = ? WHERE id = ?", arrayOf<Any?>(blocked.asInt(), id))
        changed()
    }

    /** Every blocked direct conversation, most recent first. Call on [MsgrDb.dispatcher]. */
    internal fun blockedNow(): List<ConversationRow> = sql
        .query("$SELECT_CONVERSATIONS WHERE blocked = 1 ORDER BY last_message_at DESC")
        .use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.toRow()) } }

    /**
     * Retitles the direct conversation with [peerAci] (MSGR-2.8-ANDROID: ProfileDao, when a contact's decrypted name,
     * username or number changes); a no-op when there is none. Call on [MsgrDb.dispatcher].
     */
    internal fun retitleDirectNow(
        peerAci: String,
        title: String,
    ) {
        sql.execSQL(
            "UPDATE conversations SET title = ? WHERE kind = ? AND peer_aci = ?",
            arrayOf<Any?>(title, ConversationKind.Direct.sql, peerAci),
        )
        changed()
    }

    /**
     * [retitleDirectNow] for many peers at once (MSGR-11.24-ANDROID: a whole discovery run), with ONE [version] bump so
     * the chat list re-reads once rather than once per match. Call on [MsgrDb.dispatcher], inside the caller's
     * transaction so the titles commit with the rows they derive from.
     */
    internal fun retitleDirectsNow(titles: Map<String, String>) {
        if (titles.isEmpty()) return
        titles.forEach { (peerAci, title) ->
            sql.execSQL(
                "UPDATE conversations SET title = ? WHERE kind = ? AND peer_aci = ?",
                arrayOf<Any?>(title, ConversationKind.Direct.sql, peerAci),
            )
        }
        changed()
    }

    /** Every conversation in creation (rowid) order: what a secure backup archives (MSGR-9.2-ANDROID). */
    internal fun allNow(): List<ConversationRow> = sql
        .query("$SELECT_CONVERSATIONS ORDER BY rowid")
        .use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.toRow()) } }

    /**
     * A bounded creation-order scan; rowids survive updates of restored duplicate ids. It is the backup's source, so
     * a direct conversation carries [archiveTitleFor]'s title, never the address-book name (MSGR-2.11-ANDROID).
     */
    internal fun pageNow(after: Long, limit: Int): List<ConversationScanRow> {
        require(limit > 0)
        val page = sql.query(
            "${SELECT_CONVERSATIONS.replace("FROM conversations", " , rowid FROM conversations")} " +
                "WHERE rowid > ? ORDER BY rowid LIMIT ?",
            arrayOf<Any?>(after, limit),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(ConversationScanRow(cursor.getLong(cursor.columnCount - 1), cursor.toRow()))
                }
            }
        }
        return page.map { entry -> entry.copy(row = withArchiveTitle(entry.row)) }
    }

    /** [row] titled by [archiveTitleFor] when it is a direct conversation with a contact this device knows. */
    private fun withArchiveTitle(row: ConversationRow): ConversationRow {
        val safe = row.peerAci?.takeIf { row.kind == ConversationKind.Direct }?.let(archiveTitleFor)
        return if (safe != null) row.copy(title = safe) else row
    }

    /**
     * True when there is no conversation at all: the only store a restore writes into. The Note to Self row
     * [selfConversationNow] seeds, still without a message, does not count (MSGR-3.20-ANDROID), so a runtime built
     * before the restore offer never refuses the restore.
     */
    internal fun isEmptyNow(): Boolean = sql
        .query("SELECT 1 FROM conversations WHERE NOT ($UNTOUCHED_SELF) LIMIT 1")
        .use { !it.moveToFirst() }

    /**
     * Inserts every restored conversation of [rows] exactly as given (MSGR-9.2-ANDROID: archived id, kind, peer,
     * title, pinned, muted, timer and the importer's preview), with ONE [version] bump. Call on [MsgrDb.dispatcher],
     * inside MessageDao's restore transaction so the conversations commit with their messages. A direct conversation is
     * archived under a title without the address-book name (MSGR-2.11-ANDROID, [archiveTitleFor]); it takes
     * [titleFor]'s title when this device already knows the contact, else keeps the archived one.
     */
    internal fun importNow(rows: List<ConversationRow>) {
        rows.map(::withLocalTitle).forEach { row ->
            if (row.kind == ConversationKind.Self) {
                // MSGR-3.20-ANDROID: the archive's Note to Self replaces the empty one seeded here, so there is one.
                sql.execSQL("DELETE FROM conversations WHERE $UNTOUCHED_SELF AND id <> ?", arrayOf<Any?>(row.id))
            }
            if (conversationNow(row.id) != null) {
                val values = android.content.ContentValues().apply {
                    put("kind", row.kind.sql)
                    put("peer_aci", row.peerAci)
                    put("title", row.title)
                    put("pinned", row.pinned.asInt())
                    put("muted", row.muted.asInt())
                    put("request", row.request.asInt())
                    put("unread_count", row.unreadCount)
                    put("preview_kind", row.previewKind)
                    put("preview_text", row.previewText)
                    put("preview_meta", row.previewMeta)
                    put("last_message_at", row.lastMessageAt)
                    put("expire_timer_seconds", row.expireTimerSeconds)
                    put("blocked", row.blocked.asInt())
                }
                sql.update("conversations", 0, values, "id = ?", arrayOf<Any?>(row.id))
            } else {
                sql.execSQL(
                    """INSERT INTO conversations (id, kind, peer_aci, title, pinned, muted, request, unread_count,
                    preview_kind, preview_text, preview_meta, last_message_at, expire_timer_seconds, blocked)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                    arrayOf<Any?>(
                        row.id,
                        row.kind.sql,
                        row.peerAci,
                        row.title,
                        row.pinned.asInt(),
                        row.muted.asInt(),
                        row.request.asInt(),
                        row.unreadCount,
                        row.previewKind,
                        row.previewText,
                        row.previewMeta,
                        row.lastMessageAt,
                        row.expireTimerSeconds,
                        row.blocked.asInt(),
                    ),
                )
            }
        }
        changed()
    }

    /** [row] retitled by [titleFor] when it is a direct conversation with a contact this device knows. */
    private fun withLocalTitle(row: ConversationRow): ConversationRow {
        val known = row.peerAci?.takeIf { row.kind == ConversationKind.Direct }?.let(titleFor)
        return if (known != null) row.copy(title = known) else row
    }

    // Folders (MSGR-3.14-ANDROID): SqlFolderStore's blocking half, for :core's FolderRepository. Each write is ONE
    // transaction (FolderRows' SQL) and, when it changed anything, ONE [version] bump. Call on [MsgrDb.dispatcher].

    /** Every folder with its position, in chip order. */
    internal fun folderRecordsNow(): List<FolderRecord> = FolderRows.records(sql)

    /** The ids of the conversations filed under [name]. */
    internal fun conversationsInFolderNow(name: String): Set<String> = FolderRows.conversationsIn(sql, name)

    /** Deletes folder [name], keeping its chats (un-filed); null when there is none. */
    internal fun deleteFolderNow(
        name: String,
    ): DeletedFolder? = folderWrite({ it != null }) { FolderRows.delete(sql, name) }

    /** Restores [deleted] at its position with its captured chats; false when its name is taken again. */
    internal fun restoreFolderNow(
        deleted: DeletedFolder,
    ): Boolean = folderWrite({ it }) { FolderRows.restore(sql, deleted) }

    /** Renames folder [from] to [to], re-filing its chats; false when [from] is missing or [to] taken. */
    internal fun renameFolderNow(
        from: String,
        to: String,
    ): Boolean = folderWrite({ it }) { FolderRows.rename(sql, from, to) }

    /** Adds folder [name] at the end; false when it exists. */
    internal fun createFolderNow(name: String): Boolean = folderWrite({ it }) { FolderRows.create(sql, name) }

    private fun <T> folderWrite(
        wrote: (T) -> Boolean,
        block: () -> T,
    ): T {
        sql.beginTransaction()
        val result =
            try {
                block().also { sql.setTransactionSuccessful() }
            } finally {
                sql.endTransaction()
            }
        if (wrote(result)) changed()
        return result
    }

    /**
     * Something the conversation rows DERIVE changed outside this class — a peer's identity was verified, un-verified
     * or accepted (MSGR-2.6-ANDROID) — so the chat list and the header re-read. Writes nothing.
     */
    fun notifyChanged() = changed()

    private fun changed() = version.update { it + 1 }

    private suspend fun <T> write(block: () -> T): T {
        val result = onDb(block)
        changed()
        return result
    }

    private suspend fun <T> onDb(block: () -> T): T = withContext(MsgrDb.dispatcher) { block() }

    private companion object {
        // `verified` (MSGR-2.6-ANDROID) is derived: a direct conversation whose peer has identity rows, every one of
        // them verified — the same rule as SqlCipherProtocolStore.isVerified. Groups and Note to Self never are.
        const val SELECT_CONVERSATIONS =
            """SELECT id, kind, peer_aci, title, pinned, folder, muted, request, unread_count, preview_kind,
                preview_text, preview_meta, last_message_at, draft, expire_timer_seconds, blocked,
                (kind = 'direct'
                    AND EXISTS (SELECT 1 FROM identities i WHERE i.address = conversations.peer_aci)
                    AND NOT EXISTS (
                        SELECT 1 FROM identities i WHERE i.address = conversations.peer_aci AND i.verified = 0
                    )) AS verified
                FROM conversations"""

        fun SupportSQLiteDatabase.queryConversations(): List<ConversationRow> = query(
            "$SELECT_CONVERSATIONS ORDER BY pinned DESC, last_message_at DESC",
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.toRow())
            }
        }

        /** A Note to Self row that has never held a message: what [selfConversationNow] seeds (MSGR-3.20-ANDROID). */
        const val UNTOUCHED_SELF = "kind = 'self' AND last_message_at IS NULL AND preview_kind IS NULL"

        /**
         * [SettingKeys.NOTE_TO_SELF_DELETED]'s value when the deleted row had no peer yet (MSGR-11.88-ANDROID): still
         * "deleted" to the seed, but never equal to an aci, so no direct lookup is redirected by it.
         */
        const val PEERLESS_SELF_DELETED = "-"

        /** Ids bound per [conversationsNow] query: well under SQLite's 999 bound-variable floor on older platforms. */
        const val MAX_IDS_PER_QUERY = 500

        const val FOLDERS_SQL = "SELECT name FROM folders ORDER BY position, name"

        fun SupportSQLiteDatabase.queryFolders(): List<String> = query(FOLDERS_SQL).use {
            buildList { while (it.moveToNext()) add(it.getString(0)) }
        }

        fun Boolean.asInt(): Int = if (this) 1 else 0

        fun Cursor.stringOrNull(index: Int): String? = if (isNull(index)) null else getString(index)

        fun Cursor.toRow(): ConversationRow = ConversationRow(
            id = getString(Col.ID),
            kind = ConversationKind.fromSql(stringOrNull(Col.KIND)),
            peerAci = stringOrNull(Col.PEER_ACI),
            title = stringOrNull(Col.TITLE),
            pinned = getInt(Col.PINNED) != 0,
            folder = stringOrNull(Col.FOLDER),
            muted = getInt(Col.MUTED) != 0,
            request = getInt(Col.REQUEST) != 0,
            unreadCount = getInt(Col.UNREAD),
            previewKind = stringOrNull(Col.PREVIEW_KIND),
            previewText = stringOrNull(Col.PREVIEW_TEXT),
            previewMeta = stringOrNull(Col.PREVIEW_META),
            lastMessageAt = if (isNull(Col.LAST_MESSAGE_AT)) null else getLong(Col.LAST_MESSAGE_AT),
            draft = stringOrNull(Col.DRAFT),
            expireTimerSeconds = getInt(Col.EXPIRE_TIMER),
            verified = getInt(Col.VERIFIED) != 0,
            blocked = getInt(Col.BLOCKED) != 0,
        )
    }

    /** Column positions of the conversations query's SELECT list. */
    private object Col {
        const val ID = 0
        const val KIND = 1
        const val PEER_ACI = 2
        const val TITLE = 3
        const val PINNED = 4
        const val FOLDER = 5
        const val MUTED = 6
        const val REQUEST = 7
        const val UNREAD = 8
        const val PREVIEW_KIND = 9
        const val PREVIEW_TEXT = 10
        const val PREVIEW_META = 11
        const val LAST_MESSAGE_AT = 12
        const val DRAFT = 13
        const val EXPIRE_TIMER = 14
        const val BLOCKED = 15
        const val VERIFIED = 16
    }
}
