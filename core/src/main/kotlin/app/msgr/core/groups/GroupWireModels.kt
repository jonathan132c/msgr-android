package app.msgr.core.groups

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// The group wire contract (MSGR-6.1-SERVER src/groups/routes.ts). Field names are the server's JSON keys and must never
// be renamed; every binary value is standard base64. Paths are relative to <MSGR_BASE_URL>/v1.

/** One roster row on the wire: role is admin, member or pending. */
@Serializable
internal data class WireMember(
    val aci: String,
    val role: String,
)

/** The permissions record on the wire, each value admins or members. */
@Serializable
internal data class WirePermissions(
    val addMembers: String,
    val sendMessages: String,
    val editInfo: String,
    val pinMessages: String,
)

/** POST /groups body; the relay always makes the caller an admin, whatever [members] says. */
@Serializable
internal data class CreateGroupRequest(
    val members: List<WireMember>,
    val stateCiphertext: String,
    val permissions: WirePermissions,
    val inviteLinkApproval: Boolean? = null,
    /** MSGR-33.9-ANDROID / MSGR-33.2-SERVER: the group requires members to block screenshots; omitted when null. */
    val blockScreenshotters: Boolean? = null,
)

/** POST /groups reply. */
@Serializable
internal data class CreateGroupResponse(
    val id: String,
    val revision: Int,
)

/** GET /groups/{id} reply, for an active member. */
@Serializable
internal data class GroupResponse(
    val id: String,
    val revision: Int,
    val members: List<WireMember>,
    val permissions: WirePermissions,
    val stateCiphertext: String,
    val inviteLinkApproval: Boolean,
    /**
     * MSGR-33.9-ANDROID: a relay without MSGR-33.2-SERVER omits the field, which reads as not required — the group
     * lock simply never triggers against it.
     */
    val blockScreenshotters: Boolean = false,
)

/** PATCH /groups/{id} body: [revision] is the one this device last saw; [members] is the FULL replacement roster. */
@Serializable
internal data class PatchGroupRequest(
    val revision: Int,
    val members: List<WireMember>? = null,
    val permissions: WirePermissions? = null,
    val stateCiphertext: String? = null,
    val inviteLinkApproval: Boolean? = null,
    /** MSGR-33.9-ANDROID: an admin's change of the group's screenshot requirement; omitted when null. */
    val blockScreenshotters: Boolean? = null,
)

/** PATCH /groups/{id} reply (200), and the 409's carried current revision. */
@Serializable
internal data class RevisionResponse(
    val revision: Int,
)

/** POST /groups/{id}/invite-link reply. */
@Serializable
internal data class InviteLinkResponse(
    val linkId: String,
)

/** POST /groups/join/{linkId} reply: [role] is pending when the group has invite-link approval on. */
@Serializable
internal data class JoinGroupResponse(
    val id: String,
    val role: String,
    val revision: Int,
)

/** PUT /groups/{id}/messages body: the SAME sender-key ciphertext once per member device. */
@Serializable
internal data class GroupMessagesRequest(
    val timestamp: Long,
    val messages: List<GroupEnvelopeBody>,
)

/** One member device's copy of a group message. */
@Serializable
internal data class GroupEnvelopeBody(
    val destinationAci: String,
    val destinationDeviceId: Int,
    val destinationRegistrationId: Int,
    val type: String,
    val content: String,
)

/** A device named in a group 409 / 410. */
@Serializable
internal data class WireAddress(
    val aci: String,
    val deviceId: Int,
)

/** 409 reply to PUT /groups/{id}/messages, computed over the whole roster. */
@Serializable
internal data class GroupMismatchResponse(
    val missingDevices: List<WireAddress>,
    val extraDevices: List<WireAddress>,
)

/** 410 reply to PUT /groups/{id}/messages. */
@Serializable
internal data class GroupStaleResponse(
    val staleDevices: List<WireAddress>,
)

/** The groups JSON configuration: absent optionals are omitted, and error envelopes' extra keys are ignored. */
internal val GroupsJson: Json =
    Json {
        encodeDefaults = false
        ignoreUnknownKeys = true
    }

internal fun GroupMember.toWire(): WireMember = WireMember(aci, role.wire)

internal fun GroupPermissions.toWire(): WirePermissions = WirePermissions(
    addMembers = addMembers.wire,
    sendMessages = sendMessages.wire,
    editInfo = editInfo.wire,
    pinMessages = pinMessages.wire,
)

/** The members this build can read; a row with an unknown role is dropped rather than failing the whole reply. */
internal fun List<WireMember>.toMembers(): List<GroupMember> = mapNotNull { wire ->
    val role = GroupRole.fromWire(wire.role)
    role?.let { GroupMember(wire.aci.lowercase(), it) }
}

/** The permissions, or null when any level is outside the contract. */
internal fun WirePermissions.toPermissions(): GroupPermissions? {
    val levels = listOf(addMembers, sendMessages, editInfo, pinMessages).mapNotNull(PermissionLevel::fromWire)
    if (levels.size != GroupPermission.entries.size) return null
    val next = levels.iterator()
    return GroupPermissions(
        addMembers = next.next(),
        sendMessages = next.next(),
        editInfo = next.next(),
        pinMessages = next.next(),
    )
}
