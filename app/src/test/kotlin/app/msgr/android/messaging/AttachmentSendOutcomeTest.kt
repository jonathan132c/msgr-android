package app.msgr.android.messaging

import app.msgr.core.groups.AttachmentDelivered
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-6.14-ANDROID: what the composer is told about a delivered attachment send. A group batch the relay took reads
 * like a queued 1:1 message (the outgoing tone plays); a group send that failed or was refused is Failed — never
 * reported as sent.
 */
class AttachmentSendOutcomeTest {
    @Test
    fun `a queued 1 to 1 message and a sent group batch are Queued, a failed or refused group send is Failed`() {
        val outcomes = AttachmentDelivered.entries.associateWith { it.toSendOutcome() }

        assertEquals(
            mapOf(
                AttachmentDelivered.Queued to AttachmentSendOutcome.Queued,
                AttachmentDelivered.Sent to AttachmentSendOutcome.Queued,
                AttachmentDelivered.Failed to AttachmentSendOutcome.Failed,
                AttachmentDelivered.Refused to AttachmentSendOutcome.Failed,
            ),
            outcomes,
            "outcomes: $outcomes",
        )
    }
}
