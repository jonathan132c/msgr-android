package app.msgr.core.store

/**
 * The per-account view of the identity store that safety numbers need (MSGR-2.6-ANDROID). libsignal's
 * IdentityKeyStore speaks per (account, device) address; the user verifies a PERSON, so every call here covers every
 * device row of [aci]. Implemented by [TofuInMemorySignalProtocolStore] and :app's SqlCipherProtocolStore, both
 * applying [TofuTrustPolicy]'s verified rules; a separate seam so MessageReceiver and the UI depend on these four
 * calls only.
 *
 * Keys are serialized libsignal IdentityKey bytes (IdentityKey.serialize()).
 */
interface IdentityVerificationStore {
    /** True when [aci] has at least one identity row and the user verified every one of them. */
    fun isVerified(aci: String): Boolean

    /**
     * Marks [aci] verified (or not). Turning it ON is refused, returning false and changing nothing, unless every
     * row of [aci] holds [identityKey] — the key the user actually compared ([TofuTrustPolicy.canVerify]); a key that
     * changed under the screen is never marked. Turning it ON also trusts the key for sending: the user just
     * compared it, which is a stronger confirmation than [acceptIdentity]. Turning it OFF always succeeds when [aci]
     * has a row and leaves trust alone. False when [aci] has no identity at all.
     */
    fun setVerified(
        aci: String,
        identityKey: ByteArray,
        verified: Boolean,
    ): Boolean

    /** True when a row of [aci] holds a changed key the user has not accepted: sending to [aci] is refused. */
    fun isFlagged(aci: String): Boolean

    /**
     * The user accepted [aci]'s new key ("Accept new safety number"), or the receiver accepted it for a contact that
     * was never verified: every flagged row of [aci] holding [identityKey] becomes trusted for sending. Refused,
     * returning false and changing nothing, when a flagged row holds any other key. Never sets verified.
     */
    fun acceptIdentity(
        aci: String,
        identityKey: ByteArray,
    ): Boolean
}
