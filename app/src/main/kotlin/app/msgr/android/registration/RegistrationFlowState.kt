package app.msgr.android.registration

import android.content.Context
import android.os.Build
import android.telephony.PhoneNumberUtils
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.net.MsgrHttp
import app.msgr.core.registration.DefaultRegistrationClient
import app.msgr.core.registration.DeviceCredentials
import app.msgr.core.registration.NewDevice
import app.msgr.core.registration.RegistrationClient
import app.msgr.core.registration.RegistrationFailure
import app.msgr.core.registration.RegistrationResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Everything the registration flow needs from outside the UI, gathered so tests can swap the network (a fake
 * client or a MockWebServer-backed MsgrHttp) without a DI framework. [persist] is DeviceCredentialStore.save.
 */
// detekt LongParameterList: each parameter is one seam the tests swap; grouping them would only nest the list.
@Suppress("LongParameterList")
class RegistrationDependencies(
    val client: RegistrationClient,
    val keys: DeviceKeyFactory,
    val isRegistered: () -> Boolean,
    val persist: (credentials: DeviceCredentials, identityKeyPair: ByteArray, registrationId: Int) -> Boolean,
    val deviceName: String = Build.MODEL,
    val clock: () -> Long = System::currentTimeMillis,
    val normalizeNumber: (number: String, countryIso: String) -> String? = PhoneNumberUtils::formatNumberToE164,
    val defaultCountryIso: String = Locale.getDefault().country.ifEmpty { "US" },
    val io: CoroutineDispatcher = Dispatchers.IO,
)

/**
 * The production wiring: the one MsgrHttp client, libsignal key generation and the Keystore-backed
 * DeviceCredentialStore, which also becomes MsgrHttp's source of the Basic credential for authenticated calls.
 */
fun defaultRegistrationDependencies(context: Context): RegistrationDependencies {
    val store = DeviceCredentialStore.get(context)
    MsgrHttp.setAuthHeaderSupplier { store.load()?.basicAuthHeader() }
    return RegistrationDependencies(
        client = DefaultRegistrationClient(MsgrHttp),
        keys = LibsignalDeviceKeyFactory,
        isRegistered = store::exists,
        persist = store::save,
    )
}

/** Where the UI should be after a registration action. */
enum class RegistrationStep { Stay, Phone, Code, Lock, Done }

/** Messages the phone screen shows; each maps to one string resource. */
enum class PhoneMessage { InvalidNumber, TooManyAttempts, StartAgain, RateLimited, Network, Unexpected }

/** Messages the code screen shows under the code field. */
enum class CodeMessage { Incorrect, Network, Unexpected }

/**
 * The phone → code → (lock) → registered state machine behind the three registration screens: a plain Compose
 * state holder (the repo has no ViewModel/DI layer). The session id and countdown deadlines survive rotation via
 * [saver]; secrets (the code, the PIN, the generated keys and password) are held in memory only.
 */
@Stable
// detekt TooManyFunctions: this class IS the phone -> code -> lock machine; splitting its transitions across
// classes would scatter one machine's invariants.
@Suppress("TooManyFunctions")
class RegistrationFlowState(
    private val deps: RegistrationDependencies,
) {
    /** True while a request is in flight; the screens disable their submit buttons. */
    var busy by mutableStateOf(false)
        private set

    var phoneMessage by mutableStateOf<PhoneMessage?>(null)
        private set

    var codeMessage by mutableStateOf<CodeMessage?>(null)
        private set

    /** Epoch ms before which "Resend code" stays disabled because the server said so (nextCodeAt). */
    var nextCodeAtMs by mutableStateOf(0L)
        private set

    /** Epoch ms before which requests are refused after a 429 (from retryAfter); 0 when not rate-limited. */
    var retryAtMs by mutableStateOf(0L)
        private set

    /** Milliseconds the registration lock still has to run, as of the last 423. */
    var lockTimeRemainingMs by mutableStateOf(0L)
        private set

    /** True after a 423 in answer to a PIN: the PIN was wrong. */
    var wrongPin by mutableStateOf(false)
        private set

    /**
     * True once PUT /verify succeeded on this session. The server then answers 409 SESSION_VERIFIED to another
     * verify or code request, so a retry after a failed POST /registration must go straight to registration.
     */
    var sessionVerified by mutableStateOf(false)
        private set

    private var sessionId: String? = null
    private var pendingKeys: NewDeviceKeys? = null

    val clock: () -> Long get() = deps.clock
    val defaultCountryIso: String get() = deps.defaultCountryIso

    /** Normalizes [number] for [countryIso], creates a session and requests the first code. */
    suspend fun submitPhone(
        number: String,
        countryIso: String,
    ): RegistrationStep {
        val e164 = deps.normalizeNumber(number.trim(), countryIso)
        if (e164 == null) {
            phoneMessage = PhoneMessage.InvalidNumber
            return RegistrationStep.Stay
        }
        return inFlight {
            when (val session = deps.client.createSession(e164)) {
                is RegistrationResult.Success -> {
                    sessionId = session.value.sessionId
                    // A new session (e.g. after Back from the code screen) starts unverified.
                    sessionVerified = false
                    nextCodeAtMs = session.value.nextCodeAtMs
                    requestCode(fromPhone = true)
                }
                is RegistrationFailure -> phoneFailure(session)
            }
        }
    }

    /**
     * "Resend code": asks for another SMS code on the current session. A no-op once the session is verified —
     * the server would answer 409 and the session (still good for POST /registration) would be thrown away.
     */
    suspend fun resendCode(): RegistrationStep {
        if (sessionVerified) return RegistrationStep.Stay
        return inFlight { requestCode(fromPhone = false) }
    }

    /**
     * Verifies [code]; on success generates this device's keys and registers it. Once the session is verified a
     * retry (after a failed registration) skips verify and only repeats POST /registration.
     */
    suspend fun submitCode(code: String): RegistrationStep {
        val id = sessionId ?: return startAgain(PhoneMessage.StartAgain)
        return inFlight {
            if (sessionVerified) {
                register(pin = null)
            } else {
                when (val verified = deps.client.verifyCode(id, code)) {
                    is RegistrationResult.Success -> {
                        sessionVerified = true
                        register(pin = null)
                    }
                    is RegistrationFailure -> codeFailure(verified)
                }
            }
        }
    }

    /** Repeats POST /registration with the registration-lock [pin]. */
    suspend fun submitPin(pin: String): RegistrationStep = inFlight { register(pin = pin) }

    /** Forgets the session (back to the phone screen). */
    fun reset() {
        sessionId = null
        pendingKeys = null
        nextCodeAtMs = 0L
        retryAtMs = 0L
        lockTimeRemainingMs = 0L
        wrongPin = false
        sessionVerified = false
        codeMessage = null
    }

    /** Clears a message once the user edits the field it was about. */
    fun clearPhoneMessage() {
        phoneMessage = null
    }

    private suspend fun inFlight(block: suspend () -> RegistrationStep): RegistrationStep {
        if (busy) return RegistrationStep.Stay
        busy = true
        return try {
            withContext(deps.io) { block() }
        } finally {
            busy = false
        }
    }

    private fun requestCode(fromPhone: Boolean): RegistrationStep {
        val id = sessionId ?: return startAgain(PhoneMessage.StartAgain)
        return when (val requested = deps.client.requestCode(id)) {
            is RegistrationResult.Success -> {
                nextCodeAtMs = requested.value.nextCodeAtMs
                retryAtMs = 0L
                codeMessage = null
                phoneMessage = null
                RegistrationStep.Code
            }
            // A 429 on the first request still has a usable session: show the code screen with the wait.
            is RegistrationFailure.RateLimited -> {
                rateLimited(requested)
                if (fromPhone) RegistrationStep.Code else RegistrationStep.Stay
            }
            is RegistrationFailure -> if (fromPhone) phoneFailure(requested) else codeFailure(requested)
        }
    }

    private fun register(pin: String?): RegistrationStep {
        val id = sessionId ?: return startAgain(PhoneMessage.StartAgain)
        // Reuse the keys from the first attempt on a PIN retry, so the identity the server sees is stable.
        val keys = pendingKeys ?: deps.keys.create().also { pendingKeys = it }
        val device =
            NewDevice(
                identityKey = keys.publicIdentityKey,
                registrationId = keys.registrationId,
                name = deps.deviceName,
                password = keys.password,
            )
        val result = deps.client.register(id, device, registrationLockPin = pin)
        // A new answer supersedes the last one: a stale "Wrong PIN" must not outlive a later network error or 429.
        wrongPin = false
        codeMessage = null
        return when (result) {
            is RegistrationResult.Success ->
                if (deps.persist(result.value, keys.identityKeyPair, keys.registrationId)) {
                    reset()
                    RegistrationStep.Done
                } else {
                    codeMessage = CodeMessage.Unexpected
                    RegistrationStep.Stay
                }
            is RegistrationFailure.RegistrationLocked -> {
                wrongPin = pin != null
                lockTimeRemainingMs = result.timeRemainingMs
                RegistrationStep.Lock
            }
            is RegistrationFailure -> codeFailure(result)
        }
    }

    private fun rateLimited(failure: RegistrationFailure.RateLimited) {
        retryAtMs = deps.clock() + failure.retryAfterSeconds * MILLIS_PER_SECOND
    }

    private fun phoneFailure(failure: RegistrationFailure): RegistrationStep {
        phoneMessage =
            when (failure) {
                RegistrationFailure.NetworkUnavailable -> PhoneMessage.Network
                RegistrationFailure.SessionBurned -> PhoneMessage.TooManyAttempts
                is RegistrationFailure.RateLimited -> {
                    rateLimited(failure)
                    PhoneMessage.RateLimited
                }
                else -> PhoneMessage.Unexpected
            }
        return RegistrationStep.Stay
    }

    private fun codeFailure(failure: RegistrationFailure): RegistrationStep = when (failure) {
        // 410: the session is burned — only a new session from the phone number can continue.
        RegistrationFailure.SessionBurned -> startAgain(PhoneMessage.TooManyAttempts)
        RegistrationFailure.SessionNotFound, RegistrationFailure.Conflict -> startAgain(PhoneMessage.StartAgain)
        is RegistrationFailure.RateLimited -> {
            rateLimited(failure)
            RegistrationStep.Stay
        }
        RegistrationFailure.IncorrectCode -> {
            codeMessage = CodeMessage.Incorrect
            RegistrationStep.Stay
        }
        RegistrationFailure.NetworkUnavailable -> {
            codeMessage = CodeMessage.Network
            RegistrationStep.Stay
        }
        else -> {
            codeMessage = CodeMessage.Unexpected
            RegistrationStep.Stay
        }
    }

    private fun startAgain(message: PhoneMessage): RegistrationStep {
        reset()
        phoneMessage = message
        return RegistrationStep.Phone
    }

    companion object {
        private const val MILLIS_PER_SECOND = 1_000L

        /** Saves the session id and deadlines across rotation; never the number, code, PIN or keys. */
        fun saver(deps: RegistrationDependencies): Saver<RegistrationFlowState, Any> = listSaver(
            save = { state ->
                listOf(
                    state.sessionId.orEmpty(),
                    state.nextCodeAtMs,
                    state.retryAtMs,
                    state.lockTimeRemainingMs,
                    state.wrongPin,
                    state.sessionVerified,
                )
            },
            restore = { saved ->
                // Read in the exact order `save` wrote.
                val slots = saved.iterator()
                RegistrationFlowState(deps).apply {
                    sessionId = (slots.next() as String).ifEmpty { null }
                    nextCodeAtMs = slots.next() as Long
                    retryAtMs = slots.next() as Long
                    lockTimeRemainingMs = slots.next() as Long
                    wrongPin = slots.next() as Boolean
                    sessionVerified = slots.next() as Boolean
                }
            },
        )
    }
}
