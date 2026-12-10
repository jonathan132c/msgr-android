package app.msgr.core.groups

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.messaging.InMemoryMessageStore
import java.util.UUID

/**
 * The groups seam (MSGR-6.2-ANDROID): what this device knows about each group, and the group conversation every group
 * message lands in. A group's conversation id IS its group id, so a group envelope's groupId tag names the
 * conversation with no lookup table. [InMemoryGroupStore] backs the :core tests; :app's GroupDao implements it over
 * msgr.db (migration 0012), and the shared GroupStoreContractTest holds the two together.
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

    /**
     * MSGR-33.13-ANDROID: remembers that the sender key of [address] device [deviceId] for [distributionId] belongs to
     * group [groupId] (an active member's SenderKeyDistributionMessage), so [wipeGroup] deletes exactly that
     * (address, device, distribution id) row — never every member's key for an id another group may also use.
     */
    fun recordDistribution(
        groupId: String,
        address: String,
        deviceId: Int,
        distributionId: UUID,
    )

    /**
     * MSGR-33.13-ANDROID: deletes everything this device holds of group [groupId] in ONE transaction — the group row
     * (its key and roster), the sender key recorded for it per (address, device, distribution id) (and every key of
     * its own and initial distribution ids), its pending-disband mark, its conversation (the draft is a column of it)
     * and every message, reaction, pin, edit, link preview, story quote, outbox and attachment row in it — writing no
     * system row. Returns what went, so the caller can delete attachment files and notifications after the commit;
     * null when nothing of the group was held, so a second call is a no-op.
     */
    fun wipeGroup(groupId: String): GroupWipe?

    fun isWiped(groupId: String): Boolean = false

    /** MSGR-33.13-ANDROID: [groupId]'s groupDisband could not be confirmed (offline); re-checked on next connect. */
    fun markDisbandPending(groupId: String)

    /** MSGR-33.13-ANDROID: [groupId]'s groupDisband was answered (200/403), so it is no longer re-checked. */
    fun clearDisbandPending(groupId: String)

    /** MSGR-33.13-ANDROID: every group whose groupDisband waits for a GET /groups/{id} that answers. */
    fun disbandsPending(): List<String>
}

/**
 * MSGR-33.13-ANDROID: what one [GroupStore.wipeGroup] deleted: the conversation id (= the group id) whose notifications
 * the caller cancels, and the ids of the deleted messages whose attachment files (filesDir/attachments/<id>/) it
 * deletes once the transaction committed.
 */
data class GroupWipe(
    val conversationId: String,
    val messageIds: List<String>,
)

/** [GroupStore] in memory, writing its conversations into the tests' [InMemoryMessageStore]. Synchronized. */
class InMemoryGroupStore(
    private val messages: InMemoryMessageStore,
) : GroupStore {
    private val records = LinkedHashMap<String, GroupRecord>()
    private val distributions = LinkedHashMap<String, MutableSet<Triple<String, Int, UUID>>>()
    private val pending = LinkedHashSet<String>()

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

    @Synchronized
    override fun recordDistribution(
        groupId: String,
        address: String,
        deviceId: Int,
        distributionId: UUID,
    ) {
        distributions.getOrPut(groupId) { LinkedHashSet() } += Triple(address, deviceId, distributionId)
    }

    /** The distribution ids recorded for [groupId] (tests: a wipe forgets them). */
    @Synchronized
    fun distributions(groupId: String): Set<UUID> = distributions[groupId].orEmpty().map { it.third }.toSet()

    @Synchronized
    override fun wipeGroup(groupId: String): GroupWipe? {
        val conversation = messages.conversation(groupId)?.takeIf { it.kind == ConversationKind.Group }
        val held = records.remove(groupId) != null
        distributions.remove(groupId)
        pending.remove(groupId)
        if (!held && conversation == null) return null
        val ids = messages.messages(groupId).map { it.id }
        messages.deleteMessages(ids)
        if (conversation != null) messages.removeConversation(groupId)
        return GroupWipe(groupId, ids)
    }

    @Synchronized
    override fun markDisbandPending(groupId: String) {
        pending += groupId
    }

    @Synchronized
    override fun clearDisbandPending(groupId: String) {
        pending -= groupId
    }

    @Synchronized
    override fun disbandsPending(): List<String> = pending.toList()
}
