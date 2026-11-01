package app.msgr.core.onboarding

import app.msgr.core.username.UsernameFailure
import app.msgr.core.username.UsernameReservation
import app.msgr.core.username.UsernameResult
import app.msgr.core.username.UsernameRules

/** The onboarding steps after registration (MSGR-3.17-ANDROID), in the order they are shown. */
enum class OnboardingStep {
    /** Choose a unique username; the one step that cannot be skipped. */
    Username,

    /** Profile setup: a display name. Skippable. */
    Profile,

    /** Find contacts: the explicit READ_CONTACTS ask. Skippable. */
    Contacts,
}

/**
 * Where the username step stands with the typed nickname: nothing typed, a nickname the local rule refuses, a server
 * check in flight, a live reservation (the only state that enables Next), the server saying no discriminator is free
 * or the nickname is refused, or a check that got no usable answer (offline, 5xx, rate limited).
 */
sealed interface UsernameCheck {
    /** The field is empty. */
    data object Empty : UsernameCheck

    /** The typed text is not a nickname ([UsernameRules.checkNickname] refuses it); no request is sent. */
    data object Invalid : UsernameCheck

    /** PUT /accounts/username/reserve for [nickname] (already folded) is in flight or about to be sent. */
    data class Checking(
        val nickname: String,
    ) : UsernameCheck

    /** The server reserved [reservation]: the username is available, and Next will confirm exactly this one. */
    data class Available(
        val reservation: UsernameReservation,
    ) : UsernameCheck

    /** The server reports the nickname unavailable: 409 (no discriminator free) or 422 (refused). */
    data object Unavailable : UsernameCheck

    /** No usable answer arrived; availability is unknown, so Next stays off. */
    data object Failed : UsernameCheck
}

/**
 * The onboarding rules (MSGR-3.17-ANDROID), pure so they test on the JVM: who enters onboarding at launch, the step
 * order and which steps may be skipped, and the username step's availability state machine over
 * [app.msgr.core.username.UsernameClient.reserve]. The server has no read-only availability route, so "available"
 * means a reserve succeeded; that reservation is what Next confirms.
 */
object OnboardingRules {
    /**
     * Whether launch enters onboarding instead of the main screen: only a registered account that has no username
     * AND has not completed onboarding on this registration. A username already set always goes straight to main;
     * a completed onboarding does too, even if the username was deleted later in Settings.
     */
    fun entersOnboarding(
        username: String?,
        completed: Boolean,
    ): Boolean = username.isNullOrEmpty() && !completed

    /** The first step shown. */
    val FIRST: OnboardingStep = OnboardingStep.Username

    /** Whether [step] offers Skip: every step except the username step. */
    fun canSkip(step: OnboardingStep): Boolean = step != OnboardingStep.Username

    /** The step after [step], or null when [step] is the last and finishing it completes onboarding. */
    fun next(step: OnboardingStep): OnboardingStep? = OnboardingStep.entries.getOrNull(step.ordinal + 1)

    /** The state after the field changed to [input]: any edit discards the previous check's answer. */
    fun onInput(input: String): UsernameCheck = when {
        input.isEmpty() -> UsernameCheck.Empty
        else -> UsernameRules.checkNickname(input)?.let(UsernameCheck::Checking) ?: UsernameCheck.Invalid
    }

    /**
     * The state after a reserve for [nickname] answered [result] while the field was in [current]. An answer for a
     * nickname the field no longer holds is stale and changes nothing, so a slow reply can never enable Next for text
     * the user has since edited.
     */
    fun onReserved(
        current: UsernameCheck,
        nickname: String,
        result: UsernameResult<UsernameReservation>,
    ): UsernameCheck {
        if (current != UsernameCheck.Checking(nickname)) return current
        return when (result) {
            is UsernameResult.Success -> UsernameCheck.Available(result.value)
            UsernameFailure.NoDiscriminatorFree, UsernameFailure.InvalidNickname -> UsernameCheck.Unavailable
            is UsernameFailure -> UsernameCheck.Failed
        }
    }

    /** Next on the username step: enabled only for a confirmed-available username and while nothing is in flight. */
    fun nextEnabled(
        check: UsernameCheck,
        busy: Boolean,
    ): Boolean = check is UsernameCheck.Available && !busy

    /**
     * The state after confirming [check]'s reservation failed with [failure]: the server says it is no longer
     * available (taken meanwhile, or lapsed past the client's one automatic re-reserve) → [UsernameCheck.Unavailable];
     * a transport failure keeps the reservation so Next can be tried again.
     */
    fun onConfirmFailed(
        check: UsernameCheck,
        failure: UsernameFailure,
    ): UsernameCheck = when (failure) {
        UsernameFailure.NoDiscriminatorFree,
        UsernameFailure.InvalidNickname,
        UsernameFailure.ReservationExpired,
        -> UsernameCheck.Unavailable
        else -> check
    }
}
