package app.msgr.android.db

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import app.msgr.core.keys.MsgrPreKeyStore
import app.msgr.core.store.IdentityVerificationStore
import app.msgr.core.store.StoredIdentity
import app.msgr.core.store.TofuTrustPolicy
import app.msgr.core.store.TofuWrite
import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.InvalidKeyIdException
import org.signal.libsignal.protocol.NoSessionException
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.ecc.ECPublicKey
import org.signal.libsignal.protocol.groups.state.SenderKeyRecord
import org.signal.libsignal.protocol.state.IdentityKeyStore.Direction
import org.signal.libsignal.protocol.state.IdentityKeyStore.IdentityChange
import org.signal.libsignal.protocol.state.KyberPreKeyRecord
import org.signal.libsignal.protocol.state.PreKeyRecord
import org.signal.libsignal.protocol.state.SessionRecord
import org.signal.libsignal.protocol.state.SignedPreKeyRecord
import java.util.Base64
import java.util.UUID

/**
 * Every libsignal store — identities, sessions, one-time/signed/Kyber pre-keys and sender keys — over the seven
 * tables of msgr.db (MSGR-3.3-ANDROID), an SQLCipher database, so protocol state survives restarts and never
 * touches disk in plaintext. The identity key pair and registration id are read from key_meta, where MsgrDb moved
 * them from the device-credential preferences on first open. It is also :core's [MsgrPreKeyStore] (MSGR-3.4-ANDROID):
 * PreKeyManager's counters and rotation bookkeeping live in key_meta, and the last-resort Kyber pre-key is the
 * kyber_prekeys row with last_resort = 1 — columns Migration 0001 already created.
 *
 * Remote identities follow :core's [TofuTrustPolicy], the same policy the in-memory store uses — including the
 * verified flag of migration 0006 (MSGR-2.6-ANDROID, [IdentityVerificationStore]): every new-or-changed-key write goes
 * through writeIdentity, which sets verified by [TofuTrustPolicy.verifiedAfterWrite]. Production code
 * reaches this store only through [MsgrDb.withStore], i.e. on the single-writer dispatcher. No method logs: a
 * record or key has no path to the Logger (whose API takes event names only).
 */
// detekt TooManyFunctions: SignalProtocolStore is six libsignal interfaces in one; splitting this class would only
// spread one table-per-interface store across files while libsignal still needs a single object implementing all six.
@Suppress("TooManyFunctions")
class SqlCipherProtocolStore(
    private val db: SupportSQLiteDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
) : MsgrPreKeyStore,
    IdentityVerificationStore {
    private val seededIdentity: IdentityKeyPair by lazy {
        IdentityKeyPair(Base64.getDecoder().decode(requireMeta(META_IDENTITY_KEY_PAIR)))
    }
    private val seededRegistrationId: Int by lazy { requireMeta(META_REGISTRATION_ID).toInt() }

    // --- IdentityKeyStore ---

    override fun getIdentityKeyPair(): IdentityKeyPair = seededIdentity

    override fun getLocalRegistrationId(): Int = seededRegistrationId

    /**
     * libsignal's own call after a successful decrypt — NOT the user confirming the key ([TofuTrustPolicy.onSave]):
     * a flagged key stays flagged, and a changed key is saved flagged.
     */
    override fun saveIdentity(
        address: SignalProtocolAddress,
        identityKey: IdentityKey,
    ): IdentityChange = transaction {
        val offered = identityKey.serialize()
        val previous = storedIdentity(address)
        val save = TofuTrustPolicy.onSave(previous, offered)
        // The normal case after every decrypt: the key is unchanged, so the trusted flag cannot differ and
        // the row would be rewritten identically. Skip the write (and its secure_delete page churn).
        if (previous != null && previous.identityKey.contentEquals(offered)) return@transaction save.change
        writeIdentity(address, offered, trusted = save.trusted) // first sight or changed key: new first_seen_at
        save.change
    }

    /** The user confirmed [identityKey] for [address]: it becomes the address's identity, trusted for sending. */
    fun confirmIdentity(
        address: SignalProtocolAddress,
        identityKey: IdentityKey,
    ): Unit = transaction {
        val offered = identityKey.serialize()
        val previous = storedIdentity(address)
        when {
            previous == null || !previous.identityKey.contentEquals(offered) ->
                writeIdentity(address, offered, trusted = true)
            // Same key, flagged: clear the flag in place, keeping first_seen_at.
            !previous.trusted ->
                db.execSQL(
                    "UPDATE identities SET trusted = 1 WHERE address = ? AND device_id = ?",
                    arrayOf<Any?>(address.name, address.deviceId),
                )
            else -> Unit // already trusted: nothing to write
        }
    }

    override fun isTrustedIdentity(
        address: SignalProtocolAddress,
        identityKey: IdentityKey,
        direction: Direction,
    ): Boolean = transaction {
        val offered = identityKey.serialize()
        val decision = TofuTrustPolicy.decide(storedIdentity(address), offered, direction)
        when (decision.write) {
            TofuWrite.SaveTrusted -> writeIdentity(address, offered, trusted = true)
            TofuWrite.SaveFlagged -> writeIdentity(address, offered, trusted = false)
            null -> Unit
        }
        decision.trusted
    }

    override fun getIdentity(address: SignalProtocolAddress): IdentityKey? {
        val stored = storedIdentity(address) ?: return null
        return IdentityKey(stored.identityKey)
    }

    /** True when the key on record for [address] arrived changed and the user has not confirmed it for sending. */
    fun isFlagged(address: SignalProtocolAddress): Boolean = storedIdentity(address)?.trusted == false

    // --- IdentityVerificationStore (MSGR-2.6-ANDROID): per account, over every device row ---

    override fun isVerified(aci: String): Boolean = rowsOf(aci).let { rows ->
        rows.isNotEmpty() && rows.values.all { it.verified }
    }

    override fun setVerified(
        aci: String,
        identityKey: ByteArray,
        verified: Boolean,
    ): Boolean = transaction {
        val rows = rowsOf(aci)
        val allowed = rows.isNotEmpty() && (!verified || rows.values.all { TofuTrustPolicy.canVerify(it, identityKey) })
        if (allowed) {
            // Verifying the key on record also trusts it (the user compared it); un-verifying leaves trust alone.
            val sql =
                if (verified) {
                    "UPDATE identities SET verified = 1, trusted = 1 WHERE address = ?"
                } else {
                    "UPDATE identities SET verified = 0 WHERE address = ?"
                }
            db.execSQL(sql, arrayOf<Any?>(aci))
        }
        allowed
    }

    override fun isFlagged(aci: String): Boolean = rowsOf(aci).values.any { !it.trusted }

    override fun acceptIdentity(
        aci: String,
        identityKey: ByteArray,
    ): Boolean = transaction {
        val flagged = rowsOf(aci).filterValues { !it.trusted }
        val matches = flagged.values.all { it.identityKey.contentEquals(identityKey) }
        if (matches && flagged.isNotEmpty()) {
            db.execSQL("UPDATE identities SET trusted = 1 WHERE address = ? AND trusted = 0", arrayOf<Any?>(aci))
        }
        matches
    }

    // --- SessionStore ---

    override fun loadSession(address: SignalProtocolAddress): SessionRecord? = db
        .query(
            "SELECT record FROM sessions WHERE address = ? AND device_id = ?",
            arrayOf<Any?>(address.name, address.deviceId),
        ).use { if (it.moveToFirst()) SessionRecord(it.getBlob(0)) else null }

    override fun loadExistingSessions(addresses: List<SignalProtocolAddress>): List<SessionRecord> {
        val records =
            addresses.map { address ->
                loadSession(address) ?: throw NoSessionException("no session for $address")
            }
        return records
    }

    override fun getSubDeviceSessions(name: String): List<Int> = db
        .query(
            "SELECT device_id FROM sessions WHERE address = ? AND device_id != ?",
            arrayOf<Any?>(name, PRIMARY_DEVICE_ID),
        ).use { cursor -> cursor.map { it.getInt(0) } }

    override fun storeSession(
        address: SignalProtocolAddress,
        record: SessionRecord,
    ) {
        db.execSQL(
            "INSERT OR REPLACE INTO sessions (address, device_id, record) VALUES (?, ?, ?)",
            arrayOf<Any?>(address.name, address.deviceId, record.serialize()),
        )
    }

    override fun containsSession(address: SignalProtocolAddress): Boolean {
        val sql = "SELECT 1 FROM sessions WHERE address = ? AND device_id = ?"
        return exists(sql, address.name, address.deviceId)
    }

    override fun deleteSession(address: SignalProtocolAddress) {
        db.execSQL(
            "DELETE FROM sessions WHERE address = ? AND device_id = ?",
            arrayOf<Any?>(address.name, address.deviceId),
        )
    }

    override fun deleteAllSessions(name: String) {
        db.execSQL("DELETE FROM sessions WHERE address = ?", arrayOf<Any?>(name))
    }

    // --- PreKeyStore ---

    override fun loadPreKey(preKeyId: Int): PreKeyRecord {
        val record = blob("SELECT record FROM prekeys WHERE key_id = ?", preKeyId) ?: missing("pre-key", preKeyId)
        return PreKeyRecord(record)
    }

    override fun storePreKey(
        preKeyId: Int,
        record: PreKeyRecord,
    ) {
        db.execSQL(
            "INSERT OR REPLACE INTO prekeys (key_id, record) VALUES (?, ?)",
            arrayOf<Any?>(preKeyId, record.serialize()),
        )
    }

    override fun containsPreKey(preKeyId: Int): Boolean = exists("SELECT 1 FROM prekeys WHERE key_id = ?", preKeyId)

    override fun removePreKey(preKeyId: Int) {
        db.execSQL("DELETE FROM prekeys WHERE key_id = ?", arrayOf<Any?>(preKeyId))
    }

    // --- SignedPreKeyStore ---

    override fun loadSignedPreKey(signedPreKeyId: Int): SignedPreKeyRecord = SignedPreKeyRecord(
        blob("SELECT record FROM signed_prekeys WHERE key_id = ?", signedPreKeyId)
            ?: missing("signed pre-key", signedPreKeyId),
    )

    override fun loadSignedPreKeys(): List<SignedPreKeyRecord> = db
        .query("SELECT record FROM signed_prekeys ORDER BY key_id")
        .use { cursor -> cursor.map { SignedPreKeyRecord(it.getBlob(0)) } }

    override fun storeSignedPreKey(
        signedPreKeyId: Int,
        record: SignedPreKeyRecord,
    ) {
        db.execSQL(
            "INSERT OR REPLACE INTO signed_prekeys (key_id, record, created_at) VALUES (?, ?, ?)",
            arrayOf<Any?>(signedPreKeyId, record.serialize(), record.timestamp),
        )
    }

    override fun containsSignedPreKey(signedPreKeyId: Int): Boolean {
        val sql = "SELECT 1 FROM signed_prekeys WHERE key_id = ?"
        return exists(sql, signedPreKeyId)
    }

    override fun removeSignedPreKey(signedPreKeyId: Int) {
        db.execSQL("DELETE FROM signed_prekeys WHERE key_id = ?", arrayOf<Any?>(signedPreKeyId))
    }

    // --- KyberPreKeyStore ---

    override fun loadKyberPreKey(kyberPreKeyId: Int): KyberPreKeyRecord = KyberPreKeyRecord(
        blob("SELECT record FROM kyber_prekeys WHERE key_id = ?", kyberPreKeyId)
            ?: missing("Kyber pre-key", kyberPreKeyId),
    )

    override fun loadKyberPreKeys(): List<KyberPreKeyRecord> = db
        .query("SELECT record FROM kyber_prekeys ORDER BY key_id")
        .use { cursor -> cursor.map { KyberPreKeyRecord(it.getBlob(0)) } }

    /** Stores a ONE-TIME Kyber pre-key (last_resort = 0); it is deleted when a pre-key message consumes it. */
    override fun storeKyberPreKey(
        kyberPreKeyId: Int,
        record: KyberPreKeyRecord,
    ) {
        db.execSQL(
            "INSERT OR REPLACE INTO kyber_prekeys (key_id, record, last_resort, used_at) VALUES (?, ?, 0, NULL)",
            arrayOf<Any?>(kyberPreKeyId, record.serialize()),
        )
    }

    override fun containsKyberPreKey(kyberPreKeyId: Int): Boolean {
        val sql = "SELECT 1 FROM kyber_prekeys WHERE key_id = ?"
        return exists(sql, kyberPreKeyId)
    }

    /** Stores the LAST-RESORT Kyber pre-key (last_resort = 1): markKyberPreKeyUsed only stamps its used_at. */
    override fun storeLastResortKyberPreKey(
        kyberPreKeyId: Int,
        record: KyberPreKeyRecord,
    ) {
        db.execSQL(
            "INSERT OR REPLACE INTO kyber_prekeys (key_id, record, last_resort, used_at) VALUES (?, ?, 1, NULL)",
            arrayOf<Any?>(kyberPreKeyId, record.serialize()),
        )
    }

    /** Deletes a Kyber pre-key of either kind: only for a key the server refused, never a published one. */
    override fun removeKyberPreKey(kyberPreKeyId: Int) {
        db.execSQL("DELETE FROM kyber_prekeys WHERE key_id = ?", arrayOf<Any?>(kyberPreKeyId))
    }

    /** A one-time Kyber pre-key is deleted on use, so it can never be used twice; a last-resort key is kept. */
    override fun markKyberPreKeyUsed(
        kyberPreKeyId: Int,
        signedPreKeyId: Int,
        baseKey: ECPublicKey,
    ) {
        transaction {
            db.execSQL("DELETE FROM kyber_prekeys WHERE key_id = ? AND last_resort = 0", arrayOf<Any?>(kyberPreKeyId))
            db.execSQL(
                "UPDATE kyber_prekeys SET used_at = ? WHERE key_id = ? AND last_resort = 1",
                arrayOf<Any?>(clock(), kyberPreKeyId),
            )
        }
    }

    // --- key_meta (MsgrPreKeyStore) ---

    override fun readMeta(name: String): String? = readMeta(db, name)

    override fun writeMeta(
        name: String,
        value: String,
    ) {
        db.execSQL(INSERT_META, arrayOf<Any?>(name, value))
    }

    override fun removeMeta(name: String) {
        db.execSQL("DELETE FROM key_meta WHERE name = ?", arrayOf<Any?>(name))
    }

    // --- SenderKeyStore ---

    override fun storeSenderKey(
        sender: SignalProtocolAddress,
        distributionId: UUID,
        record: SenderKeyRecord,
    ) {
        db.execSQL(
            "INSERT OR REPLACE INTO sender_keys (address, device_id, distribution_id, record) VALUES (?, ?, ?, ?)",
            arrayOf<Any?>(sender.name, sender.deviceId, distributionId.toString(), record.serialize()),
        )
    }

    override fun loadSenderKey(
        sender: SignalProtocolAddress,
        distributionId: UUID,
    ): SenderKeyRecord? = db
        .query(
            "SELECT record FROM sender_keys WHERE address = ? AND device_id = ? AND distribution_id = ?",
            arrayOf<Any?>(sender.name, sender.deviceId, distributionId.toString()),
        ).use { if (it.moveToFirst()) SenderKeyRecord(it.getBlob(0)) else null }

    /** Never prints key material. */
    override fun toString(): String = "SqlCipherProtocolStore"

    // --- helpers ---

    private fun storedIdentity(address: SignalProtocolAddress): StoredIdentity? = db
        .query(
            "SELECT identity_key, trusted, verified FROM identities WHERE address = ? AND device_id = ?",
            arrayOf<Any?>(address.name, address.deviceId),
        ).use { if (it.moveToFirst()) it.toStoredIdentity() else null }

    /** Every device row of [aci], by device id. */
    private fun rowsOf(aci: String): Map<Int, StoredIdentity> = db
        .query(
            "SELECT identity_key, trusted, verified, device_id FROM identities WHERE address = ?",
            arrayOf<Any?>(aci),
        )
        .use { cursor -> cursor.map { it.getInt(DEVICE_COLUMN) to it.toStoredIdentity() }.toMap() }

    private fun Cursor.toStoredIdentity(): StoredIdentity {
        val trusted = getInt(1) != 0
        return StoredIdentity(getBlob(0), trusted = trusted, verified = getInt(2) != 0)
    }

    private fun writeIdentity(
        address: SignalProtocolAddress,
        identityKey: ByteArray,
        trusted: Boolean,
    ) {
        // Only called for a new or changed key: first_seen_at is when THIS key was first seen for the address, and
        // verified follows the key (cleared for a changed one, inherited from a sibling device with the same key).
        val siblings = rowsOf(address.name).filterKeys { it != address.deviceId }.values
        val verified = TofuTrustPolicy.verifiedAfterWrite(storedIdentity(address), siblings, identityKey)
        db.execSQL(
            "INSERT OR REPLACE INTO identities (address, device_id, identity_key, trusted, first_seen_at, verified) " +
                "VALUES (?, ?, ?, ?, ?, ?)",
            arrayOf<Any?>(
                address.name,
                address.deviceId,
                identityKey,
                if (trusted) 1 else 0,
                clock(),
                if (verified) 1 else 0,
            ),
        )
    }

    private fun requireMeta(name: String): String = checkNotNull(readMeta(db, name)) {
        "key_meta has no $name: the identity was never moved into msgr.db"
    }

    private fun blob(
        sql: String,
        id: Int,
    ): ByteArray? = db.query(sql, arrayOf<Any?>(id)).use { if (it.moveToFirst()) it.getBlob(0) else null }

    private fun exists(
        sql: String,
        vararg args: Any?,
    ): Boolean = db.query(sql, arrayOf(*args)).use { it.moveToFirst() }

    private fun missing(
        kind: String,
        id: Int,
    ): Nothing = throw InvalidKeyIdException("no $kind with id $id")

    private fun <T> transaction(block: () -> T): T {
        db.beginTransaction()
        try {
            return block().also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
    }

    private inline fun <T> Cursor.map(row: (Cursor) -> T): List<T> {
        val out = ArrayList<T>(count)
        while (moveToNext()) out += row(this)
        return out
    }

    /** key_meta names and access, shared with MsgrDb's identity move. */
    companion object {
        /** key_meta name of the base64 serialized IdentityKeyPair. */
        const val META_IDENTITY_KEY_PAIR = "identity_key_pair"

        /** key_meta name of the decimal registration id. */
        const val META_REGISTRATION_ID = "registration_id"

        private const val PRIMARY_DEVICE_ID = 1

        /** device_id's position in [rowsOf]'s SELECT list. */
        private const val DEVICE_COLUMN = 3
        private const val INSERT_META = "INSERT OR REPLACE INTO key_meta (name, value) VALUES (?, ?)"

        /** Writes this device's identity into key_meta (verbatim bytes, base64): what the store is seeded with. */
        fun seedIdentity(
            db: SupportSQLiteDatabase,
            identityKeyPair: ByteArray,
            registrationId: Int,
        ) {
            val encoded = Base64.getEncoder().encodeToString(identityKeyPair)
            db.execSQL(INSERT_META, arrayOf<Any?>(META_IDENTITY_KEY_PAIR, encoded))
            db.execSQL(INSERT_META, arrayOf<Any?>(META_REGISTRATION_ID, registrationId.toString()))
        }

        /** The key_meta value [name], or null. */
        fun readMeta(
            db: SupportSQLiteDatabase,
            name: String,
        ): String? = db
            .query("SELECT value FROM key_meta WHERE name = ?", arrayOf<Any?>(name))
            .use { if (it.moveToFirst()) it.getString(0) else null }
    }
}
