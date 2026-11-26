package app.msgr.android.notify

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.TypingAction
import app.msgr.core.messaging.DecryptFailure
import app.msgr.core.messaging.EnvelopeOutcome
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.TYPING_CLEAR_MS
import app.msgr.core.messaging.TypingState
import app.msgr.core.settings.Settings
import app.msgr.core.settings.SettingsStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito
import org.mockito.Mockito.RETURNS_DEEP_STUBS
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * MSGR-3.21-ANDROID: typing never posts a system notification. The real MessageNotifier.onOutcome — the one door the
 * live socket and the FCM-wake drain both reach (LiveDelivery.bridge) — runs with no activity resumed, as in the
 * background: a typing start, a typing stop and a typing envelope that failed to decrypt each post nothing and never
 * look up a message, while a stored text posts exactly one on messages_v2. The 15 s typing expiry is a lazy read on
 * the clock and emits no signal at all, so nothing can reach the notifier then. Only msgr.db's collaborators are
 * mocked; a plain Application keeps MsgrApp's network and database out of this JVM test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MessageNotifierTypingTest {
    private lateinit var context: Application
    private lateinit var manager: NotificationManager
    private lateinit var runtime: MessagingRuntime

    @Before
    fun background() {
        context = RuntimeEnvironment.getApplication()
        manager = context.getSystemService(NotificationManager::class.java)
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        InAppBannerController.state.activityResumed = false
        runtime = mock(MessagingRuntime::class.java, RETURNS_DEEP_STUBS)
        Mockito.`when`(runtime.selfAci).thenReturn(SELF)
        Mockito.`when`(runtime.db.privacy).thenReturn(Settings(MemorySettingsStorage()))
        Mockito.`when`(runtime.dao.message(MESSAGE_ID)).thenReturn(
            MessageRow(id = MESSAGE_ID, conversationId = CONVERSATION, senderAci = PEER, sentAt = 1, body = BODY),
        )
        Mockito.`when`(runtime.conversations.conversationNow(CONVERSATION)).thenReturn(
            ConversationRow(id = CONVERSATION, peerAci = PEER, title = TITLE),
        )
        MessageNotifier.createChannel(context)
        manager.cancelAll()
    }

    @After
    fun clear() {
        manager.cancelAll()
        InAppBannerController.state.activityResumed = false
    }

    @Test
    fun `a typing start, a typing stop and an undecryptable typing envelope post nothing in the background`() {
        runBlocking {
            mapOf(
                "typing started" to TYPING_STARTED,
                "typing stopped" to TYPING_STOPPED,
                "typing envelope that failed to decrypt" to DECRYPT_FAILED,
            ).forEach { (name, outcome) ->
                MessageNotifier.onOutcome(context, runtime, outcome, foreground = false)

                // onOutcome is awaited, and Robolectric's NotificationManager records notify() synchronously.
                assertEquals("notifications after a $name", 0, manager.activeNotifications.size)
            }
            verify(runtime.dao, never()).message(anyString())
        }
    }

    @Test
    fun `a stored text delivered the same way after typing posts exactly one notification`() {
        runBlocking {
            MessageNotifier.onOutcome(context, runtime, TYPING_STARTED, foreground = false)
            MessageNotifier.onOutcome(context, runtime, TYPING_STOPPED, foreground = false)
            assertEquals("notifications after typing alone", 0, manager.activeNotifications.size)

            MessageNotifier.onOutcome(context, runtime, STORED, foreground = false)

            val posted = manager.activeNotifications
            assertEquals("notifications after the text", 1, posted.size)
            val notification = posted.single().notification
            assertEquals("posted channel", CHANNEL, notification.channelId)
            assertEquals("posted title", TITLE, notification.extras.getString(Notification.EXTRA_TITLE))
            assertEquals("posted body", BODY, notification.extras.getString(Notification.EXTRA_TEXT))
        }
    }

    @Test
    fun `the 15 s typing expiry emits no signal, so nothing reaches the notifier`() {
        var now = T0
        val typing = TypingState { now }
        var changes = 0
        typing.onChange = { changes++ }
        typing.onReceived(PEER, TypingAction.Started)
        assertEquals("changes after started", 1, changes)

        now = T0 + TYPING_CLEAR_MS
        assertEquals("typing after expiry", false, typing.isTyping(PEER))
        assertEquals("changes across the expiry (an explicit stop is an envelope; an expiry is not)", 1, changes)
        assertEquals("notifications across the expiry", 0, manager.activeNotifications.size)
        verify(runtime.dao, never()).message(anyString())
    }

    private class MemorySettingsStorage : SettingsStorage {
        override val values = MutableStateFlow<Map<String, String?>>(emptyMap())

        override suspend fun put(
            key: String,
            value: String,
        ) {
            values.value = values.value + (key to value)
        }
    }

    private companion object {
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
        const val MESSAGE_ID = "m1"
        const val CONVERSATION = "c1"
        const val TITLE = "Mara"
        const val BODY = "hi"
        const val T0 = 1_700_000_000_000L

        // A literal pins the system contract independently of MessageNotifier's constants.
        const val CHANNEL = "messages_v2"

        // What EnvelopeProcessor hands LiveDelivery for each envelope (core TypingEnvelopeTest/GroupTypingTest pin the
        // TypingUpdated answer for a started and a stopped envelope, 1:1 and in a group).
        val TYPING_STARTED = EnvelopeOutcome.Ack(ReceiveResult.TypingUpdated)
        val TYPING_STOPPED = EnvelopeOutcome.Ack(ReceiveResult.TypingUpdated)
        val DECRYPT_FAILED = EnvelopeOutcome.Ack(ReceiveResult.DecryptFailed(DecryptFailure.Invalid))
        val STORED = EnvelopeOutcome.Ack(ReceiveResult.Stored(MESSAGE_ID, startedCountdown = false))
    }
}
