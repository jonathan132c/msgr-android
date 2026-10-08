package app.msgr.core.store

import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.state.IdentityKeyStore.Direction
import org.signal.libsignal.protocol.state.IdentityKeyStore.IdentityChange
import org.signal.libsignal.protocol.state.impl.InMemorySignalProtocolStore

/**
 * libsignal's InMemorySignalProtocolStore with msgr's trust-on-first-use identity rules ([TofuTrustPolicy]) in
 * place of its plain "unknown or equal" check. Pure JVM, so the protocol-store contract and the TOFU rules are
 * unit-tested in :core; :app's SqlCipherProtocolStore applies the same policy over msgr.db.
 */
class TofuInMemorySignalProtocolStore(
    identityKeyPair: IdentityKeyPair,
    registrationId: Int,
) : InMemorySignalProtocolStore(identityKeyPair, registrationId) {
    private val identities = HashMap<SignalProtocolAddress, StoredIdentity>()

    @Synchronized
    override fun isTrustedIdentity(
        address: SignalProtocolAddress,
        identityKey: IdentityKey,
        direction: Direction,
    ): Boolean {
        val offered = identityKey.serialize()
        val decision = TofuTrustPolicy.decide(identities[address], offered, direction)
        when (decision.write) {
            TofuWrite.SaveTrusted -> identities[address] = StoredIdentity(offered, trusted = true)
            TofuWrite.SaveFlagged -> identities[address] = StoredIdentity(offered, trusted = false)
            null -> Unit
        }
        return decision.trusted
    }

    /**
     * libsignal's own call after a successful decrypt — NOT the user confirming the key ([TofuTrustPolicy.onSave]):
     * a flagged key stays flagged, and a changed key is saved flagged.
     */
    @Synchronized
    override fun saveIdentity(
        address: SignalProtocolAddress,
        identityKey: IdentityKey,
    ): IdentityChange {
        val offered = identityKey.serialize()
        val save = TofuTrustPolicy.onSave(identities[address], offered)
        identities[address] = StoredIdentity(offered, trusted = save.trusted)
        return save.change
    }

    /** The user confirmed [identityKey] for [address]: it becomes the address's identity, trusted for sending. */
    @Synchronized
    fun confirmIdentity(
        address: SignalProtocolAddress,
        identityKey: IdentityKey,
    ) {
        identities[address] = StoredIdentity(identityKey.serialize(), trusted = true)
    }

    @Synchronized
    override fun getIdentity(address: SignalProtocolAddress): IdentityKey? = identities[address]?.let {
        IdentityKey(it.identityKey)
    }

    /** True when the key on record for [address] arrived changed and has not been confirmed for sending. */
    @Synchronized
    fun isFlagged(address: SignalProtocolAddress): Boolean = identities[address]?.trusted == false

    /** Never prints key material. */
    override fun toString(): String = "TofuInMemorySignalProtocolStore(registrationId=$localRegistrationId)"
}
