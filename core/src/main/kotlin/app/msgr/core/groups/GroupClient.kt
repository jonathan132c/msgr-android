package app.msgr.core.groups

import app.msgr.core.log.Logger
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.util.Base64

/**
 * The relay's group routes (MSGR-6.1-SERVER) as typed calls (MSGR-6.2-ANDROID), all device-authenticated:
 *
 * - [create] POST /groups; [fetch] GET /groups/{id};
 * - [patch] PATCH /groups/{id} carrying the revision this device last saw. A 409 carries the relay's current revision:
 *   it is adopted and the SAME change retried exactly once; a second 409 is [GroupFailure.RevisionConflict];
 * - [mintInviteLink] POST /groups/{id}/invite-link; [join] POST /groups/join/{linkId};
 * - [submit] PUT /groups/{id}/messages, whose 409/410 repair belongs to [GroupSender];
 * - [disband] DELETE /groups/{id} (MSGR-33.3-ANDROID).
 *
 * MSGR-33.13-ANDROID: a 404 from a route naming a group id ([fetch], [patch], [mintInviteLink], [submit], [disband])
 * means the relay no longer has that group — it was disbanded — so [onGroupGone] is told before the failure is
 * returned; :app and the test harness wire it to the [GroupWiper], which wipes the group when this device holds it.
 * [create] and [join] name no held group, so their 404 is only a failure (an invite link's 404 stays "expired").
 *
 * Blocking, like every :core client; ids and bodies never reach a log line.
 */
// detekt TooManyFunctions: one function per relay route plus the shared request/parse helpers.
// ReturnCount: each route reader refuses with an early typed failure.
@Suppress("TooManyFunctions", "ReturnCount")
class GroupClient(
    private val http: HttpTransport,
    private val logger: Logger? = null,
    /** MSGR-33.13-ANDROID: group [String] answered 404 on a group-id route (wired to the one group wipe). */
    private val onGroupGone: (groupId: String) -> Unit = {},
) {
    /** POST /groups with [members] (the caller is added as admin by the relay) and the sealed state. */
    fun create(
        members: List<GroupMember>,
        stateCiphertext: ByteArray,
        permissions: GroupPermissions,
        inviteLinkApproval: Boolean,
    ): GroupOutcome {
        if (stateCiphertext.size > GroupStateCipher.MAX_CIPHERTEXT_BYTES) return GroupFailure.StateTooLarge
        val body =
            CreateGroupRequest(
                members.map { it.toWire() },
                b64(stateCiphertext),
                permissions.toWire(),
                inviteLinkApproval.takeIf { it },
            )
        val response = execute(HttpMethod.POST, GROUPS, GroupsJson.encodeToString(body)) ?: return offline()
        if (!response.ok) return failure(response)
        val created = parse<CreateGroupResponse>(response) ?: return GroupFailure.InvalidResponse
        return GroupOutcome.Created(created.id.lowercase(), created.revision)
    }

    /** GET /groups/{[groupId]}: roster, permissions, revision and the sealed state, for an active member. */
    fun fetch(groupId: String): GroupOutcome {
        val response = execute(HttpMethod.GET, "$GROUPS/$groupId", null) ?: return offline()
        if (!response.ok) return failure(groupId, response)
        val group = parse<GroupResponse>(response) ?: return GroupFailure.InvalidResponse
        val permissions = group.permissions.toPermissions() ?: return GroupFailure.InvalidResponse
        val state = unb64(group.stateCiphertext) ?: return GroupFailure.InvalidResponse
        return GroupOutcome.Fetched(
            GroupSnapshot(
                group.id.lowercase(),
                group.revision,
                group.members.toMembers(),
                permissions,
                state,
                group.inviteLinkApproval,
                group.blockScreenshotters,
            ),
        )
    }

    /**
     * PATCH /groups/{[groupId]} with [change] at [revision]. On a 409 the reply's revision is adopted and the change is
     * sent again exactly once; a second 409 is [GroupFailure.RevisionConflict]. A 403 is [GroupFailure.NotAllowed].
     *
     * A full-roster change must not be replayed over a roster someone else just changed: with [rebase], a 409 asks it
     * for the change to send at the adopted revision instead (rebuilt from the relay's current view); a null answer
     * gives up with [GroupFailure.RevisionConflict] and sends nothing more. Without [rebase] the SAME change is
     * retried.
     */
    fun patch(
        groupId: String,
        revision: Int,
        change: GroupChange,
        rebase: ((current: Int) -> GroupChange?)? = null,
    ): GroupOutcome {
        if (change.tooLarge) return GroupFailure.StateTooLarge
        var current = revision
        var sending = change
        repeat(PATCH_ATTEMPTS) { attempt ->
            val body =
                PatchGroupRequest(
                    revision = current,
                    members = sending.members?.map { it.toWire() },
                    permissions = sending.permissions?.toWire(),
                    stateCiphertext = sending.stateCiphertext?.let(::b64),
                    inviteLinkApproval = sending.inviteLinkApproval,
                    blockScreenshotters = sending.blockScreenshotters,
                )
            val response =
                execute(HttpMethod.PATCH, "$GROUPS/$groupId", GroupsJson.encodeToString(body)) ?: return offline()
            if (response.ok) {
                val patched = parse<RevisionResponse>(response) ?: return GroupFailure.InvalidResponse
                return GroupOutcome.Patched(patched.revision)
            }
            if (response.status != HTTP_CONFLICT) return failure(groupId, response)
            logger?.warn(TAG, "group_revision_conflict")
            if (attempt == PATCH_ATTEMPTS - 1) return GroupFailure.RevisionConflict
            current = parse<RevisionResponse>(response)?.revision ?: return GroupFailure.InvalidResponse
            if (rebase != null) {
                sending = rebase(current) ?: return GroupFailure.RevisionConflict
                if (sending.tooLarge) return GroupFailure.StateTooLarge
            }
        }
        return GroupFailure.RevisionConflict
    }

    private val GroupChange.tooLarge: Boolean
        get() = (stateCiphertext?.size ?: 0) > GroupStateCipher.MAX_CIPHERTEXT_BYTES

    /** POST /groups/{[groupId]}/invite-link (admins only): a fresh link id, replacing any earlier one. */
    fun mintInviteLink(groupId: String): GroupOutcome {
        val response = execute(HttpMethod.POST, "$GROUPS/$groupId/invite-link", null) ?: return offline()
        if (!response.ok) return failure(groupId, response)
        val link = parse<InviteLinkResponse>(response) ?: return GroupFailure.InvalidResponse
        return GroupOutcome.InviteLink(link.linkId)
    }

    /**
     * POST /groups/join/{[linkId]}: on the roster, or pending when the group has invite-link approval on. A 409 is
     * [GroupFailure.GroupFull]; a 410 is [GroupFailure.InviteExpired] (MSGR-31.13-ANDROID).
     */
    fun join(linkId: String): GroupOutcome {
        val response = execute(HttpMethod.POST, "$GROUPS/join/$linkId", null) ?: return offline()
        if (response.status == HTTP_CONFLICT) return GroupFailure.GroupFull
        if (response.status == HTTP_GONE) {
            logger?.warn(TAG, "group_invite_expired")
            return GroupFailure.InviteExpired
        }
        if (!response.ok) return failure(response)
        val joined = parse<JoinGroupResponse>(response) ?: return GroupFailure.InvalidResponse
        val role = GroupRole.fromWire(joined.role) ?: return GroupFailure.InvalidResponse
        return GroupOutcome.Joined(joined.id.lowercase(), pending = role == GroupRole.Pending)
    }

    /**
     * DELETE /groups/{[groupId]} (MSGR-33.3-ANDROID, the disband contract; admins only): a 2xx (the relay answers 204)
     * is [GroupOutcome.Done]. A 403 (a member or pending caller) is [GroupFailure.NotAllowed]; a 404 (unknown id) is
     * [GroupFailure.NotFound] and, as on every route naming a group, reports the group gone first ([onGroupGone]).
     */
    fun disband(groupId: String): GroupOutcome {
        val response = execute(HttpMethod.DELETE, "$GROUPS/$groupId", null) ?: return offline()
        if (!response.ok) return failure(groupId, response)
        return GroupOutcome.Done
    }

    /**
     * PUT /groups/{[groupId]}/messages; the raw answer (null: no response), whose 409/410 [GroupSender] repairs. A 404
     * tells [onGroupGone] first (MSGR-33.13-ANDROID).
     */
    internal fun submit(
        groupId: String,
        body: GroupMessagesRequest,
    ): HttpResponse? = execute(HttpMethod.PUT, "$GROUPS/$groupId/messages", GroupsJson.encodeToString(body))
        ?.also { if (it.status == HTTP_NOT_FOUND) gone(groupId) }

    /** MSGR-33.13-ANDROID: group [groupId] answered 404 on one of its own routes: the relay no longer has it. */
    private fun gone(groupId: String) {
        logger?.warn(TAG, "group_gone")
        onGroupGone(groupId)
    }

    /** [failure] of a route naming [groupId]: a 404 also reports the group gone ([gone]). */
    private fun failure(
        groupId: String,
        response: HttpResponse,
    ): GroupFailure = failure(response).also { if (it == GroupFailure.NotFound) gone(groupId) }

    private fun execute(
        method: HttpMethod,
        path: String,
        body: String?,
    ): HttpResponse? = try {
        http.execute(HttpRequest(method, path, body, authenticated = true))
    } catch (_: IOException) {
        null
    }

    private fun offline(): GroupFailure = GroupFailure.NetworkUnavailable.also { logger?.warn(TAG, "group_offline") }

    private fun failure(response: HttpResponse): GroupFailure {
        logger?.warn(TAG, "group_request_refused")
        return when (response.status) {
            HTTP_FORBIDDEN -> GroupFailure.NotAllowed
            HTTP_NOT_FOUND -> GroupFailure.NotFound
            else -> GroupFailure.Rejected(response.status)
        }
    }

    private inline fun <reified T> parse(response: HttpResponse): T? = try {
        GroupsJson.decodeFromString<T>(response.body)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private val HttpResponse.ok: Boolean get() = status in HTTP_OK until HTTP_MULTIPLE_CHOICES

    private companion object {
        const val TAG = "msgr.groups"
        const val GROUPS = "/groups"

        /** The first PATCH plus exactly one retry at the revision a 409 carried. */
        const val PATCH_ATTEMPTS = 2
        const val HTTP_OK = 200
        const val HTTP_MULTIPLE_CHOICES = 300
        const val HTTP_FORBIDDEN = 403
        const val HTTP_NOT_FOUND = 404
        const val HTTP_CONFLICT = 409
        const val HTTP_GONE = 410

        fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

        fun unb64(text: String): ByteArray? = try {
            Base64.getDecoder().decode(text)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
