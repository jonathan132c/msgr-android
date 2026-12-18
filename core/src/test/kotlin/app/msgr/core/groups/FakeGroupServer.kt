package app.msgr.core.groups

import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.IncomingEnvelope
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import java.util.Base64
import java.util.UUID

/**
 * MSGR-6.1-SERVER's group routes in memory, plugged into [FakeRelay] ([FakeRelay.extraRoutes]) so group calls land in
 * the same ordered call list as the 1:1 legs: POST /groups (caller always admin), GET /groups/{id} (active members
 * only), PATCH /groups/{id} (revision check → 409 with the current revision; permissions, approval and other members'
 * roles admins only; addMembers for additions; anyone may remove themselves), PUT /groups/{id}/messages (403 for a
 * non-member; 409/410 computed over every registered device of every active member but the sending device; accepted
 * envelopes delivered tagged with the group id), POST /groups/{id}/invite-link (admins), POST /groups/join/{linkId}
 * and DELETE /groups/{id} (MSGR-33.1-SERVER's disband: 204 for an admin, 403 for anyone else, 404 for an unknown id).
 */
// detekt ReturnCount / CyclomaticComplexMethod: route handlers refuse early, as the server's do.
@Suppress("ReturnCount", "CyclomaticComplexMethod")
class FakeGroupServer(
    private val relay: FakeRelay,
) {
    /** One group as the relay holds it. */
    internal class Group(
        val id: String,
        var revision: Int,
        val members: LinkedHashMap<String, GroupRole>,
        var permissions: WirePermissions,
        var state: ByteArray,
        var approval: Boolean,
    ) {
        /** The current invite link id, once an admin minted one. */
        var linkId: String? = null

        /** MSGR-33.2-SERVER's plaintext flag (default false): members must block screenshots. Admin-only to change. */
        var blockScreenshotters: Boolean = false
    }

    /** Every group, by id. */
    internal val groups = LinkedHashMap<String, Group>()

    private val scriptedPatches = ArrayDeque<() -> HttpResponse>()

    init {
        relay.extraRoutes = ::handle
    }

    /**
     * MSGR-33.1-SERVER's disband as the relay sees it (MSGR-33.13-ANDROID): the group, its roster and its invite link
     * are gone, so every group route answers 404 for [id] from now on.
     */
    fun disband(id: String) {
        groups.remove(id)
    }

    /** The next PATCH /groups/{id} calls answer [replies] in order, skipping every check. */
    fun scriptPatch(vararg replies: () -> HttpResponse) {
        scriptedPatches += replies
    }

    /** The stateCiphertext bytes every POST /groups carried, in order. */
    fun createdStates(): List<ByteArray> = relay.calls
        .filter { it.method == HttpMethod.POST && it.path == "/groups" }
        .map { GroupsJson.decodeFromString<CreateGroupRequest>(checkNotNull(it.request.jsonBody)).stateCiphertext }
        .map { Base64.getDecoder().decode(it) }

    /** Every PUT /groups/{id}/messages body, in order. */
    internal fun batches(groupId: String): List<GroupMessagesRequest> = relay.calls
        .filter { it.method == HttpMethod.PUT && it.path == "/groups/$groupId/messages" }
        .map { GroupsJson.decodeFromString<GroupMessagesRequest>(checkNotNull(it.request.jsonBody)) }

    private fun handle(
        caller: String,
        device: Int,
        request: HttpRequest,
    ): HttpResponse? {
        val parts = request.path.trim('/').split('/')
        if (parts.firstOrNull() != "groups") return null
        return when {
            request.method == HttpMethod.POST && parts.size == 1 -> create(caller, request)
            request.method == HttpMethod.POST && parts.size == 3 && parts[1] == "join" -> join(caller, parts[2])
            request.method == HttpMethod.GET && parts.size == 2 -> fetch(caller, parts[1])
            request.method == HttpMethod.PATCH && parts.size == 2 ->
                scriptedPatches.removeFirstOrNull()?.invoke() ?: patch(caller, parts[1], request)
            request.method == HttpMethod.PUT && parts.size == 3 && parts[2] == "messages" ->
                submit(caller, device, parts[1], request)
            request.method == HttpMethod.POST && parts.size == 3 && parts[2] == "invite-link" -> mint(caller, parts[1])
            request.method == HttpMethod.DELETE && parts.size == 2 -> delete(caller, parts[1])
            else -> NOT_FOUND
        }
    }

    private fun create(
        caller: String,
        request: HttpRequest,
    ): HttpResponse {
        val body = GroupsJson.decodeFromString<CreateGroupRequest>(checkNotNull(request.jsonBody))
        val members = LinkedHashMap<String, GroupRole>()
        body.members.forEach { members[it.aci] = checkNotNull(GroupRole.fromWire(it.role)) }
        members[caller] = GroupRole.Admin
        val id = UUID.randomUUID().toString()
        val state = Base64.getDecoder().decode(body.stateCiphertext)
        groups[id] = Group(id, 1, members, body.permissions, state, body.inviteLinkApproval ?: false)
        groups.getValue(id).blockScreenshotters = body.blockScreenshotters ?: false
        return ok(GroupsJson.encodeToString(CreateGroupResponse(id, 1)))
    }

    private fun fetch(
        caller: String,
        id: String,
    ): HttpResponse {
        val group = groups[id] ?: return NOT_FOUND
        if (group.members[caller]?.isActive != true) return FORBIDDEN
        val reply =
            GroupResponse(
                group.id,
                group.revision,
                group.members.map { (aci, role) -> WireMember(aci, role.wire) },
                group.permissions,
                Base64.getEncoder().encodeToString(group.state),
                group.approval,
                group.blockScreenshotters,
            )
        return ok(GroupsJson.encodeToString(reply))
    }

    private fun patch(
        caller: String,
        id: String,
        request: HttpRequest,
    ): HttpResponse {
        val group = groups[id] ?: return NOT_FOUND
        val role = group.members[caller]?.takeIf { it.isActive } ?: return FORBIDDEN
        val body = GroupsJson.decodeFromString<PatchGroupRequest>(checkNotNull(request.jsonBody))
        if (body.revision != group.revision) return conflict(group.revision)
        val admin = role == GroupRole.Admin
        val levels = checkNotNull(group.permissions.toPermissions())
        if ((body.permissions != null || body.inviteLinkApproval != null) && !admin) return FORBIDDEN
        // MSGR-33.2-SERVER: the screenshot flag is admin-only whatever editInfo says (403 for anyone else).
        if (body.blockScreenshotters != null && !admin) return FORBIDDEN
        if (body.stateCiphertext != null && !levels.allows(GroupPermission.EditInfo, role)) return FORBIDDEN
        body.members?.let { roster ->
            val next = roster.associate { it.aci to checkNotNull(GroupRole.fromWire(it.role)) }
            if (!admin && !rosterChangeAllowed(group, caller, next, levels, role)) return FORBIDDEN
            group.members.clear()
            group.members.putAll(next)
        }
        body.permissions?.let { group.permissions = it }
        body.stateCiphertext?.let { group.state = Base64.getDecoder().decode(it) }
        body.inviteLinkApproval?.let { group.approval = it }
        body.blockScreenshotters?.let { group.blockScreenshotters = it }
        group.revision += 1
        return ok("""{"revision":${group.revision}}""")
    }

    /** A non-admin may only remove itself, or (addMembers permitting) add new members. */
    private fun rosterChangeAllowed(
        group: Group,
        caller: String,
        next: Map<String, GroupRole>,
        levels: GroupPermissions,
        role: GroupRole,
    ): Boolean {
        val before = group.members
        val leaving = next == before.filterKeys { it != caller }
        val adding =
            before.all { (aci, r) -> next[aci] == r } &&
                next.filterKeys { it !in before }.values.all { it == GroupRole.Member } &&
                levels.allows(GroupPermission.AddMembers, role)
        return leaving || adding
    }

    private fun submit(
        caller: String,
        callerDevice: Int,
        id: String,
        request: HttpRequest,
    ): HttpResponse {
        val group = groups[id] ?: return NOT_FOUND
        if (group.members[caller]?.isActive != true) return FORBIDDEN
        val body = GroupsJson.decodeFromString<GroupMessagesRequest>(checkNotNull(request.jsonBody))
        val expected =
            group.members
                .filterValues { it.isActive }
                .keys
                .flatMap { aci -> relay.registrationIds(aci).keys.map { aci to it } }
                .filterNot { it == caller to callerDevice }
                .toSet()
        val addressed = body.messages.map { it.destinationAci to it.destinationDeviceId }.toSet()
        val missing = expected - addressed
        val extra = addressed - expected
        if (missing.isNotEmpty() || extra.isNotEmpty()) {
            return HttpResponse(
                409,
                """{"error":{"code":"MISMATCHED_DEVICES"},""" +
                    """"missingDevices":${list(missing)},"extraDevices":${list(extra)}}""",
            )
        }
        val stale =
            body.messages
                .filter { message ->
                    val current = relay.registrationIds(message.destinationAci)[message.destinationDeviceId]
                    current != message.destinationRegistrationId
                }
                .map { it.destinationAci to it.destinationDeviceId }
                .toSet()
        if (stale.isNotEmpty()) {
            return HttpResponse(410, """{"error":{"code":"STALE_DEVICES"},"staleDevices":${list(stale)}}""")
        }
        body.messages.forEach {
            relay.deliver(
                it.destinationAci,
                it.destinationDeviceId,
                IncomingEnvelope(
                    guid = UUID.randomUUID().toString(),
                    type = it.type,
                    sourceAci = caller,
                    sourceDeviceId = callerDevice,
                    timestamp = body.timestamp,
                    content = it.content,
                    groupId = id,
                ),
            )
        }
        return ok("{}")
    }

    private fun mint(
        caller: String,
        id: String,
    ): HttpResponse {
        val group = groups[id] ?: return NOT_FOUND
        if (group.members[caller] != GroupRole.Admin) return FORBIDDEN
        val linkId = UUID.randomUUID().toString().replace("-", "")
        group.linkId = linkId
        return ok("""{"linkId":"$linkId"}""")
    }

    /**
     * MSGR-33.1-SERVER's DELETE /groups/{id} (MSGR-33.3-ANDROID): an admin deletes the group, roster and invite link at
     * once (204); a member or pending caller gets 403, an unknown id 404.
     */
    private fun delete(
        caller: String,
        id: String,
    ): HttpResponse {
        val group = groups[id] ?: return NOT_FOUND
        if (group.members[caller] != GroupRole.Admin) return FORBIDDEN
        disband(id)
        return HttpResponse(204, "")
    }

    private fun join(
        caller: String,
        linkId: String,
    ): HttpResponse {
        val group = groups.values.firstOrNull { it.linkId == linkId } ?: return NOT_FOUND
        val role = group.members[caller] ?: (if (group.approval) GroupRole.Pending else GroupRole.Member)
        if (caller !in group.members) {
            group.members[caller] = role
            group.revision += 1
        }
        return ok("""{"id":"${group.id}","role":"${role.wire}","revision":${group.revision}}""")
    }

    private fun list(addresses: Set<Pair<String, Int>>): String {
        val items = addresses.map { (aci, deviceId) -> """{"aci":"$aci","deviceId":$deviceId}""" }
        return items.joinToString(",", "[", "]")
    }

    /** Reply builders shared with tests that script answers. */
    companion object {
        val NOT_FOUND = HttpResponse(404, """{"error":{"code":"NOT_FOUND"}}""")
        val FORBIDDEN = HttpResponse(403, """{"error":{"code":"FORBIDDEN"}}""")

        /** MSGR-6.1-SERVER's 409 for a stale revision, carrying the current one. */
        fun conflict(revision: Int): HttpResponse {
            val error = """{"code":"REVISION_MISMATCH","message":"m","requestId":"r"}"""
            return HttpResponse(409, """{"error":$error,"revision":$revision}""")
        }

        fun ok(body: String): HttpResponse = HttpResponse(200, body)
    }
}
