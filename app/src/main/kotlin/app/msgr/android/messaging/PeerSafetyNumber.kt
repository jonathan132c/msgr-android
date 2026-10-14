package app.msgr.android.messaging

import app.msgr.core.safety.SafetyNumber

/**
 * A flagged key change of a peer (MSGR-11.23-ANDROID): [key] is the serialized primary-device key on record when the
 * flag was read — what "Accept new safety number" names — or null when that row has no key.
 */
class PeerKeyChange(
    val key: ByteArray?,
) {
    /** Never prints the key. */
    override fun toString(): String = "PeerKeyChange"
}

/**
 * What the safety-number screen shows for one peer: the [number], the peer's serialized identity key it was computed
 * from (what "Mark as verified" and "Accept" must name, so a key that changed meanwhile is refused), and whether
 * that key is [verified].
 */
class PeerSafetyNumber(
    val number: SafetyNumber,
    val peerKey: ByteArray,
    val verified: Boolean,
) {
    /** Never prints the digits or the key. */
    override fun toString(): String = "PeerSafetyNumber(verified=$verified)"
}
