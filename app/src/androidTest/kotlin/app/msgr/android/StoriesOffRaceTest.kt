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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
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
 *
 * MSGR-17.14-ANDROID: no call here may block forever. Three lane runs sat inside the second test for two hours, and
 * `compose.waitUntil`'s own timeout cannot interrupt a call that never returns. So every call that can block on the
 * relay, the runtime or msgr.db goes through [bounded], and an expired bound fails the test with
 * `<call> did not return within <n> ms`. The rest were already bounded by their own deadline: the latch awaits
 * (followerHeld, insertHeld, releaseInsert), `Thread.join`, `MailboxServer.awaitReceived` (ASYNC_TIMEOUT_MS), the
 * `compose.waitUntil`/`awaitNode`/`openPrivacy`/`tapPrivacyRow` helpers, and ActivityScenario's own lifecycle
 * timeout. The runner's per-test `timeout_msec` (app/build.gradle.kts) is the backstop for anything else.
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

    /** Daemon threads for [bounded]: a call that never returns is abandoned here, never joined, so it cannot hold the run. */
    private val pool =
        Executors.newCachedThreadPool { task -> Thread(task, "stories-race-bounded").apply { isDaemon = true } }
    private val boundedDispatcher = pool.asCoroutineDispatcher()

    /** Set by the follower probe when its hold on the off value was never released (it must not throw into production). */
    private val followerStuck = AtomicReference<AssertionError?>(null)

    @After
    fun clearProbe() {
        StoriesRaceProbe.beforeFollow = null
        StoriesRaceProbe.beforeInsert = null
        pool.shutdownNow()
    }

    @Test
    fun storyDrainedAfterTheFirstClearBeforeTheFollowerReadsOffLeavesNoStoryRow() {
        bounded("seedDirectChat($MARA)") { seedDirectChat(MARA, mara, "Mara Okafor") }
        ActivityScenario.launch(MainActivity::class.java).use {
            val runtime = storiesOnWithOneStored()
            val followerHeld = CountDownLatch(1)
            val releaseFollower = CompletableDeferred<Unit>()
            StoriesRaceProbe.beforeFollow = { stories ->
                if (!stories) {
                    followerHeld.countDown()
                    // Runs inside the production follower coroutine: record a stuck hold and return, never throw there.
                    if (withTimeoutOrNull(FOLLOWER_HOLD_MS) { releaseFollower.await() } == null) {
                        followerStuck.set(
                            AssertionError(
                                "releaseFollower.await() in StoriesRaceProbe.beforeFollow did not complete within " +
                                    "$FOLLOWER_HOLD_MS ms",
                            ),
                        )
                    }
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
            assertNull("the follower's hold was never released", followerStuck.get())
        }
    }

    @Test
    fun storyPassingTheGateJustBeforeTheFlipLeavesNoStoryRow() {
        bounded("seedDirectChat($MARA)") { seedDirectChat(MARA, mara, "Mara Okafor") }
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
                thread(name = "stories-race-drain") {
                    // Held in beforeInsert for up to ASYNC_TIMEOUT_MS by design, so its bound is twice the usual one.
                    drainFailure = runCatching { drain(guid, DRAIN_RACED_LIMIT_MS) }.exceptionOrNull()
                }
            try {
                assertTrue("the raced story never passed the gate", insertHeld.await(ASYNC_TIMEOUT_MS, MS))
                compose.tapPrivacyRow(PrivacyTags.STORIES)
                compose.waitUntil(ASYNC_TIMEOUT_MS) { storedRow() == "false" }
                compose.waitUntil(ASYNC_TIMEOUT_MS) { storedCount() == 0 } // Privacy's first clear ran
                compose.waitUntil(ASYNC_TIMEOUT_MS) { !runtime.storiesOn() }
            } finally {
                releaseInsert.countDown()
            }
            // Longer than drain's own bounds (the drain, then the acknowledgement) so a wedge reports its call, not this.
            drainer.join(DRAIN_RACED_LIMIT_MS + 2 * ASYNC_TIMEOUT_MS)
            assertTrue("the raced drain did not return", !drainer.isAlive)
            drainFailure?.let { throw AssertionError("the raced drain failed", it) }
            assertSettlesEmpty()
        }
    }

    /** Stories on, one story stored and acknowledged, then the Privacy screen open; returns the runtime. */
    private fun storiesOnWithOneStored(): MessagingRuntime {
        compose.awaitNode(hasText("Stories") and isTab)
        val runtime =
            checkNotNull(bounded("Messaging.get(targetContext())") { Messaging.get(targetContext()) }) {
                "no messaging runtime"
            }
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
    private fun drain(
        guid: String,
        limitMs: Long = ASYNC_TIMEOUT_MS,
    ) {
        val drained =
            bounded("LiveDelivery.drain(targetContext(), null)", limitMs) { LiveDelivery.drain(targetContext(), null) }
        assertNotNull("the drain did not run", drained)
        assertTrue("story $guid not acknowledged", mailbox.awaitReceived { "DELETE" in it && guid in it })
    }

    private fun storedCount(): Int = bounded("storedCount() on MsgrDb.dispatcher") {
        withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()).stories.all().size }
    }

    private fun storedRow(): String? = bounded("settings.values.first()[STORIES]") {
        msgrDb().settings.values.first()[SettingKeys.STORIES]
    }

    /**
     * Runs [block] and returns its result, or fails with an [AssertionError] naming [call] once [limitMs] passes.
     * The block starts UNSTRUCTURED on the daemon pool: `runBlocking { withTimeout { withContext { … } } }` would wait
     * for its child, and a call blocked in the JVM (the drain's HTTP, a SQLCipher read) never honours cancellation, so
     * such a bound would never expire. Only the caller's await is timed out; the abandoned call is left behind.
     */
    private fun <T> bounded(
        call: String,
        limitMs: Long = ASYNC_TIMEOUT_MS,
        block: suspend () -> T,
    ): T {
        val running = CoroutineScope(boundedDispatcher).async { block() }
        return try {
            runBlocking { withTimeout(limitMs) { running.await() } }
        } catch (expired: TimeoutCancellationException) {
            running.cancel()
            throw AssertionError("$call did not return within $limitMs ms", expired)
        }
    }

    @Test
    fun anExpiredBoundFailsTheTestNamingTheCall() {
        val never = CountDownLatch(1)
        val started = System.currentTimeMillis()
        try {
            // A blocking call no cancellation can interrupt, as a wedged drain or db read is.
            bounded("blockedForever()", limitMs = EXPIRY_PROBE_LIMIT_MS) { never.await() }
            fail("the bound never expired")
        } catch (expired: AssertionError) {
            val message = expired.message.orEmpty()
            assertTrue("the failure must name the call: $message", "blockedForever()" in message)
            assertTrue("the failure must name the bound: $message", "within $EXPIRY_PROBE_LIMIT_MS ms" in message)
        } finally {
            never.countDown() // lets the abandoned call's thread exit
        }
        val elapsed = System.currentTimeMillis() - started
        assertTrue("the bound expired after $elapsed ms", elapsed < EXPIRY_PROBE_LIMIT_MS + ASYNC_TIMEOUT_MS)
    }

    private companion object {
        const val MARA = "c-mara"
        const val EXPIRY_PROBE_LIMIT_MS = 300L

        /** The test's `finally` releases the follower; this only keeps a wedged test from holding the probe forever. */
        val FOLLOWER_HOLD_MS = 4 * ASYNC_TIMEOUT_MS

        /** The raced drain is itself held in beforeInsert for up to ASYNC_TIMEOUT_MS, so it gets twice the usual bound. */
        val DRAIN_RACED_LIMIT_MS = 2 * ASYNC_TIMEOUT_MS
        val MS = TimeUnit.MILLISECONDS

        /** A bottom-bar tab item (the Privacy row "Stories" is a switch, not a tab). */
        val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
    }
}
