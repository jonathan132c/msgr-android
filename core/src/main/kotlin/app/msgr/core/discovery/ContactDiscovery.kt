package app.msgr.core.discovery

import app.msgr.core.log.Logger
import java.util.Locale

/** An address-book number that belongs to a discoverable msgr account. Stored locally only; printed without either. */
data class DiscoveredContact(
    val aci: String,
    val e164: String,
) {
    override fun toString(): String = "DiscoveredContact"
}

/** Outcome of [ContactDiscovery.run]; carries no numbers in toString. */
sealed interface DiscoveryRunResult {
    /**
     * Every batch that could be sent was: [contacts] are the matches. [complete] is false when the run stopped early
     * (the daily budget, or a second 429 on one batch), so some numbers were not looked up.
     */
    data class Done(
        val contacts: List<DiscoveredContact>,
        val complete: Boolean,
    ) : DiscoveryRunResult

    /** Nothing was looked up: the pepper could not be fetched or read, or the first batch failed outright. */
    data class Failed(
        val failure: DiscoveryFailure,
    ) : DiscoveryRunResult
}

/**
 * One address-book match run (MSGR-2.8-ANDROID): normalize every number to E.164 ([PhoneNumbers]), de-duplicate, fetch
 * the pepper ONCE, hash ([NumberHasher]), then POST /discovery/numbers in batches of [DiscoveryClient.MAX_HASHES] —
 * 2,500 numbers are exactly three lookups (1,000 / 1,000 / 500). Only hashes ever leave the device: no raw or E.164
 * number and no contact name is in any request; the hash → number table lives in memory for this run only.
 *
 * Pacing: msgr-server allows [lookupsPerWindow] lookups per account per sliding [windowMs] (2 per minute), so before
 * a lookup that would exceed it the run sleeps until the oldest one in the window has aged out (plus
 * [PACING_MARGIN_MS]) — the third batch waits instead of drawing a 429. A 429 anyway (another run, another device)
 * waits its retryAfter once and retries that batch once; a second 429, or a retryAfter beyond [MAX_WAIT_MS] (the
 * daily budget), ends the run with the matches so far. Runs on the injected [clock] and [sleeper].
 *
 * A match is kept only when its hash is one this run sent and its aci is a UUID other than [run]'s selfAci.
 * Blocking: run it off the main thread, on a scope that outlives the screen (a full run takes about a minute).
 */
// detekt LongParameterList: each is a seam the tests replace (time, sleep, progress) or the server's limit.
@Suppress("LongParameterList")
class ContactDiscovery(
    private val client: DiscoveryClient,
    private val clock: () -> Long,
    private val sleeper: (Long) -> Unit,
    private val logger: Logger? = null,
    private val lookupsPerWindow: Int = DEFAULT_LOOKUPS_PER_WINDOW,
    private val windowMs: Long = DEFAULT_WINDOW_MS,
) {
    private val sentAt = ArrayDeque<Long>()

    /**
     * Looks up [rawNumbers] (as the address book holds them; [national] normalizes national-format ones) and returns
     * the accounts found, never [selfAci]. [onProgress] gets (batches done, batches total) after each batch.
     */
    // detekt ReturnCount: guard clauses, each a typed result.
    @Suppress("ReturnCount")
    fun run(
        rawNumbers: Collection<String>,
        selfAci: String,
        national: (String) -> String? = { null },
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): DiscoveryRunResult {
        val numbers = rawNumbers.mapNotNull { PhoneNumbers.normalize(it, national) }.distinct()
        if (numbers.isEmpty()) return DiscoveryRunResult.Done(emptyList(), complete = true)
        val pepper =
            when (val result = client.pepper()) {
                is DiscoveryResult.Success -> result.value
                is DiscoveryFailure -> return DiscoveryRunResult.Failed(result)
            }
        val hasher = NumberHasher.fromServerPepper(pepper) ?: return DiscoveryRunResult.Failed(
            DiscoveryFailure.InvalidResponse,
        )
        val byHash = numbers.associateBy(hasher::hash)
        val batches = byHash.keys.chunked(DiscoveryClient.MAX_HASHES)
        val self = selfAci.lowercase(Locale.ROOT)
        val found = linkedMapOf<String, DiscoveredContact>()
        batches.forEachIndexed { index, batch ->
            val matches =
                when (val result = lookupPaced(batch)) {
                    is DiscoveryResult.Success -> result.value
                    is DiscoveryFailure -> {
                        logger?.warn(TAG, "discovery_batch_failed")
                        if (index == 0 && result !is DiscoveryFailure.RateLimited) {
                            return DiscoveryRunResult.Failed(result)
                        }
                        return DiscoveryRunResult.Done(found.values.toList(), complete = false)
                    }
                }
            matches.forEach { match ->
                val aci = match.aci.lowercase(Locale.ROOT)
                val e164 = byHash[match.numberHash]
                if (e164 != null && ACI.matches(aci) && aci != self) {
                    found.putIfAbsent(aci, DiscoveredContact(aci, e164))
                }
            }
            onProgress(index + 1, batches.size)
        }
        logger?.info(TAG, "discovery_run_done")
        return DiscoveryRunResult.Done(found.values.toList(), complete = true)
    }

    /** One batch: paced to the server's window, and retried once after a 429's retryAfter. */
    // detekt ReturnCount: two guard clauses (not rate-limited; a wait too long to sit out), then the one retry.
    @Suppress("ReturnCount")
    private fun lookupPaced(batch: List<String>): DiscoveryResult<List<DiscoveryMatch>> {
        pace()
        val first = send(batch)
        if (first !is DiscoveryFailure.RateLimited) return first
        val wait = first.retryAfterSeconds * MILLIS_PER_SECOND
        if (wait > MAX_WAIT_MS) return first
        sleeper(wait)
        pace()
        return send(batch)
    }

    private fun send(batch: List<String>): DiscoveryResult<List<DiscoveryMatch>> {
        sentAt.addLast(clock())
        while (sentAt.size > lookupsPerWindow) sentAt.removeFirst()
        return client.lookup(batch)
    }

    /** Sleeps until one more lookup fits in the sliding window. */
    private fun pace() {
        if (sentAt.size < lookupsPerWindow) return
        val wait = sentAt.first() + windowMs + PACING_MARGIN_MS - clock()
        if (wait > 0) sleeper(wait)
    }

    /** The server's defaults (msgr-server DISCOVERY_LOOKUPS_PER_MIN) and the waiting rules. */
    companion object {
        /** Lookups per account per window. */
        const val DEFAULT_LOOKUPS_PER_WINDOW = 2

        /** The sliding window. */
        const val DEFAULT_WINDOW_MS = 60_000L

        /** Slack over the window, so clock skew between device and server never turns pacing into a 429. */
        const val PACING_MARGIN_MS = 1_000L

        /** A 429 asking for a longer wait than this (the daily budget) ends the run instead. */
        const val MAX_WAIT_MS = 120_000L

        private const val MILLIS_PER_SECOND = 1_000L
        private const val TAG = "msgr.discovery"
        private val ACI = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
    }
}
