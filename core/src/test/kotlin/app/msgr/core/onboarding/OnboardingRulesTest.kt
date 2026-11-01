package app.msgr.core.onboarding

import app.msgr.core.username.UsernameFailure
import app.msgr.core.username.UsernameReservation
import app.msgr.core.username.UsernameResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The onboarding rules (MSGR-3.17-ANDROID): launch routing, step order and skips, and the availability machine. */
class OnboardingRulesTest {
    private val rowan = UsernameReservation("rowan", "rowan.42", "token-1")

    @Test
    fun `only an account with no username that has not completed onboarding enters it`() {
        val cases =
            listOf(
                Triple(null, false, true),
                Triple("", false, true),
                Triple("rowan.42", false, false),
                Triple(null, true, false),
                Triple("rowan.42", true, false),
            )
        cases.forEach { (username, completed, expected) ->
            val actual = OnboardingRules.entersOnboarding(username, completed)
            assertEquals(expected, actual, "entersOnboarding($username, $completed) -> $actual")
        }
    }

    @Test
    fun `the steps run username then profile then contacts and only the username step cannot be skipped`() {
        assertEquals(OnboardingStep.Username, OnboardingRules.FIRST, "first step")
        val order = generateSequence(OnboardingRules.FIRST, OnboardingRules::next).toList()
        assertEquals(
            listOf(OnboardingStep.Username, OnboardingStep.Profile, OnboardingStep.Contacts),
            order,
            "order $order",
        )
        assertEquals(null, OnboardingRules.next(OnboardingStep.Contacts), "after the last step")
        assertFalse(OnboardingRules.canSkip(OnboardingStep.Username), "username step skippable")
        assertTrue(OnboardingRules.canSkip(OnboardingStep.Profile), "profile step not skippable")
        assertTrue(OnboardingRules.canSkip(OnboardingStep.Contacts), "contacts step not skippable")
    }

    @Test
    fun `an empty or locally invalid field never starts a check and keeps Next off`() {
        assertEquals(UsernameCheck.Empty, OnboardingRules.onInput(""), "empty")
        listOf("ro", "9abc", "rowan!", "rowan.42").forEach { raw ->
            val check = OnboardingRules.onInput(raw)
            assertEquals(UsernameCheck.Invalid, check, "onInput('$raw') -> $check")
            assertFalse(OnboardingRules.nextEnabled(check, busy = false), "Next enabled for '$raw'")
        }
        assertEquals(UsernameCheck.Checking("rowan"), OnboardingRules.onInput(" Rowan"), "folded nickname")
        assertFalse(OnboardingRules.nextEnabled(UsernameCheck.Checking("rowan"), busy = false), "Next while checking")
    }

    @Test
    fun `an available answer enables Next and an unavailable one keeps it off`() {
        val checking = OnboardingRules.onInput("rowan")

        val available = OnboardingRules.onReserved(checking, "rowan", UsernameResult.Success(rowan))
        assertEquals(UsernameCheck.Available(rowan), available, "200 reserve")
        assertTrue(OnboardingRules.nextEnabled(available, busy = false), "Next off for an available username")
        assertFalse(OnboardingRules.nextEnabled(available, busy = true), "Next on while confirming")

        listOf(UsernameFailure.NoDiscriminatorFree, UsernameFailure.InvalidNickname).forEach { failure ->
            val taken = OnboardingRules.onReserved(checking, "rowan", failure)
            assertEquals(UsernameCheck.Unavailable, taken, "$failure -> $taken")
            assertFalse(OnboardingRules.nextEnabled(taken, busy = false), "Next on after $failure")
        }
        listOf(UsernameFailure.NetworkUnavailable, UsernameFailure.RateLimited, UsernameFailure.Unexpected(500))
            .forEach { failure ->
                val unknown = OnboardingRules.onReserved(checking, "rowan", failure)
                assertEquals(UsernameCheck.Failed, unknown, "$failure -> $unknown")
                assertFalse(OnboardingRules.nextEnabled(unknown, busy = false), "Next on after $failure")
            }
    }

    @Test
    fun `editing after an available answer turns Next off and a stale answer cannot turn it back on`() {
        val checking = OnboardingRules.onInput("rowan")
        val available = OnboardingRules.onReserved(checking, "rowan", UsernameResult.Success(rowan))
        assertTrue(OnboardingRules.nextEnabled(available, busy = false), "precondition: available")

        val edited = OnboardingRules.onInput("rowanx")
        assertFalse(OnboardingRules.nextEnabled(edited, busy = false), "Next on after an edit: $edited")

        // The reply for the old text arrives after the edit: ignored.
        val stale = OnboardingRules.onReserved(edited, "rowan", UsernameResult.Success(rowan))
        assertEquals(UsernameCheck.Checking("rowanx"), stale, "stale answer applied: $stale")
        assertFalse(OnboardingRules.nextEnabled(stale, busy = false), "Next on from a stale answer")
    }

    @Test
    fun `a confirm the server refuses makes the username unavailable and a transport failure keeps it`() {
        val available = UsernameCheck.Available(rowan)
        listOf(UsernameFailure.ReservationExpired, UsernameFailure.NoDiscriminatorFree).forEach { failure ->
            val after = OnboardingRules.onConfirmFailed(available, failure)
            assertEquals(UsernameCheck.Unavailable, after, "$failure -> $after")
        }
        val offline = OnboardingRules.onConfirmFailed(available, UsernameFailure.NetworkUnavailable)
        assertEquals(available, offline, "offline confirm -> $offline")
    }
}
