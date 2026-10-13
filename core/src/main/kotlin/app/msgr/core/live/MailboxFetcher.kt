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

    /**
     * The server kept claiming more without making progress (a page with no new guid), or [MAX_DRAIN_PAGES] pages were
     * read (MSGR-11.20-ANDROID); the rest waits for the socket, the next wake or the next foreground.
     */
    data class Stalled(
        override val processed: Int,
    ) : DrainResult

    /** A request got no usable answer: [status] is the HTTP status, or null when no response arrived at all. */
    data class Failed(
        override val processed: Int,
        val status: Int?,
    ) : DrainResult
}

/**
 * The most pages one [MailboxFetcher.drain] reads (MSGR-11.20-ANDROID): about 5,000 envelopes at the server's 100 per
 * page. The foreground drain runs with no deadline, so without a cap a server that never says more == false would keep
 * it (and the socket connect queued behind it) busy forever; whatever is left past the cap arrives over the socket.
 */
internal const val MAX_DRAIN_PAGES = 50

/**
 * The pull path (MSGR-3.7-ANDROID): GET /messages until more == false, each envelope through [processor] (the same
 * idempotent EnvelopeProcessor the socket uses) and DELETE /messages/{guid} only after it returned Ack — a 404 counts
 * as done, since the socket's ack may already have removed it. Run on every foreground before the socket connects and
 * on every FCM wake, the latter under a deadline.
 *
 * A processor that throws leaves its envelope on the server and ends the drain after the current page, so an
 * envelope that keeps failing cannot spin the loop. A page that claims more but brings no guid this drain has not
 * already seen, or a drain that has read [MAX_DRAIN_PAGES] pages, ends as [DrainResult.Stalled] (MSGR-11.20-ANDROID),
 * so a deadline-free foreground drain always ends. Never throws [IOException]: a failure is a [DrainResult.Failed].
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
     * deadline). Envelopes not reached stay on the server. Deadline or not, it also stops when the server makes no
     * progress or after [MAX_DRAIN_PAGES] pages ([DrainResult.Stalled]).
     */
    // detekt ReturnCount/CyclomaticComplexMethod: each early return is one typed DrainResult; splitting the loop would
    // scatter the deadline and failure rules it exists to keep in one place.
    @Suppress("ReturnCount", "CyclomaticComplexMethod", "NestedBlockDepth")
    fun drain(deadlineMs: Long? = null): DrainResult {
        var processed = 0
        val seen = HashSet<String>()
        var pages = 0
        while (true) {
            if (pastDeadline(deadlineMs)) return DrainResult.BudgetExhausted(processed)
            val page =
                when (val fetched = fetchPage()) {
                    is PageFetch.Page -> fetched.page
                    is PageFetch.Failed -> return DrainResult.Failed(processed, fetched.status)
                }
            pages++
            val fresh = page.messages.count { seen.add(it.guid) }
            if (page.more && fresh == 0) {
                logger?.warn(TAG, "mailbox_drain_no_progress")
                return DrainResult.Stalled(processed)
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
            if (pages >= MAX_DRAIN_PAGES) {
                logger?.warn(TAG, "mailbox_drain_page_cap")
                return DrainResult.Stalled(processed)
            }
        }
    }

    /** One GET /messages page, or the status it failed with (null = no response arrived at all). */
    private sealed interface PageFetch {
        data class Page(
            val page: MailboxPage,
        ) : PageFetch

        data class Failed(
            val status: Int?,
        ) : PageFetch
    }

    private fun fetchPage(): PageFetch {
        val response =
            try {
                transport.execute(HttpRequest(HttpMethod.GET, MESSAGES_PATH, jsonBody = null, authenticated = true))
            } catch (_: IOException) {
                logger?.warn(TAG, "mailbox_fetch_offline")
                null
            }
        return when {
            response == null -> PageFetch.Failed(null)
            response.status != HTTP_OK -> {
                logger?.warn(TAG, "mailbox_fetch_unexpected_status")
                PageFetch.Failed(response.status)
            }
            else -> decodePage(response.body) ?: PageFetch.Failed(response.status)
        }
    }

    private fun decodePage(body: String): PageFetch.Page? = try {
        PageFetch.Page(MessagingJson.decodeFromString<MailboxPage>(body))
    } catch (_: SerializationException) {
        logger?.warn(TAG, "mailbox_page_malformed")
        null
    } catch (_: IllegalArgumentException) {
        logger?.warn(TAG, "mailbox_page_malformed")
        null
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
