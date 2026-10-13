package app.msgr.core.messaging

import app.msgr.core.log.Logger
import java.util.Locale

/** What [EnvelopeProcessor.process] decided about one envelope (MSGR-3.7-ANDROID). */
sealed interface EnvelopeOutcome {
    /**
     * The envelope is handled for good and may be acknowledged (a socket ack frame, or DELETE /messages/{guid}).
     * [result] is what the receiver did, or null when the guid had already been processed and nothing was decrypted.
     */
    data class Ack(
        val result: ReceiveResult?,
    ) : EnvelopeOutcome
}

/**
 * Idempotent envelope processing by guid (MSGR-3.7-ANDROID), the one door the WebSocket and the mailbox pull both
 * go through:
 *
 * - a guid already in processed_envelopes is acknowledged WITHOUT decrypting (a replayed envelope would otherwise
 *   burn a ratchet key and come back as a Duplicate decrypt failure);
 * - otherwise [receiver] decrypts and applies it — every stored row records the guid in the same transaction as its
 *   insert ([MessageStore.insertMessage]) — and the guid is recorded (a no-op when the insert already did) before
 *   [EnvelopeOutcome.Ack] is returned;
 * - a decrypt failure is recorded QUARANTINED and still acknowledged: the server cannot help, and keeping the
 *   envelope would only redeliver it forever;
 * - an exception (msgr.db, the network leg of a receipt) propagates: nothing is recorded, so nothing is acked and the
 *   server delivers the envelope again.
 *
 * Blocking and NOT thread-safe: the caller serializes every call with every other protocol operation (:app runs it
 * under the one protocol lock, PreKeySync.mutex), so the guid check, the decrypt and the record are atomic.
 */
class EnvelopeProcessor(
    private val receiver: EnvelopeReceiver,
    private val messages: MessageStore,
    private val clock: () -> Long,
    private val logger: Logger? = null,
) {
    /** Processes [envelope] at most once per guid; see the class comment for which outcome means what. */
    fun process(envelope: IncomingEnvelope): EnvelopeOutcome {
        // The server lowercases guids (its ack parser and DELETE both do), so the dedupe key is lowercase too.
        val guid = envelope.guid.lowercase(Locale.ROOT)
        if (messages.isProcessed(guid)) {
            logger?.info(TAG, "envelope_replay_acked")
            return EnvelopeOutcome.Ack(null)
        }
        val result = receiver.process(envelope.copy(guid = guid))
        val quarantined = result is ReceiveResult.DecryptFailed
        messages.recordProcessed(guid, clock(), quarantined)
        if (quarantined) logger?.warn(TAG, "envelope_quarantined")
        return EnvelopeOutcome.Ack(result)
    }

    /** Deletes processed-envelope rows older than [RETENTION_MS]; run once per start. Returns how many went. */
    fun pruneOnStart(): Int = messages.pruneProcessedBefore(clock() - RETENTION_MS)

    /** How long a processed guid is remembered; the server sweeps undelivered envelopes well within it. */
    companion object {
        /** 30 days. */
        const val RETENTION_MS = 30L * 86_400_000L
        private const val TAG = "msgr.envelope"
    }
}
