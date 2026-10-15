package app.msgr.android.calls

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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

    /** The MainActivity extra a call notification sets: [ACTION_ANSWER] or [ACTION_SHOW]. */
    const val EXTRA_CALL_ACTION = "app.msgr.android.extra.CALL_ACTION"
    const val ACTION_ANSWER = "answer"
    const val ACTION_SHOW = "show"

    /** The request a MainActivity launch extra names, or null for none (an unknown value opens nothing). */
    fun fromExtra(value: String?): CallRequest? = when (value) {
        ACTION_ANSWER -> CallRequest.Answer
        ACTION_SHOW -> CallRequest.Show
        else -> null
    }
}
