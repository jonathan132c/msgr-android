package app.msgr.android.notify

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.os.Bundle
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.groups.GroupMember
import app.msgr.core.groups.GroupRecord
import app.msgr.core.groups.GroupRole
import app.msgr.core.messaging.EnvelopeOutcome
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.settings.Settings
import app.msgr.core.settings.SettingsStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * MSGR-33.9-ANDROID AC5 (notification half): the real MessageNotifier.onOutcome — with no activity resumed, as in the
 * background — over Mara's chat that requires screenshot blocking while block_screenshots is off posts ONE notification
 * on messages_v2 whose text is "New message" and whose every extra, public version included, holds neither her name nor
 * the message. The unlocked control (block_screenshots on, everything else equal) posts the detailed form, so the rule
 * is the lock and not the previews switch. A policy or lock outcome posts nothing and never even looks a message up.
 * Only msgr.db's collaborators are mocked; a plain Application keeps MsgrApp's network and database out.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MessageNotifierScreenshotLockTest {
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

    /** Every extra of the notification and of its lock-screen version, as Bundle's own toString prints them. */
    private fun everyExtra(notification: Notification): String = buildString {
        fun add(extras: Bundle?) = extras?.let { append(it.toString()).append('|') }
        add(notification.extras)
        add(notification.publicVersion?.extras)
    }

    @Test
    fun `a locked chat posts New message with neither the sender nor the text anywhere in the notification`() {
        Mockito.`when`(runtime.db.screenshots.theirs(PEER)).thenReturn(true)
        runBlocking { settings.setBlockScreenshots(false) }

        runBlocking { MessageNotifier.onOutcome(context, runtime, STORED, foreground = false) }

        val posted = manager.activeNotifications
        assertEquals("notifications", 1, posted.size)
        val notification = posted.single().notification
        assertEquals("posted channel", "messages_v2", notification.channelId)
        assertEquals("posted text", "New message", notification.extras.getString(Notification.EXTRA_TEXT))
        val everything = everyExtra(notification)
        assertFalse("the sender in $everything", TITLE in everything)
        assertFalse("the message in $everything", BODY in everything)
    }

    @Test
    fun `the same message with block_screenshots on posts the detailed form`() {
        Mockito.`when`(runtime.db.screenshots.theirs(PEER)).thenReturn(true)
        runBlocking { settings.setBlockScreenshots(true) }

        runBlocking { MessageNotifier.onOutcome(context, runtime, STORED, foreground = false) }

        val notification = manager.activeNotifications.single().notification
        assertEquals("posted title", TITLE, notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("posted text", BODY, notification.extras.getString(Notification.EXTRA_TEXT))
    }

    @Test
    fun `a chat that does not require blocking posts the detailed form whatever the setting says`() {
        Mockito.`when`(runtime.db.screenshots.theirs(PEER)).thenReturn(false)
        runBlocking { settings.setBlockScreenshots(false) }

        runBlocking { MessageNotifier.onOutcome(context, runtime, STORED, foreground = false) }

        val notification = manager.activeNotifications.single().notification
        assertEquals("posted text", BODY, notification.extras.getString(Notification.EXTRA_TEXT))
    }

    @Test
    fun `a group whose flag is on is locked the same way`() {
        val group =
            ConversationRow(id = GROUP, kind = ConversationKind.Group, title = "Tenants Union")
        Mockito.`when`(runtime.conversations.conversationNow(GROUP)).thenReturn(group)
        Mockito.`when`(runtime.dao.message("g1")).thenReturn(
            MessageRow(id = "g1", conversationId = GROUP, senderAci = PEER, sentAt = 2, body = BODY),
        )
        Mockito.`when`(runtime.db.groups.group(GROUP)).thenReturn(
            GroupRecord(GROUP, 1, listOf(GroupMember(SELF, GroupRole.Member)), blockScreenshotters = true),
        )
        runBlocking { settings.setBlockScreenshots(false) }

        runBlocking {
            MessageNotifier.onOutcome(
                context,
                runtime,
                EnvelopeOutcome.Ack(ReceiveResult.Stored("g1", startedCountdown = false)),
                foreground = false,
            )
        }

        val notification = manager.activeNotifications.single().notification
        assertEquals("posted text", "New message", notification.extras.getString(Notification.EXTRA_TEXT))
        val everything = everyExtra(notification)
        assertFalse("the group's name or the message in $everything", "Tenants" in everything)
    }

    @Test
    fun `a screenshot policy or lock outcome posts nothing and looks nothing up`() {
        runBlocking {
            listOf(ReceiveResult.ScreenshotPolicyUpdated, ReceiveResult.ScreenshotLockUpdated).forEach { result ->
                MessageNotifier.onOutcome(context, runtime, EnvelopeOutcome.Ack(result), foreground = false)

                assertEquals("notifications after $result", 0, manager.activeNotifications.size)
            }
            verify(runtime.dao, never()).message(anyString())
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
        const val GROUP = "group-1"
        const val TITLE = "Mara"
        const val BODY = "meet at nine"
        val STORED = EnvelopeOutcome.Ack(ReceiveResult.Stored(MESSAGE_ID, startedCountdown = false))
    }
}
