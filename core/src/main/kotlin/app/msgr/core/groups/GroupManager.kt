package app.msgr.core.groups

import app.msgr.core.content.Content
import app.msgr.core.content.Quote
import app.msgr.core.log.Logger
import app.msgr.core.messaging.ContentSender
import app.msgr.core.messaging.ExpiryRules
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.MessageStore
import java.security.SecureRandom
import java.util.UUID

/**
 * Every group action this device takes (MSGR-6.2-ANDROID), over the relay's routes ([GroupClient]), the sender-key
 * machinery ([GroupSender]) and 1:1 sends ([ContentSender]):
 *
 * - [create]: a random 32-byte group key seals the state; POST /groups; then the key and revision go 1:1 to every
 *   member as a [Content.GroupKey], and this device's sender key as a [Content.SenderKeyDistribution];
 * - roster, permission and state changes are PATCH /groups/{id} at the revision this device last saw (the 409 rule is
 *   [GroupClient.patch]'s; a full-roster change is rebuilt from the relay's current roster before its retry). Each is
 *   refused with [GroupFailure.NotAllowed] BEFORE any request when the caller's role
 *   does not satisfy it: changing a permission, the invite-link approval, a role, or a pending request is admins'
 *   only; editing info and the timer follow editInfo; adding members follows addMembers;
 * - [remove] rotates BOTH the group key (the state is resealed) and this device's distributionId, so the removed
 *   member can read neither the new state nor any later message; [leave] is the self-removing PATCH;
 * - [joinByLink]: POST /groups/join/{linkId}; a pending reply opens the conversation in
 *   [GroupStatus.PendingApproval], where [send] is NotAllowed with no request at all;
 * - [refresh] re-reads the relay's view (GET /groups/{id}); a member gone from the roster rotates this device's own
 *   sender key the same way [remove] does.
 *
 * Blocking and NOT thread-safe: :app runs every call under the protocol lock, like the 1:1 sender.
 */
// detekt TooManyFunctions: one function per group action on the Group info screen, plus their shared steps.
// LongParameterList: each collaborator is a distinct seam the tests replace. ReturnCount: guard-clause actions.
@Suppress("TooManyFunctions", "LongParameterList", "ReturnCount")
class GroupManager(
    private val store: GroupStore,
    private val messages: MessageStore,
    private val client: GroupClient,
    private val sender: GroupSender,
    private val oneToOne: ContentSender,
    private val selfAci: String,
    private val clock: () -> Long,
    private val random: SecureRandom = SecureRandom(),
    private val logger: Logger? = null,
) {
    /** Creates a group named [name] with [memberAcis] (this account becomes its admin) and shares its keys. */
    fun create(
        name: String,
        description: String,
        memberAcis: List<String>,
        permissions: GroupPermissions = GroupPermissions(),
        inviteLinkApproval: Boolean = false,
    ): GroupOutcome {
        val key = GroupStateCipher.newKey(random)
        val state = GroupState(name.trim(), description.trim())
        val sealed = GroupStateCipher.seal(state, key, random)
        val members = memberAcis.distinct().filter { it != selfAci }.map { GroupMember(it, GroupRole.Member) }
        val created = client.create(members, sealed, permissions, inviteLinkApproval)
        if (created !is GroupOutcome.Created) return created
        val record =
            GroupRecord(
                id = created.groupId,
                revision = created.revision,
                members = listOf(GroupMember(selfAci, GroupRole.Admin)) + members,
                permissions = permissions,
                state = state,
                inviteLinkApproval = inviteLinkApproval,
                key = key,
            )
        save(record)
        logger?.info(TAG, "group_created")
        // Creation is committed; pending key delivery must not invite a second POST /groups.
        shareKeys(record, record.activeMembers.map { it.aci })
        return created
    }

    /** Sets [permission] to [level] (admins only). */
    fun setPermission(
        groupId: String,
        permission: GroupPermission,
        level: PermissionLevel,
    ): GroupOutcome = change(groupId, admin = true) { record ->
        val permissions = record.permissions.with(permission, level)
        GroupChange(permissions = permissions) to record.copy(permissions = permissions)
    }

    /** Turns invite-link admin approval on or off (admins only). */
    fun setInviteLinkApproval(
        groupId: String,
        on: Boolean,
    ): GroupOutcome = change(groupId, admin = true) { record ->
        GroupChange(inviteLinkApproval = on) to record.copy(inviteLinkApproval = on)
    }

    /**
     * Turns the group's screenshot requirement [on] or off (MSGR-33.9-ANDROID; admins only). A non-admin is refused
     * with [GroupFailure.NotAllowed] before any request; a relay 403 is the same and nothing is saved. Once the PATCH
     * went through the flag is saved and ONE outgoing "You required screenshot blocking" row is written.
     */
    fun setBlockScreenshotters(
        groupId: String,
        on: Boolean,
    ): GroupOutcome {
        val outcome =
            change(groupId, admin = true) { record ->
                GroupChange(blockScreenshotters = on) to record.copy(blockScreenshotters = on)
            }
        if (outcome is GroupOutcome.Patched) GroupScreenshotRows.adminRow(messages, groupId, selfAci, on, clock())
        return outcome
    }

    /** Renames the group and/or changes its description (editInfo). */
    fun editInfo(
        groupId: String,
        name: String,
        description: String,
    ): GroupOutcome = changeState(groupId) { it.copy(name = name.trim(), description = description.trim()) }

    /** Sets the group's disappearing-message timer (editInfo); the value lives in the encrypted state. */
    fun setTimer(
        groupId: String,
        seconds: Int,
    ): GroupOutcome {
        if (seconds !in 0..ExpiryRules.MAX_TIMER_SECONDS) return GroupFailure.NotAllowed
        return changeState(groupId) { it.copy(timerSeconds = seconds) }
    }

    /**
     * Adds [acis] as members (addMembers) in ONE PATCH /groups/{id} at the revision on record (one 409 retry, rebuilt
     * from the relay's roster), then shares the group key and this device's sender key with them.
     *
     * MSGR-6.4-ANDROID: once the PATCH went through, exactly one [MessageKind.MembersAdded] row ("You added Mara and
     * Jonas") is written to the group's transcript, naming those it actually added by [names] (aci → short name) in
     * the order they were asked for. The row records the roster change, which has happened, so it is written even when
     * the key share that follows fails — that failure is still what this returns.
     */
    fun addMembers(
        groupId: String,
        acis: List<String>,
        names: Map<String, String> = emptyMap(),
    ): GroupOutcome {
        val record = store.group(groupId) ?: return GroupFailure.NotFound
        val allowed = { current: GroupRecord -> mayAct(current, GroupPermission.AddMembers) }
        if (!allowed(record)) return GroupFailure.NotAllowed
        var added = emptyList<String>()
        val outcome =
            patch(record, allowed) { current ->
                val joining =
                    acis.distinct().filter { current.roleOf(it) == null }.map { GroupMember(it, GroupRole.Member) }
                added = joining.map { it.aci }
                if (joining.isEmpty()) return@patch null
                val members = current.members + joining
                GroupChange(members = members) to current.copy(members = members)
            }
        if (outcome !is GroupOutcome.Patched) return outcome
        recordAdded(groupId, added.mapNotNull { names[it] })
        logger?.info(TAG, "group_members_added")
        return shareAfter(groupId, added) ?: outcome
    }

    /** The one "You added …" system row of an addMembers that went through, outgoing so it is never unread. */
    private fun recordAdded(
        groupId: String,
        names: List<String>,
    ) {
        val now = clock()
        val row =
            MessageRow(
                id = UUID.randomUUID().toString(),
                conversationId = groupId,
                senderAci = selfAci,
                sentAt = now,
                receivedAt = now,
                body = AddMembersRules.namesBody(names),
                kind = MessageKind.MembersAdded,
            )
        messages.insertMessage(row, incoming = false)
    }

    /** Makes member [aci] an admin (admins only). */
    fun makeAdmin(
        groupId: String,
        aci: String,
    ): GroupOutcome = change(groupId, admin = true) { record ->
        if (record.roleOf(aci) == null) return@change null
        val members = record.members.map { if (it.aci == aci) it.copy(role = GroupRole.Admin) else it }
        GroupChange(members = members) to record.copy(members = members)
    }

    /** Approves pending join [aci] (admins only): it becomes a member and is sent the keys. */
    fun approve(
        groupId: String,
        aci: String,
    ): GroupOutcome {
        val outcome =
            change(groupId, admin = true) { record ->
                if (record.roleOf(aci) != GroupRole.Pending) return@change null
                val members =
                    record.members.map { member ->
                        val promote = member.aci == aci && member.role == GroupRole.Pending
                        if (promote) member.copy(role = GroupRole.Member) else member
                    }
                GroupChange(members = members) to record.copy(members = members)
            }
        return if (outcome is GroupOutcome.Patched) shareAfter(groupId, listOf(aci)) ?: outcome else outcome
    }

    /** Rejects pending join [aci] (admins only): its row is dropped from the roster. */
    fun reject(
        groupId: String,
        aci: String,
    ): GroupOutcome = change(groupId, admin = true) { record ->
        if (record.roleOf(aci) != GroupRole.Pending) return@change null
        val members = record.members.filterNot { it.aci == aci && it.role == GroupRole.Pending }
        GroupChange(members = members) to record.copy(members = members)
    }

    /**
     * Removes member [aci] (admins only). The group key is replaced and the state resealed under it, and this device's
     * distributionId rotates, so [aci] can open neither the new state nor any later message; the remaining members get
     * the new key and sender key.
     */
    fun remove(
        groupId: String,
        aci: String,
    ): GroupOutcome {
        val record = store.group(groupId) ?: return GroupFailure.NotFound
        if (!isAdmin(record) || aci == selfAci) return GroupFailure.NotAllowed
        val outcome =
            patch(record, ::isAdmin) { current ->
                if (current.roleOf(aci) == null) return@patch null
                val key = GroupStateCipher.newKey(random)
                val target =
                    current.copy(
                        members = current.members.filterNot { it.aci == aci },
                        key = key,
                        distributionId = GroupDistribution.rotated(),
                        senderKeySentTo = emptySet(),
                    )
                val sealed = current.state?.let { GroupStateCipher.seal(it, key, random) }
                GroupChange(members = target.members, stateCiphertext = sealed) to target
            }
        if (outcome !is GroupOutcome.Patched) return outcome
        logger?.info(TAG, "group_member_removed")
        val saved = store.group(groupId) ?: return GroupFailure.NotFound
        return shareKeys(saved, saved.activeMembers.map { it.aci }) ?: outcome
    }

    /** Leaves the group: the PATCH that removes this account. The conversation stays, read-only. */
    fun leave(groupId: String): GroupOutcome {
        val record = store.group(groupId) ?: return GroupFailure.NotFound
        val allowed = { current: GroupRecord -> current.status == GroupStatus.Active }
        if (!allowed(record)) return GroupFailure.NotAllowed
        return patch(record, allowed) { current ->
            if (current.roleOf(selfAci) == null) return@patch null
            val members = current.members.filterNot { it.aci == selfAci }
            val target = current.copy(members = members, status = GroupStatus.Left)
            GroupChange(members = target.members) to target
        }
    }

    /** Mints a new invite link (admins only) and remembers its id. */
    fun createInviteLink(groupId: String): GroupOutcome {
        val record = store.group(groupId) ?: return GroupFailure.NotFound
        if (!isAdmin(record)) return GroupFailure.NotAllowed
        val minted = client.mintInviteLink(groupId)
        if (minted is GroupOutcome.InviteLink) store.putGroup(record.copy(inviteLinkId = minted.linkId))
        return minted
    }

    /**
     * Joins by invite link [linkId]. A pending reply opens the conversation waiting for approval (no composer, and
     * [send] refuses); otherwise the relay's view is read and this device's sender key goes to every member.
     */
    fun joinByLink(linkId: String): GroupOutcome {
        val joined = client.join(linkId)
        if (joined !is GroupOutcome.Joined) return joined
        val existing = store.group(joined.groupId)
        val role = if (joined.pending) GroupRole.Pending else GroupRole.Member
        val record =
            (existing ?: GroupRecord(joined.groupId, revision = 0, members = emptyList())).copy(
                members = (existing?.members.orEmpty().filterNot { it.aci == selfAci }) + GroupMember(selfAci, role),
                status = if (joined.pending) GroupStatus.PendingApproval else GroupStatus.Active,
            )
        save(record)
        logger?.info(TAG, if (joined.pending) "group_join_pending" else "group_joined")
        if (!joined.pending) {
            val fresh = refresh(joined.groupId) ?: return joined
            sender.distribute(fresh, clock())
        }
        return joined
    }

    /**
     * Re-reads group [groupId] from the relay and stores it (with [key] when a new group key arrived); null when the
     * relay could not be read. A 403 marks the group [GroupStatus.Left] (read-only, kept). A 404 is null and saves
     * nothing (MSGR-33.13-ANDROID): the group is gone from the relay, [GroupClient] has already reported it to the one
     * wipe, and saving a Left record here would bring its conversation back ([save] creates it).
     */
    fun refresh(
        groupId: String,
        key: ByteArray? = null,
    ): GroupRecord? = when (val fetched = client.fetch(groupId)) {
        is GroupOutcome.Fetched -> adopt(fetched.snapshot, key)
        GroupFailure.NotAllowed -> store.group(groupId)?.copy(status = GroupStatus.Left)?.also(::save)
        else -> null
    }

    /**
     * Sends [body] (mentioning [mentions]) to group [groupId] and stores it as an outgoing row: Sent when the relay
     * took it, Failed otherwise. Refused with [GroupFailure.NotAllowed] — nothing stored, no request — while this
     * device is pending approval or has left, or when sendMessages is admins and this account is a member.
     */
    fun send(
        groupId: String,
        body: String,
        mentions: List<String> = emptyList(),
        quote: Quote? = null,
    ): GroupOutcome {
        val record = store.group(groupId) ?: return GroupFailure.NotFound
        if (!sender.canSend(record)) return GroupFailure.NotAllowed
        val now = clock()
        val timer = record.state?.timerSeconds ?: 0
        val row =
            MessageRow(
                id = UUID.randomUUID().toString(),
                conversationId = groupId,
                senderAci = selfAci,
                sentAt = now,
                receivedAt = now,
                body = body,
                status = MessageStatus.Sending,
                quote = quote,
            ).let { ExpiryRules.outgoing(it, timer.takeIf { t -> t > 0 }) }
        messages.insertMessage(row, incoming = false)
        val content = Content.Text(now, body, quote, timer.takeIf { it > 0 }, mentions = mentions)
        val outcome = sender.send(groupId, content, now)
        messages.advanceStatus(row.id, if (outcome == GroupOutcome.Done) MessageStatus.Sent else MessageStatus.Failed)
        return outcome
    }

    /**
     * Stores [snapshot] as this device's view, opening the state with [key] (or the key on record). An offered [key]
     * that does not open the snapshot's state is never kept: the key on record (and the state it opened) stays.
     */
    internal fun adopt(
        snapshot: GroupSnapshot,
        key: ByteArray?,
    ): GroupRecord {
        val existing = store.group(snapshot.id)
        val (groupKey, state) = openState(snapshot, key, existing)
        val active = snapshot.members.filter { it.role.isActive }.map { it.aci }.toSet()
        val removed = existing?.activeMembers.orEmpty().any { it.aci !in active }
        val status = selfStatus(snapshot)
        val base = existing ?: GroupRecord(snapshot.id, snapshot.revision, snapshot.members)
        val record =
            base.copy(
                revision = snapshot.revision,
                members = snapshot.members,
                permissions = snapshot.permissions,
                state = state,
                inviteLinkApproval = snapshot.inviteLinkApproval,
                blockScreenshotters = snapshot.blockScreenshotters,
                key = groupKey,
                status = status,
                distributionId = if (removed) GroupDistribution.rotated() else base.distributionId,
                senderKeySentTo = if (removed) emptySet() else base.senderKeySentTo.intersect(active),
            )
        save(record)
        if (removed) logger?.info(TAG, "group_sender_key_rotated")
        // MSGR-33.9-ANDROID: a fetch that shows the screenshot requirement changed leaves ONE system row.
        if (GroupScreenshotRows.changed(existing, snapshot.blockScreenshotters)) {
            GroupScreenshotRows.memberRow(messages, snapshot.id, snapshot.blockScreenshotters, clock())
        }
        return record
    }

    /**
     * The key and state [adopt] keeps for [snapshot]: [key] and what it opens when it opens the state, else the key on
     * record ([existing]) and what that opens, else the state on record.
     */
    private fun openState(
        snapshot: GroupSnapshot,
        key: ByteArray?,
        existing: GroupRecord?,
    ): Pair<ByteArray?, GroupState?> {
        val offered = key?.let { k -> GroupStateCipher.open(snapshot.stateCiphertext, k)?.let { k to it } }
        if (key != null && offered == null) logger?.warn(TAG, "group_key_not_adopted")
        if (offered != null) return offered
        val state = existing?.key?.let { GroupStateCipher.open(snapshot.stateCiphertext, it) } ?: existing?.state
        return existing?.key to state
    }

    /** Where this device stands in [snapshot]: off the roster is Left, pending is PendingApproval. */
    private fun selfStatus(snapshot: GroupSnapshot): GroupStatus {
        val role = snapshot.members.firstOrNull { it.aci == selfAci }?.role
        return when (role) {
            null -> GroupStatus.Left
            GroupRole.Pending -> GroupStatus.PendingApproval
            else -> GroupStatus.Active
        }
    }

    /** A PATCH that needs only [build]'s change, checked against admin or editInfo, then stored. */
    private fun change(
        groupId: String,
        admin: Boolean,
        build: (GroupRecord) -> Pair<GroupChange, GroupRecord>?,
    ): GroupOutcome {
        val record = store.group(groupId) ?: return GroupFailure.NotFound
        val allowed = { current: GroupRecord ->
            if (admin) isAdmin(current) else mayAct(current, GroupPermission.EditInfo)
        }
        if (!allowed(record)) return GroupFailure.NotAllowed
        return patch(record, allowed, build)
    }

    /** A state change (editInfo): resealed under the current key and PATCHed. */
    private fun changeState(
        groupId: String,
        update: (GroupState) -> GroupState,
    ): GroupOutcome {
        val record = store.group(groupId) ?: return GroupFailure.NotFound
        if (!mayAct(record, GroupPermission.EditInfo)) return GroupFailure.NotAllowed
        val key = record.key ?: return GroupFailure.NotAllowed
        val state = update(record.state ?: GroupState(GroupRecord.UNTITLED))
        val sealed = GroupStateCipher.seal(state, key, random)
        return patch(record, allowed = null) { GroupChange(stateCiphertext = sealed) to record.copy(state = state) }
    }

    /**
     * PATCHes [record] with [build]'s change and stores [build]'s target at the relay's new revision when it went
     * through; a null [build] (nothing to change) is [GroupOutcome.Done] with no request.
     *
     * A change carrying the full roster is never replayed over a roster someone else changed: on a 409 the relay's
     * view is re-read and adopted, [allowed] re-checked against it and [build] run again on it, and THAT change and
     * target are what the one retry sends and stores. Not allowed any more, or nothing left to change, gives up with
     * [GroupFailure.RevisionConflict]. Changes without a roster (or a null [allowed]) keep the plain retry.
     */
    private fun patch(
        record: GroupRecord,
        allowed: ((GroupRecord) -> Boolean)?,
        build: (GroupRecord) -> Pair<GroupChange, GroupRecord>?,
    ): GroupOutcome {
        val (change, first) = build(record) ?: return GroupOutcome.Done
        var target = first
        val rebase: ((Int) -> GroupChange?)? =
            if (allowed == null || change.members == null) {
                null
            } else {
                { _ ->
                    val rebuilt = rebuild(record.id, allowed, build)
                    rebuilt?.second?.let { target = it }
                    rebuilt?.first
                }
            }
        val outcome = client.patch(record.id, record.revision, change, rebase)
        if (outcome is GroupOutcome.Patched) save(target.copy(revision = outcome.revision))
        return outcome
    }

    /** [build] over the relay's current view of [groupId] (adopted first), when [allowed] still holds there. */
    private fun rebuild(
        groupId: String,
        allowed: (GroupRecord) -> Boolean,
        build: (GroupRecord) -> Pair<GroupChange, GroupRecord>?,
    ): Pair<GroupChange, GroupRecord>? {
        val fetched = client.fetch(groupId) as? GroupOutcome.Fetched ?: return null
        val fresh = adopt(fetched.snapshot, null)
        return if (allowed(fresh)) build(fresh) else null
    }

    /** After a roster change: the current key to [acis] and this device's sender key to whoever lacks it. */
    private fun shareAfter(
        groupId: String,
        acis: List<String>,
    ): GroupFailure? {
        val record = store.group(groupId) ?: return GroupFailure.NotFound
        return shareKeys(record, acis)
    }

    /** Sends the group key at its revision 1:1 to each of [acis] (never to this account), then distributes. */
    private fun shareKeys(
        record: GroupRecord,
        acis: List<String>,
    ): GroupFailure? {
        // A member is marked delivered only after both its state key and SKDM have landed.
        val pending = record.copy(senderKeySentTo = record.senderKeySentTo - acis.toSet())
        return sender.distribute(pending, clock(), oneToOne).second
    }

    private fun save(record: GroupRecord) {
        store.putGroup(record)
        store.groupConversation(record.id, record.title, record.state?.timerSeconds ?: 0, clock())
    }

    private fun isAdmin(record: GroupRecord): Boolean {
        val role = record.roleOf(selfAci)
        return record.status == GroupStatus.Active && role == GroupRole.Admin
    }

    private fun mayAct(
        record: GroupRecord,
        permission: GroupPermission,
    ): Boolean = record.status == GroupStatus.Active && record.permissions.allows(permission, record.roleOf(selfAci))

    private companion object {
        const val TAG = "msgr.groups"
    }
}
