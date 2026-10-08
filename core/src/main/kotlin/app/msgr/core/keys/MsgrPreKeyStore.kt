package app.msgr.core.keys

import org.signal.libsignal.protocol.state.KyberPreKeyRecord
import org.signal.libsignal.protocol.state.SignalProtocolStore

/**
 * A libsignal [SignalProtocolStore] plus what [PreKeyManager] needs that libsignal's interfaces do not offer
 * (MSGR-3.4-ANDROID): the key_meta name/value table (id counters, refresh/rotation bookkeeping), a last-resort
 * Kyber pre-key that a pre-key message never deletes, and deleting a Kyber pre-key the server refused. Declared in
 * :core so the manager stays pure JVM; both the in-memory store and :app's SqlCipherProtocolStore implement it,
 * held together by the shared contract.
 *
 * Every implementation must also delete a ONE-TIME Kyber pre-key in markKyberPreKeyUsed (after a successful
 * decrypt) and keep a last-resort one — libsignal's own in-memory store only records the use.
 */
interface MsgrPreKeyStore : SignalProtocolStore {
    /** The key_meta value [name], or null when it was never written. */
    fun readMeta(name: String): String?

    /** Writes key_meta [name] = [value], replacing any previous value. Numbers are written as decimal strings. */
    fun writeMeta(
        name: String,
        value: String,
    )

    /** Deletes key_meta [name]; a no-op when it is absent. */
    fun removeMeta(name: String)

    /**
     * Stores [record] as a LAST-RESORT Kyber pre-key: served by the server whenever the one-time Kyber pool is
     * empty, so markKyberPreKeyUsed must never delete it.
     */
    fun storeLastResortKyberPreKey(
        kyberPreKeyId: Int,
        record: KyberPreKeyRecord,
    )

    /**
     * Deletes Kyber pre-key [kyberPreKeyId] whether one-time or last-resort; a no-op when it is absent. Only for a
     * key the server definitively refused (PreKeyManager discards a rejected batch) — never for a published key.
     */
    fun removeKyberPreKey(kyberPreKeyId: Int)
}
