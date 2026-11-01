package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.contacts.ContactsPermissionRequester
import app.msgr.android.ui.onboarding.OnboardingEffects
import app.msgr.android.ui.onboarding.OnboardingRoute
import app.msgr.android.ui.onboarding.OnboardingTags
import app.msgr.android.ui.onboarding.OnboardingUsernameScreen
import app.msgr.android.ui.onboarding.OnboardingUsernameState
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.onboarding.UsernameCheck
import app.msgr.core.username.UsernameClient
import app.msgr.core.username.UsernameReservation
import app.msgr.core.username.UsernameResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * MSGR-3.17-ANDROID's screens and route over recording seams: the username step's Next gating and missing Skip on the
 * stateless screen, and — through [OnboardingRoute] with a fake username client — that READ_CONTACTS is asked ONLY by
 * "Find contacts" (never by Skip), that a grant starts discovery and completes, and that a denial says so and stays.
 */
@RunWith(AndroidJUnit4::class)
class OnboardingScreenTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule(onboarded = false))
            .around(FreshMsgrDbRule())
            .around(compose)

    private val asks = AtomicInteger()
    private val discoveries = AtomicInteger()
    private val completions = AtomicInteger()
    private val completed = AtomicBoolean(false)

    /** Every nickname is available as <nickname>.42; confirm returns the reserved username. */
    private val client =
        object : UsernameClient {
            override fun reserve(nickname: String) = UsernameResult.Success(UsernameReservation(nickname, "$nickname.42", "t"))

            override fun confirm(reservation: UsernameReservation) = UsernameResult.Success(reservation.username)

            override fun delete() = UsernameResult.Success(Unit)

            override fun resolve(username: String) = UsernameResult.Success(null)
        }

    private fun requester(granted: Boolean): ContactsPermissionRequester = { onResult ->
        remember {
            {
                asks.incrementAndGet()
                onResult(granted)
            }
        }
    }

    private fun startRoute(granted: Boolean) {
        val effects =
            OnboardingEffects(
                startDiscovery = { discoveries.incrementAndGet() },
                publishName = { _, _ -> true },
                markComplete = { completions.incrementAndGet() },
            )
        compose.setContent {
            MsgrTheme {
                OnboardingRoute(
                    onComplete = { completed.set(true) },
                    client = client,
                    requestPermission = requester(granted),
                    effects = effects,
                )
            }
        }
        compose.awaitNode(hasTestTag(OnboardingTags.USERNAME_STEP))
        compose.onNodeWithTag(OnboardingTags.USERNAME_FIELD).performTextInput("rowan")
        compose.awaitNode(hasTestTag(OnboardingTags.USERNAME_STATUS) and hasText("rowan.42 is available"))
        compose.onNodeWithTag(OnboardingTags.NEXT).performScrollTo().performClick()
        compose.awaitNode(hasTestTag(OnboardingTags.PROFILE_STEP))
        compose.onNodeWithTag(OnboardingTags.SKIP).performScrollTo().performClick()
        compose.awaitNode(hasTestTag(OnboardingTags.CONTACTS_STEP))
        assertEquals("READ_CONTACTS asked before the contacts step's action", 0, asks.get())
    }

    @Test
    fun theUsernameStepHasNoSkipAndNextFollowsTheCheck() {
        val state = mutableStateOf(OnboardingUsernameState("", UsernameCheck.Empty))
        compose.setContent { MsgrTheme { OnboardingUsernameScreen(state = state.value, onInput = {}, onNext = {}) } }

        compose.onNodeWithTag(OnboardingTags.NEXT).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag(OnboardingTags.SKIP).assertDoesNotExist()

        val available = UsernameCheck.Available(UsernameReservation("rowan", "rowan.42", "t"))
        compose.runOnUiThread { state.value = OnboardingUsernameState("rowan", available) }
        compose.onNodeWithTag(OnboardingTags.NEXT).performScrollTo().assertIsEnabled()
        compose.onNodeWithTag(OnboardingTags.SKIP).assertDoesNotExist()

        compose.runOnUiThread { state.value = OnboardingUsernameState("taken", UsernameCheck.Unavailable) }
        compose.onNodeWithTag(OnboardingTags.NEXT).performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun skipOnFindContactsCompletesWithoutAskingForContacts() {
        startRoute(granted = true)
        compose.onNodeWithTag(OnboardingTags.SKIP).performScrollTo().performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { completed.get() }

        assertEquals("READ_CONTACTS requests", 0, asks.get())
        assertEquals("discovery runs", 0, discoveries.get())
        assertEquals("completion records", 1, completions.get())
    }

    @Test
    fun findContactsAsksOnceAndAGrantStartsDiscoveryAndCompletes() {
        startRoute(granted = true)
        compose.onNodeWithTag(OnboardingTags.CONTACTS_FIND).performScrollTo().performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { completed.get() }

        assertEquals("READ_CONTACTS requests", 1, asks.get())
        assertEquals("discovery runs", 1, discoveries.get())
        assertEquals("completion records", 1, completions.get())
    }

    @Test
    fun aDeniedFindContactsSaysSoAndLeavesSkip() {
        startRoute(granted = false)
        compose.onNodeWithTag(OnboardingTags.CONTACTS_FIND).performScrollTo().performClick()
        compose.awaitNode(hasTestTag(OnboardingTags.NOTICE) and hasText("Contacts access was not allowed", substring = true))

        assertEquals("READ_CONTACTS requests", 1, asks.get())
        assertEquals("discovery runs", 0, discoveries.get())
        assertTrue("completed after a denial", !completed.get() && completions.get() == 0)
        compose.onNodeWithTag(OnboardingTags.SKIP).performScrollTo().assertIsEnabled()
    }
}
