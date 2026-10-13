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
 * decrypted against. The one-time, Kyber and last-resort records of an upload that got no answer are re-sent on the
 * next attempt rather than replaced (MSGR-11.10-ANDROID), so a flaky link cannot grow msgr.db trigger by trigger.
 * Key generation and signatures are libsignal's; nothing here is hand-rolled cryptography.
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
    private val pending = PendingPreKeys(store)

    /**
     * Generates and uploads the full key set once after registration: a signed pre-key, [POOL_SIZE] one-time
     * pre-keys, [POOL_SIZE] one-time Kyber pre-keys and the last-resort Kyber pre-key. Marks key_meta
     * initial_upload_done on success; until then [refresh] retries it. A retry first asks the server what it
     * already holds (a lost response may have delivered the previous attempt), so it never overfills a pool, and
     * re-sends the previous attempt's last-resort, one-time and Kyber records instead of generating new ones.
     */
    fun initialUpload(): PreKeyUploadResult {
        if (store.readMeta(META_IDENTITY_MISMATCH) != null) return PreKeyUploadResult.IdentityMismatch
        val retry = store.readMeta(META_INITIAL_UPLOAD_ATTEMPTED) != null
        val result =
            when (val fetched = if (retry) fetchCounts() else Fetched.Counts(EMPTY_POOLS)) {
                is Fetched.Failed -> fetched.result
                is Fetched.Counts -> uploadInitial(fetched.counts)
            }
        return remember(result)
    }

    /**
     * The periodic check, at most once an hour (key_meta last_refresh_at): finishes a pending [initialUpload] if
     * there is one, deletes signed pre-keys retired more than [SIGNED_RETENTION_MS] ago, rotates the signed pre-key
     * once it is older than [SIGNED_ROTATION_MS], then asks GET /keys/count and refills each one-time pool that is
     * below [REFILL_THRESHOLD] back to [POOL_SIZE] — re-sending the records of a refill whose PUT got no answer before
     * generating any new ones (see [PendingPreKeys]). Stops at the first failure. A 409 is
     * [PreKeyUploadResult.IdentityMismatch] and is remembered (key_meta identity_mismatch_at): every later call
     * returns it without sending anything. Any other answered failure backs off for [REFRESH_INTERVAL_MS]
     * (key_meta last_failure_at); a NetworkUnavailable does not, so an offline device retries on the next trigger.
     * Public for MSGR-3.7-ANDROID, which calls it on every WebSocket connect.
     */
    fun refresh(): PreKeyUploadResult {
        val now = clock()
        val last = store.readMeta(META_LAST_REFRESH_AT)?.toLongOrNull()
        val failed = store.readMeta(META_LAST_FAILURE_AT)?.toLongOrNull()
        return when {
            store.readMeta(META_IDENTITY_MISMATCH) != null -> PreKeyUploadResult.IdentityMismatch
            failed != null && now - failed in 0 until REFRESH_INTERVAL_MS -> PreKeyUploadResult.Throttled
            store.readMeta(META_INITIAL_UPLOAD_DONE) == null -> initialUpload()
            last != null && now - last in 0 until REFRESH_INTERVAL_MS -> PreKeyUploadResult.Throttled
            else -> {
                retired.deleteExpired(now)
                val result = rotateIfDue(now).then { refillPools(now) }
                if (result == PreKeyUploadResult.Success) store.writeMeta(META_LAST_REFRESH_AT, now.toString())
                remember(result)
            }
        }
    }

    /**
     * Records a failure the server ANSWERED so no trigger repeats it at once: a 409 for good (the server holds
     * another identity — only re-registration, which starts a fresh msgr.db, clears it), anything else for an
     * hour. A success clears the backoff. Returns [result].
     */
    private fun remember(result: PreKeyUploadResult): PreKeyUploadResult {
        val now = clock().toString()
        when (result) {
            PreKeyUploadResult.Success -> store.removeMeta(META_LAST_FAILURE_AT)
            PreKeyUploadResult.IdentityMismatch -> store.writeMeta(META_IDENTITY_MISMATCH, now)
            is PreKeyUploadResult.Unexpected -> store.writeMeta(META_LAST_FAILURE_AT, now)
            PreKeyUploadResult.NetworkUnavailable, PreKeyUploadResult.Throttled -> Unit
        }
        return result
    }

    private fun uploadInitial(counts: KeyCountResponse): PreKeyUploadResult {
        val now = clock()
        store.writeMeta(META_INITIAL_UPLOAD_ATTEMPTED, now.toString())
        val oneTimeNeed = (POOL_SIZE - counts.oneTime).coerceAtLeast(0)
        val pqNeed = (POOL_SIZE - counts.pqOneTime).coerceAtLeast(0)
        val signed = generator.signedPreKey(now)
        val reusedLastResort = pending.lastResort()
        val freshLastResort =
            if (reusedLastResort == null) {
                generator.kyberPreKey(now).also { store.storeLastResortKyberPreKey(it.id, it) }
            } else {
                null
            }
        val pools = pending.reuse(counts, oneTimeNeed, pqNeed)
        val reused = Batch(lastResort = reusedLastResort, oneTime = pools.oneTime, pqOneTime = pools.pqOneTime)
        val fresh =
            Batch(
                signed = signed,
                lastResort = freshLastResort,
                oneTime = generator.preKeys(oneTimeNeed - pools.oneTime.size),
                pqOneTime = generator.kyberPreKeys(pqNeed - pools.pqOneTime.size, now),
            )

        val result = pending.upload(counts, reused, fresh) { upload(it) }
        if (result == PreKeyUploadResult.Success) {
            adoptSignedPreKey(signed.id, now)
            store.writeMeta(META_INITIAL_UPLOAD_DONE, now.toString())
            store.writeMeta(META_LAST_REFRESH_AT, now.toString())
        } else if (!result.refused) {
            // Possibly delivered (a lost response), so kept for the retention window, then deleted. A signed key is
            // not re-sent: the retire list already bounds it.
            retired.retire(signed.id, now)
        }
        return result
    }

    private fun rotateIfDue(now: Long): PreKeyUploadResult {
        if (!signedPreKeyDue(now)) return PreKeyUploadResult.Success
        val signed = generator.signedPreKey(now)
        val batch = Batch(signed = signed)
        val result = upload(batch)
        when {
            result == PreKeyUploadResult.Success -> adoptSignedPreKey(signed.id, now)
            result.refused -> batch.discardFrom(store)
            else -> retired.retire(signed.id, now)
        }
        return result
    }

    private fun refillPools(now: Long): PreKeyUploadResult = when (val fetched = fetchCounts()) {
        is Fetched.Failed -> fetched.result
        is Fetched.Counts -> {
            val counts = fetched.counts
            val oneTimeNeed = refillNeed(counts.oneTime)
            val pqNeed = refillNeed(counts.pqOneTime)
            val reused = pending.reuse(counts, oneTimeNeed, pqNeed)
            val fresh =
                Batch(
                    oneTime = generator.preKeys(oneTimeNeed - reused.oneTime.size),
                    pqOneTime = generator.kyberPreKeys(pqNeed - reused.pqOneTime.size, now),
                )
            if (oneTimeNeed == 0 && pqNeed == 0) {
                PreKeyUploadResult.Success
            } else {
                pending.upload(counts, reused, fresh) { upload(it) }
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

    private fun upload(batch: Batch): PreKeyUploadResult {
        val body =
            UploadKeysRequest(
                identityKey = b64(store.identityKeyPair.publicKey.serialize()),
                signedPreKey =
                batch.signed?.let {
                    SignedKeyBody(it.id, b64(it.keyPair.publicKey.serialize()), b64(it.signature))
                },
                pqLastResortPreKey = batch.lastResort?.let(::kyberBody),
                oneTimePreKeys = batch.oneTime.map { OneTimeKeyBody(it.id, b64(it.keyPair.publicKey.serialize())) },
                pqOneTimePreKeys = batch.pqOneTime.map(::kyberBody),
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
                val counts = KeysJson.decodeFromString<KeyCountResponse>(response.body)
                // A count outside 0..POOL_SIZE breaks the wire contract like a malformed body: trusted, a negative
                // one would make refillPools generate (and store) an unbounded number of keys.
                if (counts.oneTime in 0..POOL_SIZE && counts.pqOneTime in 0..POOL_SIZE) {
                    Fetched.Counts(counts)
                } else {
                    Fetched.Failed(PreKeyUploadResult.Unexpected(response.status))
                }
            } else {
                Fetched.Failed(PreKeyUploadResult.Unexpected(response.status))
            }
        } catch (_: SerializationException) {
            // A body that does not match the wire contract: surface the status, never the body.
            Fetched.Failed(PreKeyUploadResult.Unexpected(response.status))
        }
    }

    /** One PUT /keys worth of records, all stored before the upload. */
    private class Batch(
        val signed: SignedPreKeyRecord? = null,
        val lastResort: KyberPreKeyRecord? = null,
        val oneTime: List<PreKeyRecord> = emptyList(),
        val pqOneTime: List<KyberPreKeyRecord> = emptyList(),
    ) {
        /**
         * Deletes every record of a batch the server REFUSED (it answered with a non-2xx status, so it published
         * none of them): kept, they would be private keys no peer can ever use, and a failing trigger would pile
         * up a new batch each time. A batch whose PUT got no answer is NOT discarded — the server may hold it — but
         * re-sent by the next attempt ([PendingPreKeys]); a refused re-send discards only its fresh part and keeps the
         * re-sent records, since an earlier attempt may have published them.
         */
        fun discardFrom(store: MsgrPreKeyStore) {
            signed?.let { store.removeSignedPreKey(it.id) }
            lastResort?.let { store.removeKyberPreKey(it.id) }
            oneTime.forEach { store.removePreKey(it.id) }
            pqOneTime.forEach { store.removeKyberPreKey(it.id) }
        }

        /** This batch's records followed by [other]'s, as one PUT /keys. */
        operator fun plus(other: Batch): Batch = Batch(
            signed = signed ?: other.signed,
            lastResort = lastResort ?: other.lastResort,
            oneTime = oneTime + other.oneTime,
            pqOneTime = pqOneTime + other.pqOneTime,
        )
    }

    /**
     * The one-time, Kyber and last-resort records of a PUT /keys that got no answer, kept in key_meta
     * ([META_PENDING_PREKEYS], [META_PENDING_KYBER_PREKEYS] as "serverCountAtUpload:id,...",
     * [META_PENDING_LAST_RESORT_ID]) so the next attempt RE-SENDS them instead of storing a new batch: without this, a
     * link whose PUT keeps timing out would generate (Kyber-1024) and store up to 200 more records per trigger. The
     * server upserts a re-sent key id and counts it once (MSGR-1.5-SERVER), so re-sending is safe.
     *
     * This device is the only writer of its pools and the server count only drops between uploads, so a count ABOVE
     * the one recorded at the unanswered PUT proves it was delivered: the marker is released and the records kept
     * (they are live). At or below it the batch most likely did not land and is re-sent. Residual edge: a delivered
     * batch that peers then drained back to the recorded count reads as undelivered and is re-sent — far rarer than,
     * and preferable to, deleting private keys of published pre-keys. A malformed marker is treated as absent.
     */
    private class PendingPreKeys(
        private val store: MsgrPreKeyStore,
    ) {
        /**
         * The still-stored pending records to re-send, at most [oneTimeNeed] / [kyberNeed] per pool, given the server's
         * [counts]; a key a pre-key message already consumed is skipped (the fresh part tops the pool up instead).
         */
        fun reuse(
            counts: KeyCountResponse,
            oneTimeNeed: Int,
            kyberNeed: Int,
        ): Batch = Batch(
            oneTime = ids(META_PENDING_PREKEYS, counts.oneTime)
                .filter(store::containsPreKey)
                .take(oneTimeNeed)
                .map(store::loadPreKey),
            pqOneTime = ids(META_PENDING_KYBER_PREKEYS, counts.pqOneTime)
                .filter(store::containsKyberPreKey)
                .take(kyberNeed)
                .map(store::loadKyberPreKey),
        )

        /** The pending last-resort Kyber record if the store still holds it (loaded as is: it stays last-resort). */
        fun lastResort(): KyberPreKeyRecord? = store
            .readMeta(META_PENDING_LAST_RESORT_ID)
            ?.toIntOrNull()
            ?.takeIf(store::containsKyberPreKey)
            ?.let(store::loadKyberPreKey)

        /**
         * Sends [reused] + [fresh] through [put], recording them as pending BEFORE the PUT (a crash mid-upload is
         * covered too). A success clears every marker; a refusal stored nothing, so only [fresh] is deleted and the
         * markers name just [reused]; no answer leaves the markers for the next attempt.
         */
        fun upload(
            counts: KeyCountResponse,
            reused: Batch,
            fresh: Batch,
            put: (Batch) -> PreKeyUploadResult,
        ): PreKeyUploadResult {
            val batch = reused + fresh
            remember(counts, batch)
            val result = put(batch)
            if (result == PreKeyUploadResult.Success) {
                remember(EMPTY_POOLS, Batch())
            } else if (result.refused) {
                fresh.discardFrom(store)
                remember(counts, reused)
            }
            return result
        }

        private fun remember(
            counts: KeyCountResponse,
            batch: Batch,
        ) {
            write(META_PENDING_PREKEYS, counts.oneTime, batch.oneTime.map { it.id })
            write(META_PENDING_KYBER_PREKEYS, counts.pqOneTime, batch.pqOneTime.map { it.id })
            val lastResort = batch.lastResort
            if (lastResort == null) {
                store.removeMeta(META_PENDING_LAST_RESORT_ID)
            } else {
                store.writeMeta(META_PENDING_LAST_RESORT_ID, lastResort.id.toString())
            }
        }

        /** The ids of marker [name], or none (and the marker released) when [serverCount] proves delivery. */
        private fun ids(
            name: String,
            serverCount: Int,
        ): List<Int> {
            val value = store.readMeta(name).orEmpty()
            val recorded = value.substringBefore(':', "").toIntOrNull()
            val ids = value.substringAfter(':', "").split(',').map(String::toIntOrNull)
            val live = recorded != null && serverCount <= recorded && ids.none { it == null }
            if (!live) store.removeMeta(name)
            return if (live) ids.filterNotNull() else emptyList()
        }

        private fun write(
            name: String,
            serverCount: Int,
            ids: List<Int>,
        ) {
            if (ids.isEmpty()) {
                store.removeMeta(name)
            } else {
                store.writeMeta(name, "$serverCount:${ids.joinToString(",")}")
            }
        }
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

        /**
         * key_meta: the FCM token the server last accepted (PUT /accounts/push answered 204), so an unchanged token is
         * never sent again (MSGR-3.7-ANDROID's PushTokenRegistrar).
         */
        const val META_PUSH_TOKEN = "push_token"

        /** key_meta: set (epoch ms) once the initial upload succeeded; absent means refresh() retries it. */
        const val META_INITIAL_UPLOAD_DONE = "initial_upload_done"

        /** key_meta: set once an initial upload was attempted, so a retry checks the server's counts first. */
        const val META_INITIAL_UPLOAD_ATTEMPTED = "initial_upload_attempted"

        /** key_meta: set (epoch ms) when PUT /keys answered 409; from then on nothing is sent (never retried). */
        const val META_IDENTITY_MISMATCH = "identity_mismatch_at"

        /** key_meta: epoch ms of the last failure the server answered; refresh() backs off for an hour after it. */
        const val META_LAST_FAILURE_AT = "last_failure_at"

        /**
         * key_meta: the one-time Curve25519 records of a PUT that got no answer, re-sent rather than replaced on the
         * next attempt ("serverCountAtUpload:id,id,...").
         */
        const val META_PENDING_PREKEYS = "pending_prekeys"

        /** key_meta: the same as [META_PENDING_PREKEYS] for the one-time Kyber pool. */
        const val META_PENDING_KYBER_PREKEYS = "pending_kyber_prekeys"

        /** key_meta: id of the last-resort Kyber pre-key of an initial upload that got no answer, re-sent on retry. */
        const val META_PENDING_LAST_RESORT_ID = "pending_last_resort_id"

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

/** Runs [next] only when this step succeeded; otherwise the first failure is the result. */
private inline fun PreKeyUploadResult.then(next: () -> PreKeyUploadResult): PreKeyUploadResult {
    val succeeded = this == PreKeyUploadResult.Success
    return if (succeeded) next() else this
}

/** Keys to add to a one-time pool holding [count]: up to [PreKeyManager.POOL_SIZE] once below the threshold. */
private fun refillNeed(count: Int): Int {
    val below = count < PreKeyManager.REFILL_THRESHOLD
    return if (below) PreKeyManager.POOL_SIZE - count else 0
}

/** True when the server answered and refused the upload; a NetworkUnavailable may have been delivered. */
private val PreKeyUploadResult.refused: Boolean
    get() = this == PreKeyUploadResult.IdentityMismatch || this is PreKeyUploadResult.Unexpected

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
