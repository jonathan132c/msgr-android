package app.msgr.android

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.ConversationDao
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.ui.contact.ContactProfileRoute
import app.msgr.android.ui.contact.ContactProfileTags
import app.msgr.android.ui.contact.openConversations
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.contactProfileRowMinHeight
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * MSGR-11.90-ANDROID, the two route nits on a device: ContactProfileRoute over the app's real msgr.db and messaging
 * runtime, with its load and safety-number seams held open by a latch or failed. While msgr.db's row loads the route
 * shows a spinner, never a blank title and "Block "; an open that failed shows the error with a measured "Try again"
 * that loads the profile; and Voice / Video stay disabled until the safety-number check has answered, and while it
 * fails. Every step waits on its own node or on the seam's own signal (a latch, a call count), never on a sleep.
 */
@RunWith(AndroidJUnit4::class)
class ContactProfileRouteStatesTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    // Same order as ContactProfileRouteTest: the database is reset before the credentials are seeded, never after.
    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(compose)

    @Before
    fun seed() {
        seedConversations(ConversationFixture.conversation().copy(expireTimerSeconds = 0))
    }

    private fun show(
        conversationId: String = CONVERSATION_ID,
        load: suspend (Context) -> ConversationDao? = ::openConversations,
        safetyNumberChanged: suspend (MessagingRuntime, String) -> Boolean = { _, _ -> false },
    ) {
        compose.setContent {
            MsgrTheme {
                ContactProfileRoute(
                    conversationId = conversationId,
                    onBack = {},
                    onOpenVerify = {},
                    onOpenTimer = {},
                    onStartCall = { _, _ -> },
                    load = load,
                    safetyNumberChanged = safetyNumberChanged,
                )
            }
        }
    }

    private fun assertNoProfileShown() {
        compose.onNodeWithTag(ContactProfileTags.ROOT).assertDoesNotExist()
        compose.onNodeWithTag(ContactProfileTags.TITLE).assertDoesNotExist()
        compose.onNodeWithTag(ContactProfileTags.BLOCK).assertDoesNotExist()
        compose.onNode(hasText("Block", substring = true)).assertDoesNotExist()
    }

    private val title = hasTestTag(ContactProfileTags.TITLE) and hasText(TITLE)

    /** Nit 3: loading, then the failed open with a measured Try again, which opens msgr.db and shows the profile. */
    @Test
    fun aHeldOpenIsASpinnerAFailedOneOffersTryAgainAndTryAgainLoadsTheProfile() {
        val firstOpen = CompletableDeferred<ConversationDao?>()
        val opens = AtomicInteger(0)
        show(load = { context -> if (opens.getAndIncrement() == 0) firstOpen.await() else openConversations(context) })

        compose.awaitNode(hasTestTag(ContactProfileTags.LOADING))
        compose.onNodeWithTag(ContactProfileTags.LOAD_FAILED).assertDoesNotExist()
        assertNoProfileShown()

        firstOpen.complete(null)
        compose.awaitNode(hasTestTag(ContactProfileTags.LOAD_FAILED) and hasText("Could not load this contact"))
        compose.onNodeWithTag(ContactProfileTags.LOADING).assertDoesNotExist()
        assertNoProfileShown()
        val retry = compose.onNode(hasTestTag(ContactProfileTags.RETRY) and hasText("Try again"))
        val minHeight = MsgrDimens.contactProfileRowMinHeight
        val height = retry.assertHeightIsAtLeast(minHeight).getUnclippedBoundsInRoot().height
        assertTrue("Try again is $height tall, under $minHeight", height >= minHeight)

        retry.performClick()
        compose.awaitNode(title)
        compose.onNodeWithTag(ContactProfileTags.LOAD_FAILED).assertDoesNotExist()
        compose.onNodeWithTag(ContactProfileTags.LOADING).assertDoesNotExist()
        assertEquals("msgr.db opens", 2, opens.get())
    }

    /** Nit 3's boundary: msgr.db opened and read, but there is no such conversation — the profile renders as before. */
    @Test
    fun aConversationMsgrDbDoesNotHaveStillRendersTheProfileNotTheLoadingState() {
        show(conversationId = "nobody")

        compose.awaitNode(hasTestTag(ContactProfileTags.ROOT))
        compose.onNodeWithTag(ContactProfileTags.LOADING).assertDoesNotExist()
        compose.onNodeWithTag(ContactProfileTags.LOAD_FAILED).assertDoesNotExist()
        compose.onNodeWithTag(ContactProfileTags.VOICE).assertIsNotEnabled()
    }

    /** Nit 1: while the safety-number check runs, Voice / Video are disabled; a settled "no change" enables them. */
    @Test
    fun voiceAndVideoStayDisabledWhileTheSafetyNumberCheckRunsAndEnableOnceItSettlesUnchanged() {
        val answer = CompletableDeferred<Boolean>()
        val asked = AtomicInteger(0)
        show(
            safetyNumberChanged = { _, _ ->
                asked.incrementAndGet()
                answer.await()
            },
        )

        compose.awaitNode(title)
        compose.waitUntil(ASYNC_TIMEOUT_MS) { asked.get() > 0 }
        compose.onNodeWithTag(ContactProfileTags.VOICE).assertIsNotEnabled()
        compose.onNodeWithTag(ContactProfileTags.VIDEO).assertIsNotEnabled()
        compose.onNodeWithTag(ContactProfileTags.MESSAGE).assertIsEnabled()

        answer.complete(false)
        compose.awaitNode(hasTestTag(ContactProfileTags.VOICE) and isEnabled())
        compose.onNodeWithTag(ContactProfileTags.VIDEO).assertIsEnabled()
    }

    /**
     * Nit 1's re-ask: a write to the conversation row (as a key-change notice or an accept makes) re-runs the check,
     * and while that run is held Voice / Video are disabled again — the earlier "no change" is not kept.
     */
    @Test
    fun voiceAndVideoDisableAgainWhileARowWriteReAsksTheSafetyNumberCheck() {
        val reAnswer = CompletableDeferred<Boolean>()
        val asked = AtomicInteger(0)
        show(
            safetyNumberChanged = { _, _ ->
                if (asked.incrementAndGet() == 1) false else reAnswer.await()
            },
        )
        compose.awaitNode(hasTestTag(ContactProfileTags.VOICE) and isEnabled())
        val askedBefore = asked.get()

        runBlocking { MsgrDb.get(targetContext()).conversations.setMuted(CONVERSATION_ID, true) }
        compose.waitUntil(ASYNC_TIMEOUT_MS) { asked.get() > askedBefore }
        compose.onNodeWithTag(ContactProfileTags.VOICE).assertIsNotEnabled()
        compose.onNodeWithTag(ContactProfileTags.VIDEO).assertIsNotEnabled()

        reAnswer.complete(false)
        compose.awaitNode(hasTestTag(ContactProfileTags.VOICE) and isEnabled())
        compose.onNodeWithTag(ContactProfileTags.VIDEO).assertIsEnabled()
    }

    /** Nit 1: a safety-number check that fails leaves the state unknown, and unknown never allows a call. */
    @Test
    fun voiceAndVideoStayDisabledWhenTheSafetyNumberCheckFails() {
        val asked = AtomicInteger(0)
        show(
            safetyNumberChanged = { _, _ ->
                asked.incrementAndGet()
                error("safety store unavailable")
            },
        )

        compose.awaitNode(title)
        compose.waitUntil(ASYNC_TIMEOUT_MS) { asked.get() > 0 }
        compose.waitForIdle()
        compose.onNodeWithTag(ContactProfileTags.VOICE).assertIsNotEnabled()
        compose.onNodeWithTag(ContactProfileTags.VIDEO).assertIsNotEnabled()
        compose.onNodeWithTag(ContactProfileTags.MESSAGE).assertIsEnabled()
    }

    private companion object {
        const val TITLE = "Mara Okafor"
        const val CONVERSATION_ID = "mara"
    }
}
