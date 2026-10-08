package app.msgr.core.store

import org.signal.libsignal.protocol.state.IdentityKeyStore.Direction

/**
 * Trust-on-first-use for remote identity keys (MSGR-3.3-ANDROID), as one pure function so the in-memory store and
 * :app's SqlCipherProtocolStore cannot drift apart — both persist whatever [TofuDecision.write] says and answer
 * [TofuDecision.trusted].
 *
 * - An address never seen before is trusted and its key saved, already trusted.
 * - A key that differs from the saved one is refused for [Direction.SENDING] — nothing is encrypted to a key the
 *   user has not confirmed — but accepted for [Direction.RECEIVING] and FLAGGED: the offered key is stored as
 *   untrusted, so sending stays refused until the user confirms and saveIdentity records it as trusted.
 * - The saved key itself is trusted for receiving always, and for sending only while it is not flagged.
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
}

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
