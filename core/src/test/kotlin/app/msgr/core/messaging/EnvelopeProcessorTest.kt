package app.msgr.core.messaging

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.IOException

/** MSGR-3.7-ANDROID: [EnvelopeProcessor] decrypts each guid at most once and records it before it says Ack. */
class EnvelopeProcessorTest {
    private val now = T0
    private val store = InMemoryMessageStore()
    private val seen = mutableListOf<String>()
    private var answer: (IncomingEnvelope) -> ReceiveResult =
        { ReceiveResult.Stored("m-${it.guid}", startedCountdown = false) }
    private val receiver =
        EnvelopeReceiver { envelope ->
            seen += envelope.guid
            answer(envelope)
        }
    private val processor = EnvelopeProcessor(receiver, store, { now })

    private fun envelope(guid: String = GUID) = IncomingEnvelope(guid, EnvelopeType.CIPHERTEXT, PEER, 1, T0, "Y2lwaGVy")

    @Test
    fun `a new guid is decrypted once, recorded, then acked with the receiver's result`() {
        val outcome = processor.process(envelope())

        assertEquals(
            EnvelopeOutcome.Ack(ReceiveResult.Stored("m-$GUID", startedCountdown = false)),
            outcome,
            "outcome",
        )
        assertEquals(listOf(GUID), seen, "receiver calls")
        assertTrue(store.isProcessed(GUID), "guid not recorded after Ack")
        assertFalse(store.isQuarantined(GUID), "a stored envelope was quarantined")
    }

    @Test
    fun `a guid already processed is acked without decrypting`() {
        store.recordProcessed(GUID, T0 - 5, quarantined = false)

        val outcome = processor.process(envelope())

        assertEquals(EnvelopeOutcome.Ack(null), outcome, "outcome for a replay")
        assertTrue(seen.isEmpty(), "receiver ran for a replay: $seen")
    }

    @Test
    fun `the same envelope twice decrypts once and acks both`() {
        val first = processor.process(envelope())
        val second = processor.process(envelope())

        assertEquals(1, seen.size, "receiver calls $seen")
        assertTrue(first is EnvelopeOutcome.Ack && first.result != null, "first outcome $first")
        assertEquals(EnvelopeOutcome.Ack(null), second, "second outcome")
    }

    @Test
    fun `guids are compared lowercase, as the server lowercases them`() {
        processor.process(envelope(GUID.uppercase()))
        val again = processor.process(envelope(GUID))

        assertEquals(listOf(GUID), seen, "receiver calls (it must see the lowercase guid once)")
        assertEquals(EnvelopeOutcome.Ack(null), again, "outcome for the lowercase replay")
    }

    @Test
    fun `a decrypt failure is recorded quarantined and still acked`() {
        answer = { ReceiveResult.DecryptFailed(DecryptFailure.Invalid) }

        val outcome = processor.process(envelope())

        assertEquals(EnvelopeOutcome.Ack(ReceiveResult.DecryptFailed(DecryptFailure.Invalid)), outcome, "outcome")
        assertTrue(store.isQuarantined(GUID), "decrypt failure not quarantined")
        processor.process(envelope())
        assertEquals(1, seen.size, "a quarantined envelope was decrypted again: $seen")
    }

    @Test
    fun `a receiver that throws records nothing, so the redelivery is processed`() {
        answer = { throw IOException("msgr.db gone") }

        assertThrows<IOException> { processor.process(envelope()) }
        assertFalse(store.isProcessed(GUID), "a failed envelope was recorded")

        answer = { ReceiveResult.Stored("m", startedCountdown = false) }
        val retry = processor.process(envelope())
        assertEquals(
            EnvelopeOutcome.Ack(ReceiveResult.Stored("m", startedCountdown = false)),
            retry,
            "redelivery outcome",
        )
        assertEquals(2, seen.size, "receiver calls $seen")
    }

    @Test
    fun `pruneOnStart drops guids older than 30 days and keeps the boundary`() {
        store.recordProcessed("old", now - EnvelopeProcessor.RETENTION_MS - 1, quarantined = false)
        store.recordProcessed("edge", now - EnvelopeProcessor.RETENTION_MS, quarantined = true)
        store.recordProcessed("fresh", now, quarantined = false)

        val pruned = processor.pruneOnStart()

        assertEquals(1, pruned, "pruned rows")
        assertFalse(store.isProcessed("old"), "a 30-days-and-1-ms-old guid survived")
        assertTrue(store.isProcessed("edge") && store.isProcessed("fresh"), "a guid within 30 days was pruned")
        assertEquals(30L * 24 * 60 * 60 * 1000, EnvelopeProcessor.RETENTION_MS, "retention")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val GUID = "0f9c3a52-6b1e-4d7a-9e2f-1a2b3c4d5e6f"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
    }
}
