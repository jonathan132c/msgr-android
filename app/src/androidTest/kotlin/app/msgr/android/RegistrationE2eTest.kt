package app.msgr.android

import android.os.Build
import android.util.Base64
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.ui.onboarding.OnboardingTags
import app.msgr.android.ui.registration.RegistrationTags
import okhttp3.mockwebserver.MockResponse
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File

/**
 * The whole registration through the real app wiring — MainActivity, MsgrHttp, libsignal key generation and the
 * Keystore-backed DeviceCredentialStore — against a TLS MockWebServer, then proves the credential is not on disk in
 * plaintext and that the Basic header is built from exactly what the server was sent.
 */
@RunWith(AndroidJUnit4::class)
class RegistrationE2eTest {
    private val server =
        TlsRegistrationServer(
            mapOf(
                HappyRoutes.CREATE to json("""{"sessionId":"$SESSION_ID","nextCodeAt":0}"""),
                HappyRoutes.CODE to json("""{"nextCodeAt":0}"""),
                HappyRoutes.VERIFY to json("""{"verified":true}"""),
                HappyRoutes.REGISTER to json("""{"aci":"$SERVED_ACI","deviceId":1}"""),
            ),
        )
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(NoCredentialsRule()).around(server).around(compose)

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    @Test
    fun registrationStoresTheCredentialEncryptedAndBuildsTheBasicHeaderFromIt() {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(field(RegistrationTags.PHONE_FIELD))
            compose.onNode(field(RegistrationTags.PHONE_FIELD)).performTextInput(TEST_NUMBER)
            compose.onNode(hasText("Continue")).performClick()

            compose.awaitNode(field(RegistrationTags.CODE_FIELD))
            compose.onNode(field(RegistrationTags.CODE_FIELD)).performTextInput("123456")
            compose.onNode(hasText("Verify")).performClick()

            // Registration ends on the restore offer (MSGR-9.2-ANDROID), then — the new account has no username — the
            // onboarding flow's username step (MSGR-3.17-ANDROID); its arrival is the signal that the credential was
            // persisted.
            compose.skipRestoreOffer()
            compose.awaitNode(hasTestTag(OnboardingTags.USERNAME_STEP))
            compose.onNode(heading("Chats")).assertDoesNotExist()
        }

        val bodies = server.recorded.associate { "${it.method} ${it.path}" to it.body.readUtf8() }
        assertEquals("sent: ${bodies.keys}", """{"number":"$TEST_NUMBER"}""", bodies["POST /v1/registration/session"])
        assertEquals("""{"code":"123456"}""", bodies["PUT /v1/registration/session/$SESSION_ID/verify"])
        val register = JSONObject(checkNotNull(bodies["POST /v1/registration"]) { "no POST /registration in ${bodies.keys}" })
        assertFalse("registrationLock must be omitted: $register", register.has("registrationLock"))
        assertEquals(Build.MODEL, register.getJSONObject("device").getString("name"))
        val sentPassword = register.getJSONObject("device").getString("password")

        val credentials = checkNotNull(credentialStore().load()) { "no credential stored after registration" }
        assertEquals(SERVED_ACI, credentials.aci)
        assertEquals(1, credentials.deviceId)
        assertEquals("stored password differs from the one registered", sentPassword, credentials.password)
        assertTrue("password too short: ${credentials.password.length}", credentials.password.length >= MIN_PASSWORD_CHARS)

        val expectedHeader =
            "Basic " + Base64.encodeToString("$SERVED_ACI.1:${credentials.password}".toByteArray(), Base64.NO_WRAP)
        assertEquals(expectedHeader, credentials.basicAuthHeader())

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefsDir = File(context.applicationInfo.dataDir, "shared_prefs")
        val files = prefsDir.walk().filter { it.isFile }.toList()
        // Pins the scan to the real file: an empty or misnamed directory must not pass vacuously.
        assertTrue(
            "no ${DeviceCredentialStore.PREFS_NAME}.xml among ${files.map { it.name }}",
            files.any { it.name == "${DeviceCredentialStore.PREFS_NAME}.xml" },
        )
        files.forEach { file ->
            val bytes = String(file.readBytes(), Charsets.ISO_8859_1)
            assertFalse("${file.name} contains the device password in plaintext", bytes.contains(credentials.password))
            assertFalse("${file.name} contains the aci in plaintext", bytes.contains(SERVED_ACI))
        }
    }

    private companion object {
        /** 32 random bytes in unpadded base64url are 43 characters. */
        const val MIN_PASSWORD_CHARS = 43
    }
}
