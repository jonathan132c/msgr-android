package app.msgr.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.notify.BannerScreen
import app.msgr.android.notify.InAppBannerController
import app.msgr.android.notify.InAppBannerFeed
import app.msgr.android.privacy.AppLockController
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.messaging.EnvelopeOutcome
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.ReceiveResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.coroutines.CoroutineContext

/**
 * MSGR-11.128-ANDROID: the production feed must read the lock again after its privacy-settings suspension. The
 * assertions inspect controller state directly, so AppLockGate cannot hide an incorrectly accepted banner. A stored
 * incoming row and recording sound player cover the offer and tone timing; delivery and audible playback are separate.
 */
@RunWith(AndroidJUnit4::class)
class InAppBannerFeedTest {
    private val sounds = RecordingSoundsRule()
    private lateinit var screenBefore: BannerScreen

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(AppLockRule())
            .around(InAppBannerRule())
            .around(sounds)

    @Before
    fun setUp() {
        screenBefore = InAppBannerController.state.screen
        InAppBannerController.state.onScreen(BannerScreen())
    }

    @After
    fun tearDown() {
        InAppBannerController.state.onScreen(screenBefore)
    }

    @Test
    fun locksDuringPrivacySuspensionRefusesBanner() {
        val offered = offerAcrossPrivacyRead {
            AppLockController.lock.lockNow()
            assertTrue("app lock requires authentication", AppLockController.lock.locked.value)
        }

        assertFalse("banner accepted while locked: $offered", offered)
        assertNull("banner state while locked", InAppBannerController.state.banner.value)
    }

    @Test
    fun unlockedDuringPrivacySuspensionOffersBanner() {
        val offered = offerAcrossPrivacyRead {
            assertFalse("app remains unlocked", AppLockController.lock.locked.value)
        }

        assertTrue("banner accepted while unlocked: $offered", offered)
        val shown = checkNotNull(InAppBannerController.state.banner.value) { "no banner after an accepted offer" }
        assertEquals("conversation", CONVERSATION_ID, shown.conversationId)
        assertEquals("title", TITLE, shown.title)
        assertEquals("text", BODY, shown.latestText)
        assertEquals("count", 1, shown.count)
    }

    /** Holds the feed's privacy-read continuation, applies [whileSuspended], then awaits the offer's own result. */
    private fun offerAcrossPrivacyRead(whileSuspended: () -> Unit): Boolean = runBlocking {
        val context = targetContext()
        val runtime = withTimeout(ASYNC_TIMEOUT_MS) { checkNotNull(Messaging.get(context)) { "no messaging runtime" } }
        withTimeout(ASYNC_TIMEOUT_MS) { seedIncoming(runtime) }
        val state = InAppBannerController.state
        val dispatcher = OfferDispatcher()
        val offerScope = this
        val outcome = EnvelopeOutcome.Ack(ReceiveResult.Stored(MESSAGE_ID, startedCountdown = false))
        // Keep the serial DB worker occupied until offer suspends on its first read. Each later read is started
        // the same way, so even a fast SQL query cannot finish inline and skip one of the queued checkpoints.
        val offered = withContext(MsgrDb.dispatcher) {
            offerScope.async(dispatcher, start = CoroutineStart.UNDISPATCHED) {
                InAppBannerFeed.offer(context, runtime, outcome)
            }
        }
        try {
            dispatcher.resumeNextRead("afterMessageRead")
            dispatcher.resumeNextRead("afterConversationRead")
            val afterPrivacyReadBeforeOffer = dispatcher.awaitContinuation("afterPrivacyReadBeforeOffer")
            try {
                assertFalse("offer is suspended before the final banner check", offered.isCompleted)
                assertFalse("app is initially unlocked", AppLockController.lock.locked.value)
                assertNull("banner before the privacy-read continuation", state.banner.value)
                assertEquals(
                    "incoming tone already played before the privacy-read continuation",
                    1,
                    sounds.incoming.get(),
                )
                whileSuspended()
            } finally {
                afterPrivacyReadBeforeOffer.run()
            }
            val accepted = withTimeout(ASYNC_TIMEOUT_MS) { offered.await() }
            assertEquals("incoming tones after the offer completes", 1, sounds.incoming.get())
            assertEquals("outgoing tones", 0, sounds.outgoing.get())
            accepted
        } finally {
            withContext(NonCancellable) {
                offered.cancel()
                dispatcher.release()
                withTimeout(ASYNC_TIMEOUT_MS) { offered.join() }
            }
        }
    }

    private suspend fun seedIncoming(runtime: MessagingRuntime) = withContext(MsgrDb.dispatcher) {
        runtime.conversations.upsert(
            ConversationRow(
                id = CONVERSATION_ID,
                kind = ConversationKind.Direct,
                peerAci = PEER_ACI,
                title = TITLE,
                muted = false,
            ),
        )
        runtime.db.privacy.setNotificationPreviews(true)
        assertTrue(
            "incoming fixture row inserted",
            runtime.dao.insertMessage(
                MessageRow(
                    id = MESSAGE_ID,
                    conversationId = CONVERSATION_ID,
                    senderAci = PEER_ACI,
                    sentAt = SENT_AT,
                    receivedAt = SENT_AT,
                    body = BODY,
                ),
                incoming = true,
                envelopeGuid = null,
            ),
        )
    }

    /** Queues only this offer's continuations; real DAO work still runs on MsgrDb.dispatcher. */
    private class OfferDispatcher : CoroutineDispatcher() {
        private val lock = Any()
        private val pending = Channel<Runnable>(Channel.UNLIMITED)
        private var released = false

        override fun dispatch(
            context: CoroutineContext,
            block: Runnable,
        ) {
            synchronized(lock) {
                if (released) {
                    Dispatchers.Default.dispatch(context, block)
                } else {
                    check(pending.trySend(block).isSuccess) { "could not queue the offer's continuation" }
                }
            }
        }

        suspend fun resumeNextRead(checkpoint: String) {
            val continuation = awaitContinuation(checkpoint)
            withContext(MsgrDb.dispatcher) { continuation.run() }
        }

        suspend fun awaitContinuation(checkpoint: String): Runnable = try {
            withTimeout(ASYNC_TIMEOUT_MS) { pending.receive() }
        } catch (timeout: TimeoutCancellationException) {
            throw AssertionError("offer did not reach $checkpoint within $ASYNC_TIMEOUT_MS ms", timeout)
        }

        /** On failure, release queued and future cancellation continuations before joining the owned offer. */
        fun release() {
            synchronized(lock) { released = true }
            while (true) {
                val continuation = pending.tryReceive().getOrNull() ?: break
                continuation.run()
            }
        }
    }

    private companion object {
        const val CONVERSATION_ID = "c-mara"
        const val MESSAGE_ID = "banner-lock-transition"
        const val PEER_ACI = "00000000-0000-4000-8000-0000000000b0"
        const val TITLE = "Mara Okafor"
        const val BODY = "Message across the privacy-settings read"
        const val SENT_AT = 1_700_000_000_000L
    }
}
