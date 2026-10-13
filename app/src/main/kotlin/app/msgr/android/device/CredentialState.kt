package app.msgr.android.device

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide signal that the server refused this device's credential (MSGR-3.7-ANDROID: a 401 on the WebSocket
 * upgrade), so the UI leaves the shell for the re-register screen at once instead of waiting for the next launch.
 * The durable record is [DeviceCredentialStore.markInvalid]; this only tells the running UI.
 */
object CredentialState {
    private val state = MutableStateFlow(false)

    /** True after [invalidate] until a new registration is saved. */
    val invalidated: StateFlow<Boolean> = state.asStateFlow()

    /** The credential was refused: the navigation host moves to the re-register screen. */
    fun invalidate() {
        state.value = true
    }

    /** A new registration was saved ([DeviceCredentialStore.save]). */
    fun clear() {
        state.value = false
    }
}
