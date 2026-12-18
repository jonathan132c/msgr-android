package app.msgr.core.groups

import app.msgr.core.messaging.SendFailure

/**
 * What a group operation did (MSGR-6.2-ANDROID): a value, never an exception, carrying no name, key or content. The
 * successes carry what the caller needs next; every way it can fail is a [GroupFailure].
 */
sealed interface GroupOutcome {
    /** POST /groups made group [groupId], at [revision]. */
    data class Created(
        val groupId: String,
        val revision: Int,
    ) : GroupOutcome

    /** PATCH /groups/{id} went through; the group is now at [revision]. */
    data class Patched(
        val revision: Int,
    ) : GroupOutcome

    /** GET /groups/{id}: the relay's view of the group. */
    data class Fetched(
        val snapshot: GroupSnapshot,
    ) : GroupOutcome

    /** POST /groups/{id}/invite-link minted [linkId] (it replaces any earlier link). */
    data class InviteLink(
        val linkId: String,
    ) : GroupOutcome

    /** POST /groups/join/{linkId}: on the roster of [groupId], or [pending] an admin's approval. */
    data class Joined(
        val groupId: String,
        val pending: Boolean,
    ) : GroupOutcome

    /** A message or a local change went through. */
    data object Done : GroupOutcome
}

/** Why a group operation did not go through. */
sealed interface GroupFailure : GroupOutcome {
    /** PATCH answered 409 twice: the reply's revision was adopted and the change retried once, and it moved again. */
    data object RevisionConflict : GroupFailure

    /**
     * Refused before any request: this device's role does not satisfy the permission, or it is still waiting for
     * approval — or the relay answered a change 403.
     */
    data object NotAllowed : GroupFailure

    /** The relay answered a group send 403: this account is not a member (removed, or it left). */
    data object Left : GroupFailure

    /** No such group (or invite link) on the relay, or none on this device. */
    data object NotFound : GroupFailure

    /** The group already holds the relay's 1,000-member cap (a link join's 409). */
    data object GroupFull : GroupFailure

    /**
     * The invite link was reset or turned off: the join lookup (POST /groups/join/{linkId}) answered 410
     * (MSGR-31.13-ANDROID; iOS's `GroupFailure.inviteExpired`). Kept apart from [Rejected] so the preview can say so.
     */
    data object InviteExpired : GroupFailure

    /** The encrypted state is over [GroupStateCipher.MAX_CIPHERTEXT_BYTES]; refused before any request. */
    data object StateTooLarge : GroupFailure

    /** No HTTP response arrived (offline, DNS, TLS). */
    data object NetworkUnavailable : GroupFailure

    /** The relay refused with [status] (including a second 409/410 on a group send). */
    data class Rejected(
        val status: Int,
    ) : GroupFailure

    /** A reply outside the wire contract, or a key libsignal rejected. */
    data object InvalidResponse : GroupFailure

    /** A 1:1 leg (the group key or a sender-key distribution) to a member failed with [failure]. */
    data class Undelivered(
        val failure: SendFailure,
    ) : GroupFailure
}

/** The relay's view of a group (GET /groups/{id}); [stateCiphertext] opens only under the group key. */
data class GroupSnapshot(
    val id: String,
    val revision: Int,
    val members: List<GroupMember>,
    val permissions: GroupPermissions,
    val stateCiphertext: ByteArray,
    val inviteLinkApproval: Boolean,
    /** MSGR-33.9-ANDROID: required, so a caller cannot silently leave the lock flag out. */
    val blockScreenshotters: Boolean,
) {
    override fun equals(other: Any?): Boolean = other is GroupSnapshot &&
        id == other.id &&
        revision == other.revision &&
        members == other.members &&
        permissions == other.permissions &&
        stateCiphertext.contentEquals(other.stateCiphertext) &&
        inviteLinkApproval == other.inviteLinkApproval &&
        blockScreenshotters == other.blockScreenshotters

    override fun hashCode(): Int = id.hashCode() * HASH + revision

    override fun toString(): String = "GroupSnapshot(id=$id, revision=$revision)"

    private companion object {
        const val HASH = 31
    }
}

/**
 * One PATCH /groups/{id}: each non-null field replaces the group's current value. [members] is the FULL roster (the
 * relay replaces it whole); [stateCiphertext] is already sealed under the group key.
 */
data class GroupChange(
    val members: List<GroupMember>? = null,
    val permissions: GroupPermissions? = null,
    val stateCiphertext: ByteArray? = null,
    val inviteLinkApproval: Boolean? = null,
    val blockScreenshotters: Boolean? = null,
) {
    override fun equals(other: Any?): Boolean = other is GroupChange &&
        members == other.members &&
        permissions == other.permissions &&
        sameBytes(stateCiphertext, other.stateCiphertext) &&
        inviteLinkApproval == other.inviteLinkApproval &&
        blockScreenshotters == other.blockScreenshotters

    override fun hashCode(): Int = (members?.hashCode() ?: 0) * HASH + (permissions?.hashCode() ?: 0)

    private fun sameBytes(
        a: ByteArray?,
        b: ByteArray?,
    ): Boolean = if (a == null || b == null) a == b else a.contentEquals(b)

    override fun toString(): String = "GroupChange(members=${members?.size}, state=${stateCiphertext != null})"

    private companion object {
        const val HASH = 31
    }
}
