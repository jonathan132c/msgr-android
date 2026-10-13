package app.msgr.core.live

import app.msgr.core.log.Logger
import app.msgr.core.messaging.EnvelopeOutcome
import app.msgr.core.messaging.IncomingEnvelope
import app.msgr.core.messaging.MailboxPage
import app.msgr.core.messaging.MessagingJson
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpTransport
import kotlinx.serialization.SerializationException
import java.io.IOException

/** How one [MailboxFetcher.drain] ended (MSGR-3.7-ANDROID); [processed] counts envelopes acked and deleted. */
sealed interface DrainResult {
    /** Envelopes handled for good. */
    val processed: Int

    /** The mailbox is empty (the last page said more == false). */
    data class Drained(
        override val processed: Int,
    ) : DrainResult

    /** The deadline passed first; the rest waits for the next wake or foreground. */
    data class BudgetExhausted(
        override val processed: Int,
    ) : DrainResult

    /** An envelope's processing threw; it was left on the server and the drain stopped after its page. */
    data class EnvelopeFailed(
        override val processed: Int,
    ) : DrainResult

    /** A request got no usable answer: [status] is the HTTP status, or null when no response arrived at all. */
    data class Failed(
        override val processed: Int,
        val status: Int?,
    ) : DrainResult
}

/**
 * The pull path (MSGR-3.7-ANDROID): GET /messages until more == false, each envelope through [processor] (the same
 * idempotent EnvelopeProcessor the socket uses) and DELETE /messages/{guid} only after it returned Ack — a 404 counts
 * as done, since the socket's ack may already have removed it. Run on every foreground before the socket connects and
 * on every FCM wake, the latter under a deadline.
 *
 * A processor that throws leaves its envelope on the server and ends the drain after the current page, so an
 * envelope that keeps failing cannot spin the loop. Never throws [IOException]: a failure is a [DrainResult.Failed].
 * Blocking; logs event names only.
 */
class MailboxFetcher(
    private val transport: HttpTransport,
    private val processor: (IncomingEnvelope) -> EnvelopeOutcome,
    private val clock: () -> Long,
    private val logger: Logger? = null,
) {
    /**
     * Drains the mailbox, stopping before the next envelope or page once [clock] passes [deadlineMs] (null = no
     * deadline). Envelopes not reached stay on the server.
     */
    // detekt ReturnCount/CyclomaticComplexMethod: each early return is one typed DrainResult; splitting the loop would
    // scatter the deadline and failure rules it exists to keep in one place.
    @Suppress("ReturnCount", "CyclomaticComplexMethod", "NestedBlockDepth")
    fun drain(deadlineMs: Long? = null): DrainResult {
        var processed = 0
        while (true) {
            if (pastDeadline(deadlineMs)) return DrainResult.BudgetExhausted(processed)
            val response =
                try {
                    transport.execute(HttpRequest(HttpMethod.GET, MESSAGES_PATH, jsonBody = null, authenticated = true))
                } catch (_: IOException) {
                    logger?.warn(TAG, "mailbox_fetch_offline")
                    return DrainResult.Failed(processed, null)
                }
            if (response.status != HTTP_OK) {
                logger?.warn(TAG, "mailbox_fetch_unexpected_status")
                return DrainResult.Failed(processed, response.status)
            }
            val page =
                try {
                    MessagingJson.decodeFromString<MailboxPage>(response.body)
                } catch (_: SerializationException) {
                    logger?.warn(TAG, "mailbox_page_malformed")
                    return DrainResult.Failed(processed, response.status)
                } catch (_: IllegalArgumentException) {
                    logger?.warn(TAG, "mailbox_page_malformed")
                    return DrainResult.Failed(processed, response.status)
                }
            var failed = false
            for (wire in page.messages) {
                if (pastDeadline(deadlineMs)) return DrainResult.BudgetExhausted(processed)
                val envelope = wire.toIncoming()
                val outcome =
                    try {
                        processor(envelope)
                    } catch (
                        // detekt TooGenericExceptionCaught: any processing failure leaves the envelope for a later
                        // drain; it must never escape the pull loop.
                        @Suppress("TooGenericExceptionCaught") e: Exception,
                    ) {
                        logger?.error(TAG, "envelope_process_failed", e)
                        failed = true
                        continue
                    }
                when (outcome) {
                    is EnvelopeOutcome.Ack -> {
                        val deleted = delete(envelope.guid)
                        if (deleted != null) return DrainResult.Failed(processed, deleted.takeIf { it > 0 })
                    }
                }
                processed++
            }
            if (failed) return DrainResult.EnvelopeFailed(processed)
            if (!page.more) return DrainResult.Drained(processed)
        }
    }

    /** DELETE /messages/{guid}: null when it is gone (200, or 404 = already acked), else the status (0 = offline). */
    private fun delete(guid: String): Int? {
        val response =
            try {
                transport.execute(
                    HttpRequest(HttpMethod.DELETE, "$MESSAGES_PATH/$guid", jsonBody = null, authenticated = true),
                )
            } catch (_: IOException) {
                logger?.warn(TAG, "mailbox_delete_offline")
                return 0
            }
        return when (response.status) {
            HTTP_OK, HTTP_NO_CONTENT, HTTP_NOT_FOUND -> null
            else -> {
                logger?.warn(TAG, "mailbox_delete_unexpected_status")
                response.status
            }
        }
    }

    private fun pastDeadline(deadlineMs: Long?): Boolean = deadlineMs != null && clock() >= deadlineMs

    private companion object {
        const val TAG = "msgr.mailbox"
        const val MESSAGES_PATH = "/messages"
        const val HTTP_OK = 200
        const val HTTP_NO_CONTENT = 204
        const val HTTP_NOT_FOUND = 404
    }
}
