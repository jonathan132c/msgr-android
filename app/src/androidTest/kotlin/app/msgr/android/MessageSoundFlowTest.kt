package app.msgr.android

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.LiveDelivery
import app.msgr.android.notify.MessageSoundClock
import app.msgr.android.notify.MessageSoundOutput
import app.msgr.android.notify.MessageSoundPlayer
import app.msgr.android.notify.MessageSounds
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.core.content.Content
import app.msgr.core.content.ReceiptType
import app.msgr.core.messaging.MessageRow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * MSGR-20.1-ANDROID's wiring on a device — the signal, not only the rule: a peer's PQXDH ciphertext served by the TLS
 * relay stand-in, decrypted by the drain and handed to MessageNotifier with MainActivity resumed, reaches the
 * process-wide tones (a recording output installed in place of SoundPool, the ringer reported normal, the window's
 * clock pinned). Each count is read after the drain that delivered the message returned (the message stored and
 * offered), or after the bounded wait for the sent row — never after a sleep.
 */
@RunWith(AndroidJUnit4::class)
class MessageSoundFlowTest {
    private val mailbox = MailboxServer()
    private val sounds = RecordingSoundsRule()
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(mailbox)
            .around(FreshSettingsRule())
            .around(InAppBannerRule())
            .around(sounds)
            .around(compose)

    private val mara = Peer()

    @Test
    fun withTheChatListShowingAMessageFromMaraPlaysTheIncomingToneOnce() {
        seedDirectChat(MARA, mara, "Mara Okafor")
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow(MARA))

            mailbox.deliverFrom(mara, uniqueText("chat-list"))

            assertEquals("incoming tones", 1, sounds.incoming.get())
            assertEquals("outgoing tones", 0, sounds.outgoing.get())
        }
    }

    @Test
    fun withMarasConversationOpenHerMessageStillPlaysTheIncomingToneOnce() {
        seedDirectChat(MARA, mara, "Mara Okafor")
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow(MARA))
            compose.onNode(chatRow(MARA)).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.ROOT))
            val body = uniqueText("open-chat")

            mailbox.deliverFrom(mara, body)

            compose.awaitNode(hasText(body))
            assertEquals("banners over Mara's own conversation", 0, compose.bannerCount())
            assertEquals("incoming tones", 1, sounds.incoming.get())
        }
    }

    @Test
    fun aSentTextPlaysTheOutgoingToneOnceAndItsDeliveryReceiptNothing() {
        seedDirectChat(MARA, mara, "Mara Okafor")
        val sendLabel = targetContext().getString(R.string.conversation_send)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow(MARA))
            compose.onNode(chatRow(MARA)).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.COMPOSER_FIELD))
            val body = uniqueText("sent")
            compose.onNode(hasTestTag(ConversationTags.COMPOSER_FIELD)).performTextInput(body)
            compose.awaitNode(hasContentDescription(sendLabel) and hasClickAction())
            // MSGR-11.107-ANDROID: the send waits on the launch's pre-key refresh (PreKeySync.mutex), which took 13 s
            // on a loaded emulator and outlasted the row's wait; settle it first, so that wait measures the send.
            mailbox.awaitLaunchPreKeyRefresh()

            compose.onNode(hasContentDescription(sendLabel) and hasClickAction()).performClick()

            // The send's own signal: the outgoing row stored in msgr.db.
            compose.waitUntil(ASYNC_TIMEOUT_MS) { sentRow(body) != null }
            val sentAt = checkNotNull(sentRow(body)).sentAt
            compose.runOnIdle { assertEquals("outgoing tones after one send", 1, sounds.outgoing.get()) }

            sounds.time.addAndGet(WINDOW_PASSED_MS)
            val (guid, json) = mara.envelopeOf(Content.Receipt(ReceiptType.Delivery, listOf(sentAt)))
            mailbox.enqueue(guid, json)
            assertNotNull("the drain did not run", runBlocking { LiveDelivery.drain(targetContext(), null) })

            assertEquals("outgoing tones after the receipt", 1, sounds.outgoing.get())
            assertEquals("incoming tones after the receipt", 0, sounds.incoming.get())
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

        /** Moves the pinned clock past the incoming window, so a tone the receipt played could not be folded away. */
        const val WINDOW_PASSED_MS = 5_000L
    }
}

/**
 * Installs a [MessageSoundPlayer] over a recording output, a normal ringer and the pinned [time] for one test, and
 * removes it after, so the next use builds the production SoundPool player again. [soundsEnabled] is the player's
 * In-app sounds switch (MSGR-20.4-ANDROID): always on by default, or `MessageSounds::inAppSoundsOn` — the production
 * binding to msgr.db's in_app_sounds — for a test of the switch itself.
 */
class RecordingSoundsRule(
    private val soundsEnabled: () -> Boolean = { true },
) : ExternalResource() {
    val incoming = AtomicInteger()
    val outgoing = AtomicInteger()
    val time = AtomicLong(START_MS)

    override fun before() {
        val output =
            object : MessageSoundOutput {
                override fun incoming() {
                    incoming.incrementAndGet()
                }

                override fun outgoing() {
                    outgoing.incrementAndGet()
                }
            }
        MessageSoundClock.now = { time.get() }
        MessageSounds.player =
            MessageSoundPlayer(
                output,
                ringerNormal = { true },
                now = { MessageSoundClock.now() },
                soundsEnabled = soundsEnabled,
            )
    }

    override fun after() {
        MessageSounds.player = null
        MessageSoundClock.now = android.os.SystemClock::uptimeMillis
    }

    private companion object {
        const val START_MS = 100_000L
    }
}
