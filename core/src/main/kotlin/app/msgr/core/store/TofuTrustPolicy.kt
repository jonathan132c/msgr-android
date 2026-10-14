package app.msgr.core.store

import org.signal.libsignal.protocol.state.IdentityKeyStore.Direction
import org.signal.libsignal.protocol.state.IdentityKeyStore.IdentityChange

/**
 * Trust-on-first-use for remote identity keys (MSGR-3.3-ANDROID), as one pure function so the in-memory store and
 * :app's SqlCipherProtocolStore cannot drift apart — both persist whatever [TofuDecision.write] says and answer
 * [TofuDecision.trusted].
 *
 * - An address never seen before is trusted and its key saved, already trusted.
 * - A key that differs from the saved one is refused for [Direction.SENDING] — nothing is encrypted to a key the
 *   user has not confirmed — but accepted for [Direction.RECEIVING] and FLAGGED: the offered key is stored as
 *   untrusted, so sending stays refused until the user confirms it through the store's confirmIdentity.
 * - The saved key itself is trusted for receiving always, and for sending only while it is not flagged.
 * - saveIdentity is NOT a confirmation: libsignal calls it itself after every successful decrypt. It keeps the flag
 *   of an unchanged key and saves a changed key flagged ([onSave]); only confirmIdentity clears a flag.
 *
 * Keys are compared as serialized bytes (libsignal's IdentityKey.serialize()), which is what both stores persist.
 *
 * Verified (MSGR-2.6-ANDROID) is a second, user-set flag on top of trust: the user compared safety numbers for THIS
 * key. It follows the key, never the address ([verifiedAfterWrite]):
 * - a rewrite of a row to a DIFFERENT key always clears it — the comparison was of the old key;
 * - confirming or re-saving the SAME key keeps it;
 * - a first-seen row for another device of the same account inherits it when it carries a key the user already
 *   verified (one identity key per account, so the comparison still holds);
 * - it can only be set for the key on record ([canVerify]): the key the screen computed the number from.
 */
object TofuTrustPolicy {
    /** Decides whether [offeredKey] is trusted for [direction], given what the store holds for that address. */
    fun decide(
        stored: StoredIdentity?,
        offeredKey: ByteArray,
        direction: Direction,
    ): TofuDecision = when {
        stored == null -> TofuDecision(trusted = true, write = TofuWrite.SaveTrusted)
        stored.identityKey.contentEquals(offeredKey) ->
            TofuDecision(trusted = direction == Direction.RECEIVING || stored.trusted, write = null)
        direction == Direction.SENDING -> TofuDecision(trusted = false, write = null)
        else -> TofuDecision(trusted = true, write = TofuWrite.SaveFlagged)
    }

    /**
     * What saveIdentity persists for [offeredKey] — libsignal's own call after a decrypt, never the user's
     * confirmation: a first-seen key is saved trusted, an unchanged key keeps its flag, and a changed key is saved
     * flagged and reported as [IdentityChange.REPLACED_EXISTING].
     */
    fun onSave(
        stored: StoredIdentity?,
        offeredKey: ByteArray,
    ): TofuSave = when {
        stored == null -> TofuSave(trusted = true, change = IdentityChange.NEW_OR_UNCHANGED)
        stored.identityKey.contentEquals(offeredKey) ->
            TofuSave(trusted = stored.trusted, change = IdentityChange.NEW_OR_UNCHANGED)
        else -> TofuSave(trusted = false, change = IdentityChange.REPLACED_EXISTING)
    }

    /**
     * The verified flag a row gets when [key] is written over [previous] (null on first sight): kept for the same
     * key, cleared for a changed one, and on first sight inherited from a [sibling] row of the same account (another
     * device) that holds the same key verified.
     */
    fun verifiedAfterWrite(
        previous: StoredIdentity?,
        siblings: Collection<StoredIdentity>,
        key: ByteArray,
    ): Boolean = when {
        previous == null -> siblings.any { it.verified && it.identityKey.contentEquals(key) }
        previous.identityKey.contentEquals(key) -> previous.verified
        else -> false
    }

    /** True when [key] is the key on record in [stored]: only then may the user mark it verified. */
    fun canVerify(
        stored: StoredIdentity?,
        key: ByteArray,
    ): Boolean = stored != null && stored.identityKey.contentEquals(key)
}

/** The row saveIdentity writes for the offered key, and the change it reports to libsignal. */
data class TofuSave(
    val trusted: Boolean,
    val change: IdentityChange,
)

/**
 * What a store holds for one address: the last key it saw, whether that key is trusted for sending, and whether the
 * user verified it by comparing safety numbers (MSGR-2.6-ANDROID).
 */
class StoredIdentity(
    val identityKey: ByteArray,
    val trusted: Boolean,
    val verified: Boolean = false,
) {
    /** Public keys only, but still printed by length: a log line has no use for key bytes. */
    override fun toString(): String {
        val bytes = identityKey.size
        return "StoredIdentity(keyBytes=$bytes, trusted=$trusted, verified=$verified)"
    }
}

/** The answer for one isTrustedIdentity call, plus the write (if any) the store must persist for it. */
data class TofuDecision(
    val trusted: Boolean,
    val write: TofuWrite?,
)

/** A write [TofuTrustPolicy] asks the store to make for the offered key. */
enum class TofuWrite {
    /** First sight: save the offered key as trusted. */
    SaveTrusted,

    /** Changed key accepted for receiving: save the offered key as NOT trusted for sending. */
    SaveFlagged,
}
