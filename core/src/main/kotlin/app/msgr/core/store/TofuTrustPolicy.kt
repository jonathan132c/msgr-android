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
}

/** The row saveIdentity writes for the offered key, and the change it reports to libsignal. */
data class TofuSave(
    val trusted: Boolean,
    val change: IdentityChange,
)

/** What a store holds for one address: the last key it saw and whether that key is trusted for sending. */
class StoredIdentity(
    val identityKey: ByteArray,
    val trusted: Boolean,
) {
    /** Public keys only, but still printed by length: a log line has no use for key bytes. */
    override fun toString(): String = "StoredIdentity(keyBytes=${identityKey.size}, trusted=$trusted)"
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
