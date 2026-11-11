package app.msgr.android

import android.os.Looper
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.notify.MessageSoundProbe
import app.msgr.android.notify.MessageSoundRinger
import app.msgr.android.notify.MessageSounds
import app.msgr.android.notify.MessageTone
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.core.messaging.MessageRow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * MSGR-11.107-ANDROID: the first send of a fresh process, before any incoming message has built the process-wide
 * message-sound player, must not construct SoundPool on the main thread. The real production player is used (no
 * recording output): [MessageSounds.player] starts null, the relay stand-in serves no envelope, and the conversation
 * route's onSend runs on the main thread from a real tap. [MessageSoundProbe] reports the thread SoundPool.Builder()
 * .build() ran on and each SoundPool.play call, so every assertion waits, bounded, on its own signal — never a sleep.
 * Against the pre-fix code (the pool built inside MessageSounds.get, called by onSend) the thread clause is red.
 */
@RunWith(AndroidJUnit4::class)
class MessageSoundFirstSendTest {
    private val mailbox = MailboxServer()
    private val probe = SoundProbeRule()
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(mailbox)
            .around(FreshSettingsRule())
            .around(InAppBannerRule())
            .around(probe)
            .around(compose)

    private val mara = Peer()

    @Test
    fun theFirstSendBeforeAnyIncomingMessageSendsPlaysItsToneAndBuildsSoundPoolOffTheMainThread() {
        seedDirectChat(MARA, mara, "Mara Okafor")
        val sendLabel = targetContext().getString(R.string.conversation_send)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow(MARA))
            compose.onNode(chatRow(MARA)).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.COMPOSER_FIELD))
            val body = uniqueText("first-send")
            compose.onNode(hasTestTag(ConversationTags.COMPOSER_FIELD)).performTextInput(body)
            compose.awaitNode(hasContentDescription(sendLabel) and hasClickAction())
            // The send waits on the launch's pre-key refresh (PreKeySync.mutex); settle it first, so the row's bounded
            // wait below measures the send, not a slow emulator's pool generation.
            mailbox.awaitLaunchPreKeyRefresh()

            compose.onNode(hasContentDescription(sendLabel) and hasClickAction()).performClick()

            // (a) The message sends: its outgoing row is handed to the outbox in msgr.db (the send's own signal).
            compose.waitUntil(ASYNC_TIMEOUT_MS) { sentRow(body) != null }
            // No incoming message initialized anything first: the relay never served an envelope.
            assertTrue("envelopes served before the first send: ${mailbox.servedAt.keys}", mailbox.servedAt.isEmpty())

            // (c) SoundPool was built, and not on the main thread.
            assertTrue("SoundPool was never built", probe.built.await(ASYNC_TIMEOUT_MS, TimeUnit.MILLISECONDS))
            assertEquals("SoundPool builds in this process: ${probe.builtOn}", 1, probe.builtOn.size)
            val builtOn = probe.builtOn.single()
            assertNotSame(
                "SoundPool was constructed on the main thread (${builtOn.name})",
                Looper.getMainLooper().thread,
                builtOn,
            )

            // (b) The sent sound behaves as before: with the ringer on normal (pinned by SoundProbeRule, whatever the
            // emulator's ringer) the outgoing tone is started — once its sample has loaded if it had not yet (queued,
            // never dropped) — and no other tone.
            assertTrue(
                "the outgoing tone was never started (started: ${probe.started})",
                probe.outgoingStarted.await(ASYNC_TIMEOUT_MS, TimeUnit.MILLISECONDS),
            )
            assertEquals("tones started for one send", listOf(MessageTone.Outgoing), probe.started.toList())
        }
    }

    /** The stored outgoing row of Mara's chat reading [body], or null while none is stored. */
    private fun sentRow(body: String): MessageRow? = runBlocking {
        MsgrDb
            .get(targetContext())
            .messages
            .observeMessages(MARA, MESSAGE_LIMIT)
            .first()
            .firstOrNull { it.body == body && it.senderAci == SERVED_ACI }
    }

    private companion object {
        const val MARA = "c-mara"
        const val MESSAGE_LIMIT = 50
    }
}

/**
 * Starts the test with no process-wide message-sound player — as a fresh process before any incoming message — the
 * ringer pinned normal ([MessageSoundRinger]), and a [MessageSoundProbe] listener recording where SoundPool was built
 * and which tones were started; removes all three after, so later tests build their own player again. Both ends use
 * [MessageSounds.reset], which releases a SoundPool an earlier player built instead of leaving it to the finalizer.
 */
internal class SoundProbeRule : ExternalResource() {
    val builtOn = CopyOnWriteArrayList<Thread>()
    val started = CopyOnWriteArrayList<MessageTone>()
    val built = CountDownLatch(1)
    val outgoingStarted = CountDownLatch(1)

    override fun before() {
        MessageSounds.reset()
        MessageSoundRinger.normal = { true }
        MessageSoundProbe.listener =
            object : MessageSoundProbe.Listener {
                override fun poolBuilt(thread: Thread) {
                    builtOn += thread
                    built.countDown()
                }

                override fun toneStarted(tone: MessageTone) {
                    started += tone
                    if (tone == MessageTone.Outgoing) outgoingStarted.countDown()
                }
            }
    }

    override fun after() {
        MessageSoundProbe.listener = null
        MessageSoundRinger.normal = null
        MessageSounds.reset()
    }
}
