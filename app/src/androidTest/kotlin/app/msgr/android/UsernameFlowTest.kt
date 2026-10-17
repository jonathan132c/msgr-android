package app.msgr.android

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.privacy.PrivacyTags
import app.msgr.android.ui.username.UsernameTags
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-3.9-ANDROID end to end on a registered device over a real msgr.db and a TLS MockWebServer: the Username screen
 * holds FLAG_SECURE with Block screenshots off, Copy puts a sensitive clip of exactly <base>/u/rowan.42 on the
 * clipboard, Delete sends one DELETE and the Privacy row reads "None", and the New-message sheet resolves rowan.42 to
 * its account. Every wait is bounded and waits on its own signal.
 */
@RunWith(AndroidJUnit4::class)
class UsernameFlowTest {
    private val compose = createEmptyComposeRule()

    private val server =
        TlsRegistrationServer(
            mapOf(
                "DELETE /accounts/username" to MockResponse().setResponseCode(204),
                "GET /accounts/username/$ROWAN_HASH" to
                    MockResponse().setResponseCode(200).setBody("""{"aci":"$SERVED_ACI"}"""),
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

    private val link = "${BuildConfig.MSGR_PUBLIC_BASE_URL}/u/rowan.42"

    private fun ActivityScenario<MainActivity>.secure(): Boolean {
        var secure = false
        onActivity { secure = it.isWindowSecure() }
        return secure
    }

    private fun awaitSignal(
        signal: String,
        details: () -> String,
        condition: () -> Boolean,
    ) {
        try {
            compose.waitUntil(ASYNC_TIMEOUT_MS, condition)
        } catch (timeout: ComposeTimeoutException) {
            val diagnostic = runCatching(details).getOrElse {
                "diagnostics unavailable: ${it.javaClass.simpleName}"
            }
            throw AssertionError("$signal timed out after $ASYNC_TIMEOUT_MS ms; $diagnostic", timeout)
        }
    }

    private fun ActivityScenario<MainActivity>.awaitSecure(expected: Boolean) {
        var lastSecure: Boolean? = null
        awaitSignal(
            signal = "FLAG_SECURE=$expected",
            details = { "lastSecure=$lastSecure; lifecycle=$state" },
        ) {
            secure().also { lastSecure = it } == expected
        }
    }

    private fun ActivityScenario<MainActivity>.clip(): ClipData? {
        var clip: ClipData? = null
        onActivity { clip = it.getSystemService(ClipboardManager::class.java).primaryClip }
        return clip
    }

    /** Seeds rowan.42 (Block screenshots stays at its default, off), then opens Settings → Privacy → Username. */
    private fun ActivityScenario<MainActivity>.openUsername() {
        compose.awaitNode(heading("Chats"))
        // The shell clears FLAG_SECURE once the stored block_screenshots=off is read: the flag below is the screen's.
        awaitSecure(false)
        compose.openPrivacy()
        compose.awaitNode(hasTestTag(PrivacyTags.USERNAME) and hasText("rowan.42"))
        compose.tapPrivacyRow(PrivacyTags.USERNAME)
        compose.awaitNode(heading("Username"))
    }

    @Test
    fun theScreenIsAlwaysSecureAndCopyPutsASensitiveClipOfTheLink() {
        runBlocking { privacySettings().setUsername("rowan.42") }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.openUsername()
            scenario.awaitSecure(true)
            assertEquals("block_screenshots", false, runBlocking { privacySettings().blockScreenshots.first() })

            scenario.onActivity {
                it.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("x", "before"))
            }
            compose.onNode(hasTestTag(UsernameTags.COPY)).performScrollTo().performClick()
            compose.waitUntil(ASYNC_TIMEOUT_MS) { scenario.clip()?.getItemAt(0)?.text?.toString() == link }

            val clip = scenario.clip()
            assertNotNull("no primary clip", clip)
            assertEquals("clip text", link, clip?.getItemAt(0)?.text?.toString())
            val extras = clip?.description?.extras
            assertNotNull("clip description has no extras", extras)
            assertTrue(
                "EXTRA_IS_SENSITIVE not true: ${extras?.keySet()}",
                extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true,
            )

            // Back to privacy: the row still reads the username, and the flag is released with the screen.
            compose.onNode(hasContentDescription("Back to privacy")).performScrollTo().performClick()
            compose.awaitNode(heading("Privacy"))
            compose.awaitNode(hasTestTag(PrivacyTags.USERNAME) and hasText("rowan.42"))
            scenario.awaitSecure(false)
        }
    }

    @Test
    fun deleteThroughTheDialogSendsOneDeleteAndThePrivacyRowReadsNone() {
        runBlocking { privacySettings().setUsername("rowan.42") }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.openUsername()

            compose.onNode(hasTestTag(UsernameTags.DELETE)).performScrollTo().performClick()
            compose.awaitNode(hasTestTag(UsernameTags.DELETE_CONFIRM))
            compose.onNode(hasTestTag(UsernameTags.DELETE_CONFIRM)).performClick()
            compose.awaitNoNode(hasTestTag(UsernameTags.DELETE))

            val deletes = server.recorded.filter { it.method == "DELETE" && it.path == "/v1/accounts/username" }
            assertEquals("DELETE requests: $deletes", 1, deletes.size)
            val auth = deletes.single().getHeader("Authorization")?.startsWith("Basic ") == true
            assertTrue("DELETE not authenticated", auth)
            assertEquals("stored username", null, runBlocking { privacySettings().username.first() })

            compose.onNode(hasContentDescription("Back to privacy")).performScrollTo().performClick()
            compose.awaitNode(hasTestTag(PrivacyTags.USERNAME) and hasText("None"))
        }
    }

    @Test
    fun theNewMessageSheetResolvesAUsernameAndSaysWhenNobodyHasIt() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.awaitNode(heading("Chats"))
            compose.onNode(hasContentDescription("New message")).performClick()
            compose.awaitNode(hasTestTag(ChatListTags.NEW_MESSAGE_FIELD))

            // Unknown: the server answers 404, the sheet says so and stays open.
            compose.onNode(hasTestTag(ChatListTags.NEW_MESSAGE_FIELD)).performTextInput("nobody.11")
            compose.onNode(hasText("Start chat")).performClick()
            compose.awaitNode(hasTestTag(ChatListTags.NEW_MESSAGE_PROBLEM) and hasText("No one has that username"))

            // Known, typed with capitals and a trailing space: the lookup hashes rowan.42 and opens the conversation.
            compose.onNode(hasTestTag(ChatListTags.NEW_MESSAGE_FIELD)).performTextReplacement("Rowan.42 ")
            compose.onNode(hasText("Start chat")).performClick()
            var lastConversationCount = -1
            awaitSignal(
                signal = "resolved username conversation",
                details = {
                    lookupDiagnostics(lastConversationCount, scenario)
                },
            ) {
                val rows = storedConversations()
                lastConversationCount = rows.size
                rows.any { it.peerAci == SERVED_ACI }
            }
            compose.awaitNode(hasTestTag(ChatListTags.CONVERSATION))

            val lookups =
                server.recorded.filter { it.method == "GET" && it.path.orEmpty().startsWith("/v1/accounts/username/") }
            val expected = listOf("/v1/accounts/username/$NOBODY_HASH", "/v1/accounts/username/$ROWAN_HASH")
            assertEquals("lookup paths", expected, lookups.map { it.path })
        }
    }

    private fun lookupDiagnostics(count: Int, scenario: ActivityScenario<MainActivity>): String {
        val knownPath = "/v1/accounts/username/$ROWAN_HASH"
        val unknownPath = "/v1/accounts/username/$NOBODY_HASH"
        val requests = server.recorded.toList()
        val known = requests.count { it.method == "GET" && it.path == knownPath }
        val unknown = requests.count { it.method == "GET" && it.path == unknownPath }
        val errorVisible = compose.onAllNodes(hasTestTag(ChatListTags.NEW_MESSAGE_PROBLEM))
            .fetchSemanticsNodes().isNotEmpty()
        val sheetVisible = compose.onAllNodes(hasTestTag(ChatListTags.NEW_MESSAGE_FIELD))
            .fetchSemanticsNodes().isNotEmpty()
        return "knownLookupRequests=$known; unknownLookupRequests=$unknown; " +
            "scriptedKnownStatus=200; scriptedUnknownStatus=404; lastConversationCount=$count; " +
            "sheetVisible=$sheetVisible; errorVisible=$errorVisible; lifecycle=${scenario.state}"
    }

    private companion object {
        // sha256 of "rowan.42" and "nobody.11", computed independently (printf ... | shasum -a 256).
        const val ROWAN_HASH = "d3e787bc27943e4fbb40b9a5360b1fc182c9d455747cb6dc7f443fbadc096db8"
        const val NOBODY_HASH = "7cbd9750069c08a5e8c556d513527c0acff84c178f50714061cad2f88369d229"
    }
}
