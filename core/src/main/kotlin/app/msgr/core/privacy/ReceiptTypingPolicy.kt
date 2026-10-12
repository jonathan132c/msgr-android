package app.msgr.core.privacy

import app.msgr.core.settings.PrivacySettings

/** The two receipt kinds msgr sends (MSGR-3.8-ANDROID); [wireName] is the receipt content's `type`. */
enum class ReceiptType(
    val wireName: String,
) {
    Delivery("delivery"),
    Read("read"),
}

/** One receipt to send: its [type] and the sent-timestamps of the messages it acknowledges. */
data class OutgoingReceipt(
    val type: ReceiptType,
    val timestamps: List<Long>,
)

/** What the composer reports about typing. */
enum class TypingAction { Started, Stopped }

/** The delivery state of a message this device sent, in the order it can only move forward through. */
enum class OutgoingStatus { Sending, Sent, Delivered, Read, Failed }

/**
 * How the read_receipts and typing_indicators settings gate what this device SENDS (MSGR-3.8-ANDROID). Pure and
 * wire-neutral: MSGR-3.6-ANDROID's MessageReceiver/MessageSender call it and build the content from the answer.
 * Incoming receipts and typing indicators are always rendered — the settings only ever suppress outgoing ones.
 */
object ReceiptTypingPolicy {
    /**
     * The receipts to send for an incoming text sent at [timestamp]: the delivery receipt always, plus a read receipt
     * only when it was [displayed] and read_receipts is on.
     */
    fun receiptsForIncomingText(
        timestamp: Long,
        displayed: Boolean,
        settings: PrivacySettings,
    ): List<OutgoingReceipt> = buildList {
        add(OutgoingReceipt(ReceiptType.Delivery, listOf(timestamp)))
        if (displayed && settings.readReceipts) add(OutgoingReceipt(ReceiptType.Read, listOf(timestamp)))
    }

    /** The typing content to send for [action], or null (send nothing) when typing_indicators is off. */
    fun typingToSend(
        action: TypingAction,
        settings: PrivacySettings,
    ): TypingAction? = action.takeIf { settings.typingIndicators }

    /**
     * The status of an outgoing message after [receipt] arrives. Ignores the settings (turning read receipts off
     * never hides the peer's), only ever moves forward, and leaves a Failed message failed.
     */
    fun statusAfterReceipt(
        current: OutgoingStatus,
        receipt: ReceiptType,
    ): OutgoingStatus {
        val reached =
            when (receipt) {
                ReceiptType.Delivery -> OutgoingStatus.Delivered
                ReceiptType.Read -> OutgoingStatus.Read
            }
        return if (current == OutgoingStatus.Failed || current.ordinal >= reached.ordinal) current else reached
    }
}
