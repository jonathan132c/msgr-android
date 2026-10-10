package app.msgr.android

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.privacy.PrivacyTags
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-3.8-ANDROID: the Registration lock PIN row against a TLS MockWebServer. On asks for the PIN twice and sends
 * exactly one authenticated PUT /v1/accounts/registration-lock {"pin":"2468"}, then reads "On"; Off sends exactly one
 * DELETE and reads "Off".
 */
@RunWith(AndroidJUnit4::class)
class RegistrationLockPinTest {
    private val compose = createEmptyComposeRule()

    private val server =
        TlsRegistrationServer(
            mapOf(
                "PUT /accounts/registration-lock" to MockResponse().setResponseCode(204),
                "DELETE /accounts/registration-lock" to MockResponse().setResponseCode(204),
            ),
        )

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshMsgrDbRule())
            .around(server)
            .around(AppLockRule())
            .around(compose)

    private fun lockRequests(method: String): List<RecordedRequest> = server.recorded.filter {
        it.method == method && it.path == "/v1/accounts/registration-lock"
    }

    @Test
    fun onSendsOnePutWithThePinAndOffSendsOneDelete() {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.openPrivacy()
            compose.awaitNode(hasTestTag(PrivacyTags.REGISTRATION_LOCK) and hasText("Off"))

            compose.tapPrivacyRow(PrivacyTags.REGISTRATION_LOCK)
            compose.awaitNode(hasTestTag(PrivacyTags.PIN_FIRST))
            compose.onNode(hasTestTag(PrivacyTags.PIN_FIRST)).performTextInput("2468")
            compose.onNode(hasTestTag(PrivacyTags.PIN_SECOND)).performTextInput("2468")
            compose.onNode(hasTestTag(PrivacyTags.PIN_CONFIRM)).performClick()
            compose.awaitNode(hasTestTag(PrivacyTags.REGISTRATION_LOCK) and hasText("On"))

            val puts = lockRequests("PUT")
            assertEquals("PUT requests: $puts", 1, puts.size)
            val put = puts.single()
            assertEquals("PUT body", """{"pin":"2468"}""", put.body.readUtf8())
            val putAuth = put.getHeader("Authorization")?.startsWith("Basic ") == true
            assertTrue("PUT not authenticated: ${put.headers.names()}", putAuth)

            compose.tapPrivacyRow(PrivacyTags.REGISTRATION_LOCK)
            compose.awaitNode(hasTestTag(PrivacyTags.REGISTRATION_LOCK) and hasText("Off"))

            val deletes = lockRequests("DELETE")
            assertEquals("DELETE requests: $deletes", 1, deletes.size)
            val deleteAuth = deletes.single().getHeader("Authorization")?.startsWith("Basic ") == true
            assertTrue("DELETE not authenticated: ${deletes.single().headers.names()}", deleteAuth)
            assertEquals("PUT requests after Off: ${lockRequests("PUT")}", 1, lockRequests("PUT").size)
        }
    }
}
