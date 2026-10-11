package app.msgr.core.privacy

import app.msgr.core.settings.PrivacySettings
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** read_receipts / typing_indicators gate only what is SENT; incoming receipts always apply (MSGR-3.8-ANDROID). */
class ReceiptTypingPolicyTest {
    private val ts = 1_700_000_123_456L
    private val receiptsOff = PrivacySettings(readReceipts = false)
    private val typingOff = PrivacySettings(typingIndicators = false)

    @Test
    fun `read receipts off - a displayed text still gets its delivery receipt and no read receipt`() {
        val receipts = ReceiptTypingPolicy.receiptsForIncomingText(ts, displayed = true, settings = receiptsOff)

        assertEquals(listOf(OutgoingReceipt(ReceiptType.Delivery, listOf(ts))), receipts, "receipts $receipts")
        assertTrue(receipts.none { it.type.wireName == "read" }, "a read receipt was produced: $receipts")
    }

    @Test
    fun `read receipts on - a displayed text gets delivery then read`() {
        val receipts =
            ReceiptTypingPolicy.receiptsForIncomingText(ts, displayed = true, settings = PrivacySettings.DEFAULTS)

        assertEquals(
            listOf(OutgoingReceipt(ReceiptType.Delivery, listOf(ts)), OutgoingReceipt(ReceiptType.Read, listOf(ts))),
            receipts,
            "receipts $receipts",
        )
    }

    @Test
    fun `read receipts on - a text not yet displayed gets only the delivery receipt`() {
        val receipts =
            ReceiptTypingPolicy.receiptsForIncomingText(ts, displayed = false, settings = PrivacySettings.DEFAULTS)

        assertEquals(listOf(ReceiptType.Delivery), receipts.map { it.type }, "receipts $receipts")
    }

    @Test
    fun `the receipt wire names are delivery and read`() {
        val names = ReceiptType.entries.map { it.wireName }
        assertEquals(listOf("delivery", "read"), names, "wire names $names")
    }

    @Test
    fun `typing indicators off - keystrokes produce no typing content`() {
        val keystrokes = List(5) { TypingAction.Started } + TypingAction.Stopped

        val sent = keystrokes.mapNotNull { ReceiptTypingPolicy.typingToSend(it, typingOff) }

        assertEquals(emptyList<TypingAction>(), sent, "typing content sent with typing off: $sent")
    }

    @Test
    fun `typing indicators on - started and stopped pass through`() {
        val sent =
            listOf(TypingAction.Started, TypingAction.Stopped).map {
                ReceiptTypingPolicy.typingToSend(it, PrivacySettings.DEFAULTS)
            }

        assertEquals(listOf(TypingAction.Started, TypingAction.Stopped), sent, "typing content $sent")
    }

    @Test
    fun `an incoming read receipt still moves the outgoing row to read with read receipts off`() {
        // The policy takes no settings here by design: the peer's receipt is rendered whatever ours says.
        val status = ReceiptTypingPolicy.statusAfterReceipt(OutgoingStatus.Delivered, ReceiptType.Read)
        assertEquals(OutgoingStatus.Read, status, "Delivered + read receipt -> $status")

        val fromSent = ReceiptTypingPolicy.statusAfterReceipt(OutgoingStatus.Sent, ReceiptType.Read)
        assertEquals(OutgoingStatus.Read, fromSent, "Sent + read receipt -> $fromSent")
    }

    @Test
    fun `a receipt never moves a row backwards and never revives a failed one`() {
        val afterRead = ReceiptTypingPolicy.statusAfterReceipt(OutgoingStatus.Read, ReceiptType.Delivery)
        assertEquals(OutgoingStatus.Read, afterRead, "Read + delivery receipt -> $afterRead")

        val delivered = ReceiptTypingPolicy.statusAfterReceipt(OutgoingStatus.Sent, ReceiptType.Delivery)
        assertEquals(OutgoingStatus.Delivered, delivered, "Sent + delivery receipt -> $delivered")

        val failed = ReceiptTypingPolicy.statusAfterReceipt(OutgoingStatus.Failed, ReceiptType.Read)
        assertEquals(OutgoingStatus.Failed, failed, "Failed + read receipt -> $failed")
    }
}
