package app.msgr.android

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.onboarding.OnboardingTags
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-3.17-ANDROID end to end through MainActivity, the real launch gate, msgr.db and msgr.device, against the
 * stubbed username API ([OnboardingRelayRule], TLS, both availability answers). The seeded account is registered but
 * has NOT finished onboarding. Each AC's observable is asserted on its own signal: which screen composed (tags and the
 * "Chats" heading, present AND absent), Next's semantic enabled state, Skip's measured height, what msgr.db/msgr.device
 * hold, and which requests the relay did and did not receive. Every wait is bounded.
 */
@RunWith(AndroidJUnit4::class)
class OnboardingFlowTest {
    private val compose = createEmptyComposeRule()
    private val relay = OnboardingRelayRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule(onboarded = false))
            .around(FreshMsgrDbRule())
            .around(relay)
            .around(AppLockRule())
            .around(compose)

    private val chats = heading("Chats")
    private val usernameStep = hasTestTag(OnboardingTags.USERNAME_STEP)

    private fun await(
        signal: String,
        matcher: SemanticsMatcher,
    ) {
        try {
            compose.awaitNode(matcher)
        } catch (timeout: ComposeTimeoutException) {
            throw AssertionError("$signal not shown within $ASYNC_TIMEOUT_MS ms; relay saw ${relay.onboardingTraffic()}", timeout)
        }
    }

    private fun assertAbsent(
        what: String,
        matcher: SemanticsMatcher,
    ) {
        val nodes = compose.onAllNodes(matcher).fetchSemanticsNodes()
        assertTrue("$what is composed (${nodes.size} nodes)", nodes.isEmpty())
    }

    /** Types [nickname] and waits until the availability line says [status]. */
    private fun typeAndAwait(
        nickname: String,
        status: String,
    ) {
        compose.onNodeWithTag(OnboardingTags.USERNAME_FIELD).performTextReplacement(nickname)
        await("status '$status' for '$nickname'", hasTestTag(OnboardingTags.USERNAME_STATUS) and hasText(status))
    }

    /** From the username step: rowan → available → Next, onto the profile step. */
    private fun chooseRowan() {
        await("username step", usernameStep)
        typeAndAwait("rowan", "rowan.42 is available")
        compose.onNodeWithTag(OnboardingTags.NEXT).performScrollTo().performClick()
        await("profile step", hasTestTag(OnboardingTags.PROFILE_STEP))
    }

    private fun assertSkipIsATouchTarget(step: String) {
        val height = compose.onNodeWithTag(OnboardingTags.SKIP).performScrollTo().getUnclippedBoundsInRoot().height
        assertTrue("$step Skip is $height tall, under 44dp", height >= 44.dp)
    }

    private fun skipToMain() {
        assertSkipIsATouchTarget("profile")
        compose.onNodeWithTag(OnboardingTags.SKIP).performClick()
        await("contacts step", hasTestTag(OnboardingTags.CONTACTS_STEP))
        assertSkipIsATouchTarget("find contacts")
        compose.onNodeWithTag(OnboardingTags.SKIP).performClick()
        await("main screen after onboarding", chats)
    }

    @Test
    fun aRegisteredAccountWithNoUsernameLaunchesOnTheUsernameStepWithNoSkip() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            await("username step", usernameStep)
            compose.onNodeWithTag(OnboardingTags.USERNAME_FIELD).assertIsDisplayed()
            assertAbsent("the chat list", chats)
            assertAbsent("Skip on the username step", hasTestTag(OnboardingTags.SKIP))
            var secure = false
            scenario.onActivity { secure = it.isWindowSecure() }
            assertTrue("onboarding is not FLAG_SECURE", secure)
        }
    }

    @Test
    fun anAccountWhoseUsernameIsSetLaunchesOnTheMainScreenWithNoOnboarding() {
        runBlocking { privacySettings().setUsername("rowan.42") }
        ActivityScenario.launch(MainActivity::class.java).use {
            await("main screen", chats)
            assertAbsent("an onboarding step", usernameStep)
            assertAbsent("the onboarding gate", hasTestTag(OnboardingTags.PENDING))
            assertEquals("username requests", emptyList<String>(), relay.onboardingTraffic())
        }
    }

    @Test
    fun nextIsDisabledWhileEmptyOrUnavailableAndEnabledForAnAvailableUsername() {
        ActivityScenario.launch(MainActivity::class.java).use {
            await("username step", usernameStep)
            compose.onNodeWithTag(OnboardingTags.NEXT).performScrollTo().assertIsNotEnabled()

            // Stubbed unavailable: the relay answers 409 for "taken".
            compose.onNodeWithTag(OnboardingTags.USERNAME_FIELD).performTextInput(OnboardingRelayRule.TAKEN_NICKNAME)
            val unavailable = hasText("That username is not available", substring = true)
            await("unavailable status", hasTestTag(OnboardingTags.USERNAME_STATUS) and unavailable)
            compose.onNodeWithTag(OnboardingTags.NEXT).performScrollTo().assertIsNotEnabled()

            // Stubbed available: 200 with rowan.42.
            typeAndAwait("rowan", "rowan.42 is available")
            compose.onNodeWithTag(OnboardingTags.NEXT).performScrollTo().assertIsEnabled()
            compose.onNodeWithTag(OnboardingTags.USERNAME_CHIP).assert(hasText(".42"))

            // An edit discards the answer at once: Next is off again before any new reply arrives.
            compose.onNodeWithTag(OnboardingTags.USERNAME_FIELD).performTextReplacement("rowanx")
            compose.onNodeWithTag(OnboardingTags.NEXT).performScrollTo().assertIsNotEnabled()

            val reserved = relay.requests("PUT", "/accounts/username/reserve").map { it.body.clone().readUtf8() }
            assertTrue("no reserve for taken: $reserved", reserved.any { it.contains("\"taken\"") })
            assertTrue("no reserve for rowan: $reserved", reserved.any { it.contains("\"rowan\"") })
            assertEquals("confirm before Next", 0, relay.requests("PUT", "/accounts/username/confirm").size)
        }
    }

    @Test
    fun skippingProfileAndContactsCompletesOnboardingWithOnlyTheUsername() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            chooseRowan()
            skipToMain()

            assertEquals("stored username", "rowan.42", runBlocking { privacySettings().username.first() })
            assertTrue("onboarding not recorded complete", credentialStore().onboardingComplete())
            assertEquals(
                "onboarding traffic",
                listOf("PUT /accounts/username/reserve", "PUT /accounts/username/confirm"),
                relay.onboardingTraffic(),
            )
            val contacts = targetContext().checkSelfPermission(Manifest.permission.READ_CONTACTS)
            assertEquals("READ_CONTACTS granted by Skip", PackageManager.PERMISSION_DENIED, contacts)
            // A permission dialog would take window focus from the activity; the main screen keeps it.
            var focused = false
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                scenario.onActivity { focused = it.hasWindowFocus() }
                focused
            }
        }
    }

    @Test
    fun afterSkippingThroughARelaunchWithAFreshDatabaseOpenGoesStraightToMain() {
        ActivityScenario.launch(MainActivity::class.java).use {
            chooseRowan()
            skipToMain()
        }
        relaunchLandsOnMain()
    }

    @Test
    fun afterFillingInTheProfileARelaunchGoesStraightToMain() {
        ActivityScenario.launch(MainActivity::class.java).use {
            chooseRowan()
            compose.onNodeWithTag(OnboardingTags.NEXT).performScrollTo().assertIsNotEnabled()
            compose.onNodeWithTag(OnboardingTags.PROFILE_NAME_FIELD).performTextInput("Rowan")
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                compose.onAllNodes(hasTestTag(OnboardingTags.NEXT) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag(OnboardingTags.NEXT).performScrollTo().performClick()
            await("contacts step after publishing", hasTestTag(OnboardingTags.CONTACTS_STEP))
            assertEquals("PUT /profile requests", 1, relay.requests("PUT", "/profile").size)
            compose.onNodeWithTag(OnboardingTags.SKIP).performScrollTo().performClick()
            await("main screen after onboarding", chats)
        }
        relaunchLandsOnMain()
    }

    /**
     * AC5's relaunch: the activity is gone, msgr.db is closed so the next read is a fresh open (what a new process
     * gets; ProtocolStoreRestartTest's pattern), then MainActivity launches again. Instrumentation shares the app's
     * process, so a real `am force-stop` cannot run inside this test; that step is docs/manual-tests.md's MSGR-3.17.
     */
    private fun relaunchLandsOnMain() {
        closeMsgrDb()
        val before = relay.onboardingTraffic().size
        ActivityScenario.launch(MainActivity::class.java).use {
            await("main screen after relaunch", chats)
            assertAbsent("an onboarding step after relaunch", usernameStep)
            assertEquals("username requests after relaunch", before, relay.onboardingTraffic().size)
        }
    }
}
