package app.msgr.core.groups

import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.log.Logger
import app.msgr.core.messaging.ContentSender
import app.msgr.core.messaging.EnvelopeType
import app.msgr.core.messaging.OwnDeviceSessions
import app.msgr.core.messaging.SendFailure
import app.msgr.core.messaging.SendResult
import kotlinx.serialization.SerializationException
import org.signal.libsignal.protocol.NoSessionException
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.groups.GroupCipher
import org.signal.libsignal.protocol.groups.GroupSessionBuilder
import org.signal.libsignal.protocol.state.SignalProtocolStore
import java.util.Base64

/**
 * The ONE group send rule, shared by [GroupSender.canSend] and the story composer's "Send to" rows: [aci] may send to
 * [record] now — it is active, and sendMessages admits [aci]'s role.
 */
fun canSendToGroup(
    record: GroupRecord,
    aci: String,
): Boolean = record.status == GroupStatus.Active &&
    record.permissions.allows(GroupPermission.SendMessages, record.roleOf(aci))

/**
 * Sender-key group messaging, sending side (MSGR-6.2-ANDROID), all cryptography libsignal's:
 *
 * - [distribute]: every active member that does not yet hold this device's sender key for the group's current
 *   distributionId gets a SenderKeyDistributionMessage (GroupSessionBuilder.create) 1:1, as a
 *   [Content.SenderKeyDistribution] through the [ContentSender] — which fetches PQXDH bundles and repairs 409/410 for
 *   every device of that member, exactly as a 1:1 message does;
 * - [send]: the padded content document is GroupCipher.encrypt-ed ONCE and posted with PUT /groups/{id}/messages as
 *   one envelope per member device. MSGR-3.6's repair applies over the whole roster: a 409 archives the extraDevices'
 *   sessions and re-distributes to the members with missingDevices (whose 1:1 send discovers the new device); a 410
 *   archives the staleDevices' sessions and re-distributes to their members; either is retried ONCE. A 403 means this
 *   account is no longer a member: the group is marked [GroupStatus.Left].
 *
 * Own linked devices (MSGR-6.17-ANDROID, Jira MSGR-635): every batch addresses each device of every active member
 * except this sending device — this account's other devices included, as the relay expects them (before, the own aci
 * was dropped and every send from an account with a linked device met a 409 twice). An own device gets NO sender-key
 * distribution (it drops what it cannot decrypt, unrecorded); a 409/410 naming one only builds its session through
 * [ownSessions], never a 1:1 send to the own aci. A device with nobody else to address sends nothing and succeeds.
 * An own device whose fetch built no session is not fetched again until [listGeneration] changes (MSGR-11.227-ANDROID).
 * Blocking and NOT thread-safe, like MessageSender.
 */
// detekt LongParameterList: each collaborator is a distinct seam the tests replace.
// ReturnCount: send's attempt loop ends early on each typed failure.
@Suppress("LongParameterList", "ReturnCount")
class GroupSender(
    private val protocol: SignalProtocolStore,
    private val store: GroupStore,
    private val client: GroupClient,
    private val oneToOne: ContentSender,
    private val selfAci: String,
    private val selfDeviceId: Int = PRIMARY_DEVICE_ID,
    private val logger: Logger? = null,
    /** Own-device sessions for a 409/410 (MSGR-6.17-ANDROID); required, so no wiring can silently omit it. */
    private val ownSessions: OwnDeviceSessions,
    /**
     * Changes with every successful GET /devices (OwnDevices.generation, MSGR-11.227-ANDROID): an own device whose
     * session could not be built is asked again once per listing, not on every group send.
     */
    private val listGeneration: () -> Long = { 0L },
) {
    private val self: SignalProtocolAddress get() = SignalProtocolAddress(selfAci, selfDeviceId)

    /**
     * Own devices of generation [unservedFor] whose GET /keys/{ownAci}/{id} answered but built no session
     * (MSGR-11.227-ANDROID, as MessageSender's MSGR-11.31 sentSync bookkeeping): a 409/410 naming one again does not
     * re-fetch it until the device list changes. A fetch with no answer at all (offline) is never remembered.
     */
    private val unserved = mutableSetOf<Int>()
    private var unservedFor: Long? = null

    /**
     * Sends this device's current sender key to every active member not in [GroupRecord.senderKeySentTo], records
     * who received both keys when a group-state key exists; failures are reported after every pending member.
     */
    fun distribute(
        record: GroupRecord,
        timestamp: Long,
        groupKeys: ContentSender = oneToOne,
    ): Pair<GroupRecord, GroupFailure?> {
        val pending = record.activeMembers.map { it.aci }.filter { it != selfAci && it !in record.senderKeySentTo }
        if (pending.isEmpty()) return record to null
        val message = GroupSessionBuilder(protocol).create(self, record.distributionId)
        val content = Content.SenderKeyDistribution(record.id, message.serialize())
        var updated = record
        var failure: GroupFailure? = null
        for (aci in pending) {
            val groupKey = record.key?.let { Content.GroupKey(record.id, it, record.revision) }
            val keyResult = groupKey?.let { groupKeys.send(aci, it, timestamp) } ?: SendResult.Sent
            val result = if (keyResult == SendResult.Sent) oneToOne.send(aci, content, timestamp) else keyResult
            if (result != SendResult.Sent) {
                if (failure == null) {
                    failure = GroupFailure.Undelivered(result as? SendFailure ?: SendFailure.InvalidResponse)
                }
                continue
            }
            updated = updated.copy(senderKeySentTo = updated.senderKeySentTo + aci)
        }
        store.putGroup(updated)
        logger?.info(TAG, "sender_key_distributed")
        return updated to failure
    }

    /**
     * Encrypts [content] once under the group's sender key and posts it to every member device of group [groupId].
     * Refused with [GroupFailure.NotAllowed], before any request, while this device is pending or has left, or when
     * its role does not satisfy sendMessages.
     */
    fun send(
        groupId: String,
        content: Content,
        timestamp: Long,
    ): GroupOutcome {
        var record = store.group(groupId) ?: return GroupFailure.NotFound
        if (!canSend(record)) return GroupFailure.NotAllowed.also { logger?.warn(TAG, "group_send_not_allowed") }
        val padded = ContentCodec.encode(content)
        val type = envelopeType(content)
        var outcome: GroupOutcome = GroupFailure.InvalidResponse
        for (attempt in 0..MAX_RETRIES) {
            val (distributed, failure) = distribute(record, timestamp)
            if (failure != null) return failure
            record = distributed
            val step = attempt(record, padded, type, timestamp)
            outcome = step.outcome
            val repair = step.repair
            if (repair == null || attempt == MAX_RETRIES) break
            record = repair(record).also(store::putGroup)
        }
        if (outcome == GroupFailure.Left) store.putGroup(record.copy(status = GroupStatus.Left))
        if (outcome != GroupOutcome.Done) logger?.warn(TAG, "group_send_failed")
        return outcome
    }

    /** True when this device may send to [record] now: active, and sendMessages admits its role. */
    fun canSend(record: GroupRecord): Boolean = canSendToGroup(record, selfAci)

    private fun attempt(
        record: GroupRecord,
        padded: ByteArray,
        type: String,
        timestamp: Long,
    ): Attempt {
        val ciphertext =
            try {
                GroupCipher(protocol, self).encrypt(record.distributionId, padded).serialize()
            } catch (_: NoSessionException) {
                return Attempt(GroupFailure.InvalidResponse)
            }
        val content = Base64.getEncoder().encodeToString(ciphertext)
        val envelopes =
            record.activeMembers
                .flatMap { member ->
                    devices(member.aci).map { device ->
                        envelope(SignalProtocolAddress(member.aci, device), type, content)
                    }
                }
        if (envelopes.isEmpty()) return Attempt(GroupOutcome.Done)
        val response =
            client.submit(record.id, GroupMessagesRequest(timestamp, envelopes))
                ?: return Attempt(GroupFailure.NetworkUnavailable)
        return when (response.status) {
            in HTTP_OK until HTTP_MULTIPLE_CHOICES -> Attempt(GroupOutcome.Done)
            HTTP_FORBIDDEN -> Attempt(GroupFailure.Left)
            HTTP_NOT_FOUND -> Attempt(GroupFailure.NotFound)
            HTTP_CONFLICT -> {
                logger?.warn(TAG, "group_device_mismatch")
                val mismatch =
                    parse<GroupMismatchResponse>(response.body) ?: return Attempt(GroupFailure.InvalidResponse)
                Attempt(GroupFailure.Rejected(response.status)) { current ->
                    mismatch.extraDevices.forEach { archive(SignalProtocolAddress(it.aci, it.deviceId)) }
                    establishOwn(mismatch.missingDevices)
                    // Only members with a NEW device get the sender key again; an extra device's member never does
                    // (a removed member's devices are all extra, and must not be handed the current key). The own
                    // aci in it is inert: distribute never sends to selfAci.
                    val redo = mismatch.missingDevices.map { it.aci.lowercase() }.toSet()
                    current.copy(senderKeySentTo = current.senderKeySentTo - redo)
                }
            }
            HTTP_GONE -> {
                logger?.warn(TAG, "group_stale_devices")
                val stale = parse<GroupStaleResponse>(response.body) ?: return Attempt(GroupFailure.InvalidResponse)
                Attempt(GroupFailure.Rejected(response.status)) { current ->
                    stale.staleDevices.forEach { archive(SignalProtocolAddress(it.aci, it.deviceId)) }
                    establishOwn(stale.staleDevices)
                    current.copy(senderKeySentTo = current.senderKeySentTo - stale.staleDevices.map { it.aci }.toSet())
                }
            }
            else -> Attempt(GroupFailure.Rejected(response.status))
        }
    }

    private fun envelope(
        address: SignalProtocolAddress,
        type: String,
        content: String,
    ): GroupEnvelopeBody = GroupEnvelopeBody(
        address.name,
        address.deviceId,
        SessionCipher(protocol, address).remoteRegistrationId,
        type,
        content,
    )

    /**
     * Every item's `type` for [content]: a typing indicator is [EnvelopeType.TYPING] — the relay's push wake reads only
     * this tag and wakes no one for it (MSGR-3.19-ANDROID, extended to the group route by MSGR-3.21-ANDROID); a story
     * is [EnvelopeType.STORY], as on the 1:1 route (MSGR-23.8-ANDROID); anything else stays
     * [EnvelopeType.CIPHERTEXT]. Receivers route a group envelope by its groupId, never by this tag.
     */
    private fun envelopeType(content: Content): String = when (content) {
        is Content.Typing -> EnvelopeType.TYPING
        // MSGR-23.8-ANDROID: a group story carries the same `story` tag a 1:1 story does; receivers still route a
        // group envelope by its groupId.
        is Content.Story -> EnvelopeType.STORY
        else -> EnvelopeType.CIPHERTEXT
    }

    /**
     * [aci]'s devices with a usable 1:1 session — the ones its sender-key distribution reached. For the own aci
     * (MSGR-6.17-ANDROID): never this device, and only devices presenting this account's identity key — a genuine
     * sibling shares it (linking copies it), while TOFU alone would trust any key a relay-served device id carried.
     */
    private fun devices(aci: String): List<Int> {
        val own = if (aci == selfAci) protocol.identityKeyPair.publicKey else null
        return (listOf(PRIMARY_DEVICE_ID) + protocol.getSubDeviceSessions(aci))
            .distinct()
            .sorted()
            .filterNot { own != null && it == selfDeviceId }
            .filter { protocol.loadSession(SignalProtocolAddress(aci, it))?.hasSenderChain() == true }
            .filter { own == null || protocol.getIdentity(SignalProtocolAddress(aci, it)) == own }
    }

    /**
     * Builds a session with each own device [addresses] names, other than this one (MSGR-6.17-ANDROID), sending it
     * nothing; one that fails stays unaddressed, so the retry's answer reports it. One already in [unserved] for the
     * current [listGeneration] is skipped; one whose fetch answered without a session joins it (MSGR-11.227-ANDROID).
     */
    private fun establishOwn(addresses: List<WireAddress>) {
        val generation = listGeneration()
        if (generation != unservedFor) {
            unservedFor = generation
            unserved.clear()
        }
        addresses
            .filter { it.aci.equals(selfAci, ignoreCase = true) && it.deviceId != selfDeviceId }
            .map { it.deviceId }
            .filterNot { it in unserved }
            .forEach { device ->
                val failure = ownSessions.establish(selfAci, device) ?: return@forEach
                logger?.warn(TAG, "own_device_session_failed")
                if (failure != SendFailure.NetworkUnavailable) unserved += device
            }
    }

    private fun archive(address: SignalProtocolAddress) {
        val record = protocol.loadSession(address) ?: return
        record.archiveCurrentState()
        protocol.storeSession(address, record)
    }

    private inline fun <reified T> parse(body: String): T? = try {
        GroupsJson.decodeFromString<T>(body)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    /** One PUT's outcome; [repair] (only for a 409/410) fixes sessions and the distribution list before the retry. */
    private class Attempt(
        val outcome: GroupOutcome,
        val repair: ((GroupRecord) -> GroupRecord)? = null,
    )

    private companion object {
        const val TAG = "msgr.groups"
        const val PRIMARY_DEVICE_ID = 1

        /** A 409 or 410 is retried exactly once. */
        const val MAX_RETRIES = 1
        const val HTTP_OK = 200
        const val HTTP_MULTIPLE_CHOICES = 300
        const val HTTP_FORBIDDEN = 403
        const val HTTP_NOT_FOUND = 404
        const val HTTP_CONFLICT = 409
        const val HTTP_GONE = 410
    }
}
