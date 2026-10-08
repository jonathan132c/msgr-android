package app.msgr.core.store

import app.msgr.core.keys.MsgrPreKeyStore
import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.InvalidKeyIdException
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.ecc.ECPublicKey
import org.signal.libsignal.protocol.state.IdentityKeyStore.Direction
import org.signal.libsignal.protocol.state.IdentityKeyStore.IdentityChange
import org.signal.libsignal.protocol.state.KyberPreKeyRecord
import org.signal.libsignal.protocol.state.impl.InMemorySignalProtocolStore

/**
 * libsignal's InMemorySignalProtocolStore with msgr's trust-on-first-use identity rules ([TofuTrustPolicy]) in
 * place of its plain "unknown or equal" check. Pure JVM, so the protocol-store contract and the TOFU rules are
 * unit-tested in :core; :app's SqlCipherProtocolStore applies the same policy over msgr.db.
 *
 * Also the in-memory [MsgrPreKeyStore] (MSGR-3.4-ANDROID): a key_meta map, and its own Kyber table because
 * libsignal's in-memory one never deletes a used one-time key — here, as in msgr.db, a one-time Kyber pre-key is
 * deleted by markKyberPreKeyUsed and a last-resort one is kept.
 */
// detekt TooManyFunctions: SignalProtocolStore is six libsignal interfaces in one, plus msgr's pre-key seam; libsignal
// needs a single object implementing all of them.
@Suppress("TooManyFunctions")
class TofuInMemorySignalProtocolStore(
    identityKeyPair: IdentityKeyPair,
    registrationId: Int,
) : InMemorySignalProtocolStore(identityKeyPair, registrationId),
    MsgrPreKeyStore {
    private val identities = HashMap<SignalProtocolAddress, StoredIdentity>()
    private val meta = HashMap<String, String>()

    /** Serialized Kyber records by id, and which of those ids are last-resort keys. */
    private val kyberPreKeys = sortedMapOf<Int, ByteArray>()
    private val lastResortKyberIds = HashSet<Int>()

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

    // --- key_meta ---

    @Synchronized
    override fun readMeta(name: String): String? = meta[name]

    @Synchronized
    override fun writeMeta(
        name: String,
        value: String,
    ) {
        meta[name] = value
    }

    @Synchronized
    override fun removeMeta(name: String) {
        meta.remove(name)
    }

    // --- Kyber pre-keys (replacing libsignal's in-memory table, which never deletes) ---

    @Synchronized
    override fun storeKyberPreKey(
        kyberPreKeyId: Int,
        record: KyberPreKeyRecord,
    ) {
        kyberPreKeys[kyberPreKeyId] = record.serialize()
        lastResortKyberIds.remove(kyberPreKeyId)
    }

    @Synchronized
    override fun storeLastResortKyberPreKey(
        kyberPreKeyId: Int,
        record: KyberPreKeyRecord,
    ) {
        kyberPreKeys[kyberPreKeyId] = record.serialize()
        lastResortKyberIds.add(kyberPreKeyId)
    }

    @Synchronized
    override fun removeKyberPreKey(kyberPreKeyId: Int) {
        kyberPreKeys.remove(kyberPreKeyId)
        lastResortKyberIds.remove(kyberPreKeyId)
    }

    @Synchronized
    override fun loadKyberPreKey(kyberPreKeyId: Int): KyberPreKeyRecord = KyberPreKeyRecord(
        kyberPreKeys[kyberPreKeyId] ?: throw InvalidKeyIdException("no Kyber pre-key with id $kyberPreKeyId"),
    )

    @Synchronized
    override fun loadKyberPreKeys(): List<KyberPreKeyRecord> = kyberPreKeys.values.map(::KyberPreKeyRecord)

    @Synchronized
    override fun containsKyberPreKey(kyberPreKeyId: Int): Boolean = kyberPreKeys.containsKey(kyberPreKeyId)

    /** A one-time Kyber pre-key is deleted on use, so it can never be used twice; a last-resort key is kept. */
    @Synchronized
    override fun markKyberPreKeyUsed(
        kyberPreKeyId: Int,
        signedPreKeyId: Int,
        baseKey: ECPublicKey,
    ) {
        if (kyberPreKeyId !in lastResortKyberIds) kyberPreKeys.remove(kyberPreKeyId)
    }

    /** Never prints key material. */
    override fun toString(): String = "TofuInMemorySignalProtocolStore(registrationId=$localRegistrationId)"
}
