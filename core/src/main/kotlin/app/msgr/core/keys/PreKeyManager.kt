package app.msgr.core.keys

import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpTransport
import kotlinx.serialization.SerializationException
import org.signal.libsignal.protocol.InvalidKeyIdException
import org.signal.libsignal.protocol.ecc.ECKeyPair
import org.signal.libsignal.protocol.kem.KEMKeyPair
import org.signal.libsignal.protocol.kem.KEMKeyType
import org.signal.libsignal.protocol.state.KyberPreKeyRecord
import org.signal.libsignal.protocol.state.PreKeyRecord
import org.signal.libsignal.protocol.state.SignedPreKeyRecord
import java.io.IOException
import java.util.Base64

/**
 * Keeps this device's pre-keys stocked on the server (MSGR-3.4-ANDROID) so anyone can start a PQXDH session with it
 * while it is offline: one signed Curve25519 pre-key rotated every two days, a pool of one-time Curve25519 and
 * Kyber-1024 pre-keys refilled to 100 when it drops below 10, and one last-resort Kyber pre-key.
 *
 * Every generated record is stored in [store] BEFORE it is uploaded, so a key the server hands out can always be
 * decrypted against. Key generation and signatures are libsignal's; nothing here is hand-rolled cryptography.
 * Blocking and NOT thread-safe — callers serialize calls (:app runs it on MsgrDb's single-writer dispatcher).
 * [clock] is epoch milliseconds, injected so rotation and throttling are tested on a pinned clock.
 */
class PreKeyManager(
    private val store: MsgrPreKeyStore,
    private val http: HttpTransport,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val generator = PreKeyGenerator(store)
    private val retired = RetiredSignedPreKeys(store)

    /**
     * Generates and uploads the full key set once after registration: a signed pre-key, [POOL_SIZE] one-time
     * pre-keys, [POOL_SIZE] one-time Kyber pre-keys and the last-resort Kyber pre-key. Marks key_meta
     * initial_upload_done on success; until then [refresh] retries it. A retry first asks the server what it
     * already holds (a lost response may have delivered the previous attempt), so it never overfills a pool.
     */
    fun initialUpload(): PreKeyUploadResult {
        val retry = store.readMeta(META_INITIAL_UPLOAD_ATTEMPTED) != null
        return when (val fetched = if (retry) fetchCounts() else Fetched.Counts(EMPTY_POOLS)) {
            is Fetched.Failed -> fetched.result
            is Fetched.Counts -> uploadInitial(fetched.counts)
        }
    }

    /**
     * The periodic check, at most once an hour (key_meta last_refresh_at): finishes a pending [initialUpload] if
     * there is one, deletes signed pre-keys retired more than [SIGNED_RETENTION_MS] ago, rotates the signed pre-key
     * once it is older than [SIGNED_ROTATION_MS], then asks GET /keys/count and refills each one-time pool that is
     * below [REFILL_THRESHOLD] back to [POOL_SIZE]. Stops at the first failure; a 409 is
     * [PreKeyUploadResult.IdentityMismatch] and is not retried. Public for MSGR-3.7-ANDROID, which calls it on every
     * WebSocket connect.
     */
    fun refresh(): PreKeyUploadResult {
        val now = clock()
        val last = store.readMeta(META_LAST_REFRESH_AT)?.toLongOrNull()
        return when {
            store.readMeta(META_INITIAL_UPLOAD_DONE) == null -> initialUpload()
            last != null && now - last in 0 until REFRESH_INTERVAL_MS -> PreKeyUploadResult.Throttled
            else -> {
                retired.deleteExpired(now)
                val result = rotateIfDue(now).then { refillPools(now) }
                if (result == PreKeyUploadResult.Success) store.writeMeta(META_LAST_REFRESH_AT, now.toString())
                result
            }
        }
    }

    private fun uploadInitial(counts: KeyCountResponse): PreKeyUploadResult {
        val now = clock()
        store.writeMeta(META_INITIAL_UPLOAD_ATTEMPTED, now.toString())
        val signed = generator.signedPreKey(now)
        val lastResort = generator.kyberPreKey(now).also { store.storeLastResortKyberPreKey(it.id, it) }
        val oneTime = generator.preKeys((POOL_SIZE - counts.oneTime).coerceAtLeast(0))
        val pqOneTime = generator.kyberPreKeys((POOL_SIZE - counts.pqOneTime).coerceAtLeast(0), now)

        val result = upload(signed = signed, lastResort = lastResort, oneTime = oneTime, pqOneTime = pqOneTime)
        if (result == PreKeyUploadResult.Success) {
            adoptSignedPreKey(signed.id, now)
            store.writeMeta(META_INITIAL_UPLOAD_DONE, now.toString())
            store.writeMeta(META_LAST_REFRESH_AT, now.toString())
        } else {
            // Possibly delivered (a lost response), so kept for the retention window, then deleted.
            retired.retire(signed.id, now)
        }
        return result
    }

    private fun rotateIfDue(now: Long): PreKeyUploadResult {
        if (!signedPreKeyDue(now)) return PreKeyUploadResult.Success
        val signed = generator.signedPreKey(now)
        val result = upload(signed = signed, oneTime = emptyList(), pqOneTime = emptyList())
        if (result == PreKeyUploadResult.Success) adoptSignedPreKey(signed.id, now) else retired.retire(signed.id, now)
        return result
    }

    private fun refillPools(now: Long): PreKeyUploadResult = when (val fetched = fetchCounts()) {
        is Fetched.Failed -> fetched.result
        is Fetched.Counts -> {
            val counts = fetched.counts
            val oneTime =
                if (counts.oneTime < REFILL_THRESHOLD) generator.preKeys(POOL_SIZE - counts.oneTime) else emptyList()
            val pqOneTime =
                if (counts.pqOneTime < REFILL_THRESHOLD) {
                    generator.kyberPreKeys(POOL_SIZE - counts.pqOneTime, now)
                } else {
                    emptyList()
                }
            if (oneTime.isEmpty() && pqOneTime.isEmpty()) {
                PreKeyUploadResult.Success
            } else {
                upload(oneTime = oneTime, pqOneTime = pqOneTime)
            }
        }
    }

    /** True when there is no current signed pre-key, or it was created more than [SIGNED_ROTATION_MS] ago. */
    private fun signedPreKeyDue(now: Long): Boolean {
        val id = store.readMeta(META_SIGNED_PREKEY_ID)?.toIntOrNull()
        val createdAt =
            id?.let {
                try {
                    store.loadSignedPreKey(it).timestamp
                } catch (_: InvalidKeyIdException) {
                    null
                }
            }
        return createdAt == null || now - createdAt > SIGNED_ROTATION_MS
    }

    /** [id] is now the signed pre-key the server serves; the previous one is kept for [SIGNED_RETENTION_MS]. */
    private fun adoptSignedPreKey(
        id: Int,
        now: Long,
    ) {
        val previous = store.readMeta(META_SIGNED_PREKEY_ID)?.toIntOrNull()
        if (previous != null && previous != id) retired.retire(previous, now)
        store.writeMeta(META_SIGNED_PREKEY_ID, id.toString())
    }

    private fun upload(
        signed: SignedPreKeyRecord? = null,
        lastResort: KyberPreKeyRecord? = null,
        oneTime: List<PreKeyRecord>,
        pqOneTime: List<KyberPreKeyRecord>,
    ): PreKeyUploadResult {
        val body =
            UploadKeysRequest(
                identityKey = b64(store.identityKeyPair.publicKey.serialize()),
                signedPreKey =
                signed?.let {
                    SignedKeyBody(it.id, b64(it.keyPair.publicKey.serialize()), b64(it.signature))
                },
                pqLastResortPreKey = lastResort?.let(::kyberBody),
                oneTimePreKeys = oneTime.map { OneTimeKeyBody(it.id, b64(it.keyPair.publicKey.serialize())) },
                pqOneTimePreKeys = pqOneTime.map(::kyberBody),
            )
        val request = HttpRequest(HttpMethod.PUT, KEYS_PATH, KeysJson.encodeToString(body), authenticated = true)
        val status =
            try {
                http.execute(request).status
            } catch (_: IOException) {
                null
            }
        return when {
            status == null -> PreKeyUploadResult.NetworkUnavailable
            status in HTTP_OK until HTTP_MULTIPLE_CHOICES -> PreKeyUploadResult.Success
            status == HTTP_CONFLICT -> PreKeyUploadResult.IdentityMismatch
            else -> PreKeyUploadResult.Unexpected(status)
        }
    }

    private fun fetchCounts(): Fetched {
        val request = HttpRequest(HttpMethod.GET, COUNT_PATH, jsonBody = null, authenticated = true)
        val response =
            try {
                http.execute(request)
            } catch (_: IOException) {
                return Fetched.Failed(PreKeyUploadResult.NetworkUnavailable)
            }
        return try {
            if (response.status in HTTP_OK until HTTP_MULTIPLE_CHOICES) {
                Fetched.Counts(KeysJson.decodeFromString<KeyCountResponse>(response.body))
            } else {
                Fetched.Failed(PreKeyUploadResult.Unexpected(response.status))
            }
        } catch (_: SerializationException) {
            // A body that does not match the wire contract: surface the status, never the body.
            Fetched.Failed(PreKeyUploadResult.Unexpected(response.status))
        }
    }

    /** Runs [next] only when this step succeeded; otherwise the first failure is the result. */
    private inline fun PreKeyUploadResult.then(next: () -> PreKeyUploadResult): PreKeyUploadResult {
        val succeeded = this == PreKeyUploadResult.Success
        return if (succeeded) next() else this
    }

    private sealed interface Fetched {
        data class Counts(
            val counts: KeyCountResponse,
        ) : Fetched

        data class Failed(
            val result: PreKeyUploadResult,
        ) : Fetched
    }

    /** key_meta names (shared with stores and tests) and the pool/rotation policy. */
    companion object {
        /** key_meta: next one-time Curve25519 pre-key id. */
        const val META_NEXT_PREKEY_ID = "next_prekey_id"

        /** key_meta: next Kyber pre-key id (one-time and last-resort share the counter). */
        const val META_NEXT_KYBER_ID = "next_kyber_id"

        /** key_meta: next signed pre-key id. */
        const val META_NEXT_SIGNED_ID = "next_signed_id"

        /** key_meta: id of the signed pre-key the server currently serves. */
        const val META_SIGNED_PREKEY_ID = "signed_prekey_id"

        /** key_meta: replaced signed pre-keys and when each is deleted ("id:deleteAtMs,..."). */
        const val META_RETIRED_SIGNED_PREKEYS = "retired_signed_prekeys"

        /** key_meta: epoch ms of the last successful refresh (the hourly throttle). */
        const val META_LAST_REFRESH_AT = "last_refresh_at"

        /** key_meta: set (epoch ms) once the initial upload succeeded; absent means refresh() retries it. */
        const val META_INITIAL_UPLOAD_DONE = "initial_upload_done"

        /** key_meta: set once an initial upload was attempted, so a retry checks the server's counts first. */
        const val META_INITIAL_UPLOAD_ATTEMPTED = "initial_upload_attempted"

        /** Keys per one-time pool after an upload; MSGR-1.5-SERVER rejects a batch that would exceed it. */
        const val POOL_SIZE = 100

        /** A pool with fewer keys than this is refilled. */
        const val REFILL_THRESHOLD = 10

        /** Largest pre-key id (libsignal ids are 24-bit). */
        const val MAX_KEY_ID = 0xFFFFFF

        private const val HOUR_MS = 60L * 60 * 1000
        private const val DAY_MS = 24 * HOUR_MS

        /** refresh() sends nothing when the last successful one is younger than this. */
        const val REFRESH_INTERVAL_MS = HOUR_MS

        /** The signed pre-key is replaced once it is older than this. */
        const val SIGNED_ROTATION_MS = 2 * DAY_MS

        /** A replaced signed pre-key is deleted this long after it stopped being served. */
        const val SIGNED_RETENTION_MS = 7 * DAY_MS

        private val EMPTY_POOLS = KeyCountResponse(oneTime = 0, pqOneTime = 0)
        private const val KEYS_PATH = "/keys"
        private const val COUNT_PATH = "/keys/count"
        private const val HTTP_OK = 200
        private const val HTTP_MULTIPLE_CHOICES = 300
        private const val HTTP_CONFLICT = 409
    }
}

/**
 * A Kyber pre-key on the wire: publicKey is the RAW 1568-byte Kyber-1024 key — libsignal's serialize() with its
 * leading KEM type byte stripped — because MSGR-1.5-SERVER validates 1568 bytes. The signature is libsignal's,
 * over the serialized form (type byte + raw key), since that is what a sender's SessionBuilder verifies; a reader
 * rebuilds the key with [kyberPublicKeyFromWire]. Contract: contracts/msgr-3-4-android.yaml.
 */
private fun kyberBody(record: KyberPreKeyRecord): SignedKeyBody {
    val serialized = record.keyPair.publicKey.serialize()
    check(serialized.size == KYBER_1024_RAW_PUBLIC_KEY_BYTES + 1 && serialized[0] == KYBER_1024_TYPE_BYTE) {
        "libsignal Kyber-1024 public key is ${serialized.size} bytes with type byte ${serialized.firstOrNull()}"
    }
    val raw = serialized.copyOfRange(1, serialized.size)
    return SignedKeyBody(record.id, b64(raw), b64(record.signature))
}

/** libsignal's KEM type byte for Kyber-1024, which the wire form omits. */
internal const val KYBER_1024_TYPE_BYTE: Byte = 0x08

/** A Kyber-1024 public key on the wire: the raw key, without libsignal's type byte (MSGR-1.5-SERVER). */
internal const val KYBER_1024_RAW_PUBLIC_KEY_BYTES = 1568

/**
 * libsignal's serialized Kyber-1024 public key (the bytes its signature covers) from the raw [wire] key; throws
 * IllegalArgumentException for a key that is not exactly [KYBER_1024_RAW_PUBLIC_KEY_BYTES] long.
 */
internal fun kyberPublicKeyFromWire(wire: ByteArray): ByteArray {
    require(wire.size == KYBER_1024_RAW_PUBLIC_KEY_BYTES) { "Kyber wire key is ${wire.size} bytes" }
    return byteArrayOf(KYBER_1024_TYPE_BYTE) + wire
}

private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

/** Generates libsignal pre-key records with ids from key_meta and stores each one the moment it exists. */
private class PreKeyGenerator(
    private val store: MsgrPreKeyStore,
) {
    fun signedPreKey(now: Long): SignedPreKeyRecord {
        val id = nextId(PreKeyManager.META_NEXT_SIGNED_ID)
        val pair = ECKeyPair.generate()
        val signature = store.identityKeyPair.privateKey.calculateSignature(pair.publicKey.serialize())
        return SignedPreKeyRecord(id, now, pair, signature).also { store.storeSignedPreKey(id, it) }
    }

    fun preKeys(count: Int): List<PreKeyRecord> = List(count) {
        val id = nextId(PreKeyManager.META_NEXT_PREKEY_ID)
        PreKeyRecord(id, ECKeyPair.generate()).also { record -> store.storePreKey(id, record) }
    }

    /** [count] ONE-TIME Kyber records, stored as such. */
    fun kyberPreKeys(
        count: Int,
        now: Long,
    ): List<KyberPreKeyRecord> = List(count) {
        kyberPreKey(now).also { record -> store.storeKyberPreKey(record.id, record) }
    }

    /** A signed Kyber-1024 record, NOT yet stored: the caller stores it as one-time or last-resort. */
    fun kyberPreKey(now: Long): KyberPreKeyRecord {
        val id = nextId(PreKeyManager.META_NEXT_KYBER_ID)
        val pair = KEMKeyPair.generate(KEMKeyType.KYBER_1024)
        val signature = store.identityKeyPair.privateKey.calculateSignature(pair.publicKey.serialize())
        return KyberPreKeyRecord(id, now, pair, signature)
    }

    /**
     * The next id from key_meta counter [name], then advances it: ids run 1..MAX_KEY_ID and wrap back to 1, so they
     * always fit libsignal's 24-bit id space (an id reused after a wrap belongs to a long-consumed key).
     */
    private fun nextId(name: String): Int {
        val id = store.readMeta(name)?.toIntOrNull()?.takeIf { it in 1..PreKeyManager.MAX_KEY_ID } ?: 1
        store.writeMeta(name, (if (id >= PreKeyManager.MAX_KEY_ID) 1 else id + 1).toString())
        return id
    }
}

/**
 * Signed pre-keys that are no longer served but still decrypt in-flight pre-key messages, each with the instant it
 * is deleted — kept in key_meta retired_signed_prekeys as "id:deleteAtMs" pairs, comma-separated. Deletion is
 * counted from RETIREMENT, not creation, so a late rotation never shortens the window.
 */
private class RetiredSignedPreKeys(
    private val store: MsgrPreKeyStore,
) {
    fun retire(
        id: Int,
        now: Long,
    ) {
        write(read().filterKeys { it != id } + (id to now + PreKeyManager.SIGNED_RETENTION_MS))
    }

    fun deleteExpired(now: Long) {
        val (expired, kept) = read().entries.partition { now >= it.value }
        if (expired.isNotEmpty()) {
            expired.forEach { store.removeSignedPreKey(it.key) }
            write(kept.associate { it.key to it.value })
        }
    }

    private fun read(): Map<Int, Long> = store
        .readMeta(PreKeyManager.META_RETIRED_SIGNED_PREKEYS)
        .orEmpty()
        .split(',')
        .filter { it.isNotBlank() }
        .associate { entry ->
            val (id, deleteAt) = entry.split(':')
            id.toInt() to deleteAt.toLong()
        }

    private fun write(retired: Map<Int, Long>) {
        if (retired.isEmpty()) {
            store.removeMeta(PreKeyManager.META_RETIRED_SIGNED_PREKEYS)
        } else {
            val value = retired.entries.joinToString(",") { "${it.key}:${it.value}" }
            store.writeMeta(PreKeyManager.META_RETIRED_SIGNED_PREKEYS, value)
        }
    }
}
