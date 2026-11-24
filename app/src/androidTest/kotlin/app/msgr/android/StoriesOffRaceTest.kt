package app.msgr.android

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.LiveDelivery
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.messaging.StoriesRaceProbe
import app.msgr.android.ui.privacy.PrivacyTags
import app.msgr.core.content.Content
import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText
import app.msgr.core.messaging.EnvelopeType
import app.msgr.core.settings.SettingKeys
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * MSGR-11.156-ANDROID AC2 over MainActivity, msgr.db and a TLS relay serving a peer's real libsignal ciphertext tagged
 * `story`: Stories is turned off through the production Privacy switch (PrivacyRoute.onStories(false)) and a story is
 * drained through the production receive path (LiveDelivery → EnvelopeProcessor → MessageReceiver → StoryReceiver)
 * INSIDE each race window. Neither test waits on `runtime.storiesOn()` before delivering: each window is held open
 * deterministically by a test-only seam ([StoriesRaceProbe], null in production), and each test asserts the story
 * actually landed in its window before checking that the off settles to an empty table:
 *
 * 1. after Privacy's first clear but before the gate's follower reads off — the follower is held on the off value,
 *    the story is STORED (the gate read the stale on), and only the follow-up clear removes it;
 * 2. after passing the gate just before the flip — the gate-passed story's insert is held while the switch turns off
 *    and the first clear runs, so the row is inserted AFTER that clear and only the post-insert re-check removes it.
 *
 * Every story is hours inside its 24 h, so an empty table proves the explicit clear/gate path, never timer expiry.
 * Pre-fix (one clear, no re-check), both tests end with one story row left.
 */
@RunWith(AndroidJUnit4::class)
class StoriesOffRaceTest {
    private val mailbox = MailboxServer()
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(mailbox)
            .around(FreshSettingsRule())
            .around(compose)

    private val mara = Peer()

    @After
    fun clearProbe() {
        StoriesRaceProbe.beforeFollow = null
        StoriesRaceProbe.beforeInsert = null
    }

    @Test
    fun storyDrainedAfterTheFirstClearBeforeTheFollowerReadsOffLeavesNoStoryRow() {
        seedDirectChat(MARA, mara, "Mara Okafor")
        ActivityScenario.launch(MainActivity::class.java).use {
            val runtime = storiesOnWithOneStored()
            val followerHeld = CountDownLatch(1)
            val releaseFollower = CompletableDeferred<Unit>()
            StoriesRaceProbe.beforeFollow = { stories ->
                if (!stories) {
                    followerHeld.countDown()
                    releaseFollower.await()
                }
            }
            try {
                compose.tapPrivacyRow(PrivacyTags.STORIES)
                assertTrue("the follower never saw the off write", followerHeld.await(ASYNC_TIMEOUT_MS, MS))
                compose.waitUntil(ASYNC_TIMEOUT_MS) { storedRow() == "false" }
                compose.waitUntil(ASYNC_TIMEOUT_MS) { storedCount() == 0 } // Privacy's first clear ran
                assertTrue("the gate's follower must still read on (window open)", runtime.storiesOn())

                drain(enqueueStory(System.currentTimeMillis()))
                assertEquals("the raced story was stored inside the window", 1, storedCount())
            } finally {
                releaseFollower.complete(Unit)
            }
            compose.waitUntil(ASYNC_TIMEOUT_MS) { !runtime.storiesOn() }
            assertSettlesEmpty()
        }
    }

    @Test
    fun storyPassingTheGateJustBeforeTheFlipLeavesNoStoryRow() {
        seedDirectChat(MARA, mara, "Mara Okafor")
        ActivityScenario.launch(MainActivity::class.java).use {
            val runtime = storiesOnWithOneStored()
            val insertHeld = CountDownLatch(1)
            val releaseInsert = CountDownLatch(1)
            val raced = System.currentTimeMillis()
            StoriesRaceProbe.beforeInsert = { story ->
                if (story.timestamp == raced) {
                    insertHeld.countDown()
                    releaseInsert.await(ASYNC_TIMEOUT_MS, MS)
                }
            }
            val guid = enqueueStory(raced)
            var drainFailure: Throwable? = null
            val drainer =
                thread(name = "stories-race-drain") { drainFailure = runCatching { drain(guid) }.exceptionOrNull() }
            try {
                assertTrue("the raced story never passed the gate", insertHeld.await(ASYNC_TIMEOUT_MS, MS))
                compose.tapPrivacyRow(PrivacyTags.STORIES)
                compose.waitUntil(ASYNC_TIMEOUT_MS) { storedRow() == "false" }
                compose.waitUntil(ASYNC_TIMEOUT_MS) { storedCount() == 0 } // Privacy's first clear ran
                compose.waitUntil(ASYNC_TIMEOUT_MS) { !runtime.storiesOn() }
            } finally {
                releaseInsert.countDown()
            }
            drainer.join(ASYNC_TIMEOUT_MS)
            assertTrue("the raced drain did not return", !drainer.isAlive)
            drainFailure?.let { throw AssertionError("the raced drain failed", it) }
            assertSettlesEmpty()
        }
    }

    /** Stories on, one story stored and acknowledged, then the Privacy screen open; returns the runtime. */
    private fun storiesOnWithOneStored(): MessagingRuntime {
        compose.awaitNode(hasText("Stories") and isTab)
        val runtime = checkNotNull(runBlocking { Messaging.get(targetContext()) }) { "no messaging runtime" }
        assertTrue("Stories must start on", runtime.storiesOn())
        drain(enqueueStory(System.currentTimeMillis() - HOUR_MS))
        assertEquals("stories stored while on", 1, storedCount())
        compose.openPrivacy()
        return runtime
    }

    private fun assertSettlesEmpty() {
        val settled = runCatching { compose.waitUntil(ASYNC_TIMEOUT_MS) { storedCount() == 0 } }
        assertTrue("story rows left after the off settled: ${storedCount()}", settled.isSuccess)
    }

    /** Serves one story from Mara tagged `story`; returns its guid. */
    private fun enqueueStory(timestamp: Long): String {
        val story = Content.Story(timestamp, text = StoryText("Rally at noon", "#3E6B14", StoryFont.Display))
        val (guid, json) = mara.envelopeOf(story)
        mailbox.enqueue(guid, json.replace(""""type":"${EnvelopeType.PREKEY}"""", """"type":"${EnvelopeType.STORY}""""))
        return guid
    }

    /** Drains the mailbox through the production path and waits for [guid]'s acknowledgement. */
    private fun drain(guid: String) {
        assertNotNull("the drain did not run", runBlocking { LiveDelivery.drain(targetContext(), null) })
        assertTrue("story $guid not acknowledged", mailbox.awaitReceived { "DELETE" in it && guid in it })
    }

    private fun storedCount(): Int = runBlocking {
        withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()).stories.all().size }
    }

    private fun storedRow(): String? = runBlocking { msgrDb().settings.values.first()[SettingKeys.STORIES] }

    private companion object {
        const val MARA = "c-mara"
        val MS = TimeUnit.MILLISECONDS

        /** A bottom-bar tab item (the Privacy row "Stories" is a switch, not a tab). */
        val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
    }
}
