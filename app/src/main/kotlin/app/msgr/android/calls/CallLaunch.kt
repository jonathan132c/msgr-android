package app.msgr.android.calls

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest
import java.security.SecureRandom

/** What the call screen was opened to do (MSGR-8.2-ANDROID); it asks for the microphone (and camera) first. */
sealed interface CallRequest {
    /** Place a call to [peerAci] (the conversation header's "Voice call" / "Video call"). */
    data class Outgoing(
        val peerAci: String,
        val video: Boolean,
    ) : CallRequest

    /** Answer the ringing call (the notification's Answer action). */
    data object Answer : CallRequest

    /** Just show the current call (the full-screen intent, the ongoing-call notification). */
    data object Show : CallRequest
}

/**
 * The call screen's pending request (MSGR-8.2-ANDROID), shaped like PendingOpen: the conversation header, MainActivity
 * (a notification's Answer or full-screen intent) and the service record a request; the shell navigates to the call
 * screen, which carries it out once the runtime is ready and [consume]s it.
 */
object CallLaunch {
    private val pending = MutableStateFlow<CallRequest?>(null)
    private val pip = MutableStateFlow(false)

    /** True while MainActivity is in picture-in-picture ("Minimize call"): the call screen draws only its tiles. */
    val pictureInPicture: StateFlow<Boolean> = pip.asStateFlow()

    /** MainActivity entered or left picture-in-picture. */
    fun setPictureInPicture(on: Boolean) {
        pip.value = on
    }

    /** The request waiting for the call screen, or null. */
    val request: StateFlow<CallRequest?> = pending.asStateFlow()

    /** Asks the shell to open the call screen for [request]. */
    fun request(request: CallRequest) {
        pending.value = request
    }

    /** The call screen carried [request] out; a newer request is kept. */
    fun consume(request: CallRequest) {
        pending.compareAndSet(request, null)
    }

    /**
     * The call a waiting Answer was for has ended, or a new call rings: that Answer names no call, so it is dropped
     * rather than left to answer a later call (for example one ringing when the user finally unlocks the app). Any
     * other request is kept.
     */
    fun dropAnswer() {
        pending.compareAndSet(CallRequest.Answer, null)
    }

    /** The MainActivity extra a call notification sets: [ACTION_ANSWER] or [ACTION_SHOW]. */
    const val EXTRA_CALL_ACTION = "app.msgr.android.extra.CALL_ACTION"

    /** The extra carrying [answerToken] beside [ACTION_ANSWER]; only the app's own Answer PendingIntent holds it. */
    const val EXTRA_CALL_TOKEN = "app.msgr.android.extra.CALL_TOKEN"
    const val ACTION_ANSWER = "answer"
    const val ACTION_SHOW = "show"

    /**
     * A per-process secret (32 random bytes, hex) that the ringing notification's immutable Answer PendingIntent
     * carries. MainActivity is the exported launcher, so any app can send it [EXTRA_CALL_ACTION]; without this token an
     * outside sender could answer a ringing call and stream the microphone and camera to the caller.
     */
    val answerToken: String =
        ByteArray(TOKEN_BYTES).also(SecureRandom()::nextBytes).joinToString("") { byte ->
            (byte.toInt() and BYTE_MASK).toString(HEX).padStart(2, '0')
        }

    /**
     * The request a MainActivity launch extra names, or null for none (an unknown value opens nothing). Answer is
     * honoured only with [token] equal to [answerToken]; any other answer extra just shows the call screen, where the
     * user taps Answer. An intent replayed [fromHistory] (FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY: the Answer PendingIntent
     * became a task's base intent and the user reopened that task from Recents while the process, and its token, lived
     * on) names nothing: its Answer names no call and would otherwise answer whichever call rings now.
     */
    fun fromExtra(
        value: String?,
        token: String? = null,
        fromHistory: Boolean = false,
    ): CallRequest? = when {
        fromHistory -> null
        value == ACTION_ANSWER -> if (trusted(token)) CallRequest.Answer else CallRequest.Show
        value == ACTION_SHOW -> CallRequest.Show
        else -> null
    }

    private fun trusted(token: String?): Boolean {
        val given = token ?: return false
        return MessageDigest.isEqual(given.toByteArray(), answerToken.toByteArray())
    }

    private const val TOKEN_BYTES = 32
    private const val BYTE_MASK = 0xff
    private const val HEX = 16
}
