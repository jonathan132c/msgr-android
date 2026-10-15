package app.msgr.core.calls

import app.msgr.core.content.Content
import app.msgr.core.log.Logger
import app.msgr.core.messaging.ContentSender
import app.msgr.core.messaging.SendResult

/**
 * Sends call signaling through the existing 1:1 session (MSGR-8.2-ANDROID): each [Content.Call] goes through
 * [ContentSender] — MessageSender encrypts it with libsignal per device of the peer and tags the envelope `call` — so
 * the SDP and its DTLS fingerprint only ever leave this device inside the Signal ciphertext and the relay cannot
 * swap the media keys. Never queued in the outbox: signaling is useless late, so a failed send is reported, not
 * retried.
 *
 * Blocking and NOT thread-safe, like MessageSender: :app runs [send] under the one protocol lock.
 */
class CallSignaling(
    private val sender: ContentSender,
    private val clock: () -> Long,
    private val logger: Logger? = null,
) {
    /** Encrypts and posts [call] to every device of [peerAci]; the [SendResult] says whether it went out. */
    fun send(
        peerAci: String,
        call: Content.Call,
    ): SendResult {
        val result = sender.send(peerAci, call, clock())
        if (result != SendResult.Sent) logger?.warn(TAG, "call_signal_send_failed")
        return result
    }

    private companion object {
        const val TAG = "msgr.call"
    }
}
