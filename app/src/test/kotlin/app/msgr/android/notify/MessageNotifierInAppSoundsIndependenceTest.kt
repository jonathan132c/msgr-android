package app.msgr.android.notify

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.messaging.EnvelopeOutcome
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.settings.Settings
import app.msgr.core.settings.SettingsStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.mockito.Mockito.RETURNS_DEEP_STUBS
import org.mockito.Mockito.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * MSGR-20.4 AC3: call the real MessageNotifier and inspect its posted notification and channel on the JVM.
 * Only the database collaborators are mocked; Settings, notification construction and channel creation are real.
 * A plain Application avoids starting MsgrApp's network, encrypted database and background jobs in this unit test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MessageNotifierInAppSoundsIndependenceTest {
    private lateinit var context: Application
    private lateinit var manager: NotificationManager
    private lateinit var runtime: MessagingRuntime
    private lateinit var settings: Settings

    @Before
    fun background() {
        context = RuntimeEnvironment.getApplication()
        manager = context.getSystemService(NotificationManager::class.java)
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        InAppBannerController.state.activityResumed = false
        settings = Settings(MemorySettingsStorage())
        runtime = mock(MessagingRuntime::class.java, RETURNS_DEEP_STUBS)
        Mockito.`when`(runtime.selfAci).thenReturn(SELF)
        Mockito.`when`(runtime.db.privacy).thenReturn(settings)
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
    fun `background notifications keep their channel and sound through on off on toggles`() {
        runBlocking {
            val original = checkNotNull(manager.getNotificationChannel(CHANNEL))
            val sound = original.sound
            val attributes = original.audioAttributes
            assertEquals(
                "bundled notification sound",
                "android.resource://${context.packageName}/raw/notification",
                sound?.toString(),
            )
            assertEquals("channel importance", NotificationManager.IMPORTANCE_HIGH, original.importance)

            for (enabled in listOf(true, false, true)) {
                settings.setInAppSounds(enabled)
                assertEquals("stored in_app_sounds", enabled, settings.privacy.first().inAppSounds)
                assertFalse("background precondition", InAppBannerController.state.activityResumed)
                manager.cancelAll()

                MessageNotifier.createChannel(context)
                MessageNotifier.onOutcome(context, runtime, STORED, foreground = false)

                // onOutcome is awaited, and Robolectric's NotificationManager records notify() synchronously.
                val posted = manager.activeNotifications
                assertEquals("notification count with in_app_sounds=$enabled", 1, posted.size)
                assertEquals("conversation tag", CONVERSATION, posted.single().tag)
                val notification = posted.single().notification
                assertEquals("posted channel with in_app_sounds=$enabled", CHANNEL, notification.channelId)
                assertEquals("posted title", TITLE, notification.extras.getString(Notification.EXTRA_TITLE))
                assertEquals("posted body", BODY, notification.extras.getString(Notification.EXTRA_TEXT))
                val channel = manager.getNotificationChannel(CHANNEL)
                assertNotNull("channel still exists with in_app_sounds=$enabled", channel)
                assertEquals("channel sound with in_app_sounds=$enabled", sound, checkNotNull(channel).sound)
                assertEquals("channel audio attributes", attributes, channel.audioAttributes)
                assertEquals("channel importance", original.importance, channel.importance)
            }
        }
    }

    @Test
    fun `a background acknowledgement without a stored message still posts nothing with sounds off`() {
        runBlocking {
            settings.setInAppSounds(false)

            MessageNotifier.onOutcome(context, runtime, EnvelopeOutcome.Ack(null), foreground = false)

            assertEquals("notifications for an acknowledgement", 0, manager.activeNotifications.size)
        }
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

        // Literals pin the system contract independently of MessageNotifier's constants.
        const val CHANNEL = "messages_v2"
        val STORED = EnvelopeOutcome.Ack(ReceiveResult.Stored(MESSAGE_ID, startedCountdown = false))
    }
}
