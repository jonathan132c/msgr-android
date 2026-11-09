package app.msgr.android

import androidx.core.app.NotificationManagerCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.messaging.LiveDelivery
import app.msgr.android.notify.MessageNotifier
import app.msgr.android.notify.MessageSounds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.UUID

/**
 * MSGR-20.4-ANDROID AC3, over MessageNotifier itself (no activity resumed, so its background branch runs): with
 * msgr.db's in_app_sounds off, a peer's message drained as an FCM wake does is still posted on messages_v2, and that
 * channel, read back from the system, still sounds raw/notification — the switch silences only the in-app tones. Two
 * separate assertions: the post, and the channel's sound. No in-app tone plays either (the recording player reads the
 * production switch). This complements MessageNotifierInAppSoundsIndependenceTest, the required JVM unit test over
 * the actual notifier with Robolectric, with a device check through delivery, decryption and the system manager.
 */
@RunWith(AndroidJUnit4::class)
class InAppSoundsNotificationTest {
    private val mailbox = MailboxServer()
    private val sounds = RecordingSoundsRule(soundsEnabled = MessageSounds::inAppSoundsOn)

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(mailbox)
            .around(sounds)

    private val context = targetContext()
    private val manager = NotificationManagerCompat.from(context)

    @Before
    fun background() {
        // Notifications post only while the app is NOT in the foreground; reset leaves the foreground state.
        LiveDelivery.resetForTest()
        MessageNotifier.createChannel(context)
        manager.cancelAll()
    }

    @After
    fun clear() {
        LiveDelivery.resetForTest()
        manager.cancelAll()
    }

    @Test
    fun withInAppSoundsOffABackgroundMessageIsStillPostedOnTheSoundingChannel() {
        runBlocking { msgrDb().privacy.setInAppSounds(false) }
        val stored = runBlocking { msgrDb().privacy.privacy.first().inAppSounds }
        assertFalse("precondition: in_app_sounds stored off, read $stored", stored)
        val body = "sounds-off-${UUID.randomUUID()}"

        val (posted, conversation) = mailbox.deliver(context, body)

        assertEquals("posted for the message's conversation", conversation.first, posted.tag)
        assertEquals("the posted notification's channel", CURRENT, posted.notification.channelId)
        val channel = manager.getNotificationChannel(CURRENT)
        assertNotNull("channel $CURRENT; channels: ${manager.notificationChannels.map { it.id }}", channel)
        val sound = checkNotNull(channel).sound
        assertTrue("$CURRENT's sound URI is $sound", sound?.toString().orEmpty().endsWith("/raw/notification"))
        assertEquals("$CURRENT's importance", NotificationManagerCompat.IMPORTANCE_HIGH, channel.importance)
        assertEquals("in-app incoming tones", 0, sounds.incoming.get())
        assertFalse("the switch the tones read", MessageSounds.inAppSoundsOn())
    }

    private companion object {
        /** A literal on purpose, like NotificationChannelTest: the id the system holds, not the constant. */
        const val CURRENT = "messages_v2"
    }
}
