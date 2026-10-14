package app.msgr.core.groups

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.messaging.InMemoryMessageStore

/**
 * The groups seam (MSGR-6.2-ANDROID): what this device knows about each group, and the group conversation every group
 * message lands in. A group's conversation id IS its group id, so a group envelope's groupId tag names the
 * conversation with no lookup table. [InMemoryGroupStore] backs the :core tests; :app's GroupDao implements it over
 * msgr.db (migration 0010), and the shared GroupStoreContractTest holds the two together.
 *
 * Blocking; callers serialize (:app runs every call on msgr.db's single-writer dispatcher).
 */
interface GroupStore {
    /** Group [id], or null when this device has never heard of it. */
    fun group(id: String): GroupRecord?

    /** Every group this device knows, in no particular order. */
    fun groups(): List<GroupRecord>

    /** Inserts or replaces [record], the group key included. */
    fun putGroup(record: GroupRecord)

    /**
     * The conversation of group [groupId] (kind group, id = [groupId]), created at [now] when there is none; an
     * existing one is retitled to [title] when that differs. Its disappearing-message timer follows [timerSeconds].
     */
    fun groupConversation(
        groupId: String,
        title: String,
        timerSeconds: Int,
        now: Long,
    ): ConversationRow
}

/** [GroupStore] in memory, writing its conversations into the tests' [InMemoryMessageStore]. Synchronized. */
class InMemoryGroupStore(
    private val messages: InMemoryMessageStore,
) : GroupStore {
    private val records = LinkedHashMap<String, GroupRecord>()

    @Synchronized
    override fun group(id: String): GroupRecord? = records[id]

    @Synchronized
    override fun groups(): List<GroupRecord> = records.values.toList()

    @Synchronized
    override fun putGroup(record: GroupRecord) {
        records[record.id] = record
    }

    @Synchronized
    override fun groupConversation(
        groupId: String,
        title: String,
        timerSeconds: Int,
        now: Long,
    ): ConversationRow {
        val existing = messages.conversation(groupId)
        val row =
            existing?.copy(title = title, expireTimerSeconds = timerSeconds)
                ?: ConversationRow(
                    id = groupId,
                    kind = ConversationKind.Group,
                    title = title,
                    lastMessageAt = now,
                    expireTimerSeconds = timerSeconds,
                )
        if (row != existing) messages.putConversation(row)
        return row
    }
}
