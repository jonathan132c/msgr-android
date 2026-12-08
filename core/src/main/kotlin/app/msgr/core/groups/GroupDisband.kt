package app.msgr.core.groups

import app.msgr.core.content.Content
import app.msgr.core.log.Logger
import app.msgr.core.messaging.ContentSender
import app.msgr.core.messaging.SendResult

/**
 * An admin disbands a group (MSGR-33.3-ANDROID, the disband contract shared with MSGR-33.1-SERVER and the other
 * clients), strictly in this order:
 *
 * 1. the stored record and its last-known roster are read BEFORE anything is deleted; a caller that is not an admin of
 *    an active group is refused with [GroupFailure.NotAllowed] and no request at all;
 * 2. DELETE /groups/{id} ([GroupClient.disband]). Any failure is returned as it came — a 403 is
 *    [GroupFailure.NotAllowed], no answer [GroupFailure.NetworkUnavailable] — with NOTHING sent and NOTHING wiped here
 *    (a 404 is the one exception: the client already reported the group gone to the one wipe, as on every route);
 * 3. after the 204, one [Content.GroupDisband] `{"groupId","kind":"groupDisband","timestamp","v":1}` goes 1:1 through
 *    [oneToOne] — ordinary session encryption, PUT /messages/{aci} — to every device of every active member on that
 *    roster except this sending device. This account's own aci is addressed too: MessageSender sends it, unwrapped,
 *    to every own sibling the device list names (the MSGR-7.2 / MSGR-11.31 own-device path). No 1:1 conversation,
 *    message row or request is written for any of it;
 * 4. the group is wiped locally through the ONE [GroupWiper] (MSGR-33.13-ANDROID's entry point), even when a 1:1 leg
 *    failed — the relay already deleted the group, and every member that missed the document wipes on its next 404.
 *
 * Blocking and NOT thread-safe: :app runs it under the protocol lock, like every [GroupManager] action. Logs event
 * names only.
 */
// detekt LongParameterList: each collaborator is a distinct seam the tests replace. ReturnCount: guard-clause steps.
@Suppress("LongParameterList", "ReturnCount")
class GroupDisband(
    private val store: GroupStore,
    private val client: GroupClient,
    private val oneToOne: ContentSender,
    private val wiper: GroupWiper,
    private val selfAci: String,
    private val clock: () -> Long,
    private val logger: Logger? = null,
) {
    /** Disbands group [groupId]; [GroupOutcome.Done] once the relay deleted it and this device wiped it. */
    fun disband(groupId: String): GroupOutcome {
        val record = store.group(groupId) ?: return GroupFailure.NotFound
        if (record.status != GroupStatus.Active || record.roleOf(selfAci) != GroupRole.Admin) {
            logger?.warn(TAG, "group_disband_not_allowed")
            return GroupFailure.NotAllowed
        }
        val roster = record.activeMembers.map { it.aci }.distinct()
        val deleted = client.disband(groupId)
        if (deleted != GroupOutcome.Done) return deleted
        val now = clock()
        val document = Content.GroupDisband(groupId, now)
        // MSGR-11.231-ANDROID (the MSGR-33.3 review nit): one blocking 1:1 send per roster aci, one at a time,
        // under the protocol lock — declined, kept sequential. Every leg advances libsignal session state in the
        // single-writer protocol store through a ContentSender that is not thread-safe, so the legs cannot run in
        // parallel; dropping the lock between legs would let other protocol work see a group the relay deleted but
        // this device has not wiped yet (step 3 before step 4). GroupSender's SKDM fan-out and SelfSync send per
        // member the same way. The cost is bounded: a disband runs once per group, and a member that a slow or
        // failed leg misses wipes on its next 404.
        val undelivered = roster.count { aci -> oneToOne.send(aci, document, now) != SendResult.Sent }
        if (undelivered > 0) logger?.warn(TAG, "group_disband_undelivered")
        wiper.wipe(groupId)
        logger?.info(TAG, "group_disbanded")
        return GroupOutcome.Done
    }

    private companion object {
        const val TAG = "msgr.groups"
    }
}
