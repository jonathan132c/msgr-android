package app.msgr.android

import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.notify.MessageNotifier
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-20.1-ANDROID AC1, read back from the system through NotificationManagerCompat.getNotificationChannel: the app's
 * start (MessageNotifier.createChannel, which MsgrApp.onCreate calls) leaves a "messages_v2" channel sounding
 * raw/notification and no "messages" channel — on a fresh install, and on an install that already had the old
 * soundless channel. The ids are literals on purpose: the test pins the ids the system holds, not the constants.
 */
@RunWith(AndroidJUnit4::class)
class NotificationChannelTest {
    private val manager = NotificationManagerCompat.from(targetContext())

    @Before
    fun freshInstall() {
        manager.deleteNotificationChannel(LEGACY)
        manager.deleteNotificationChannel(CURRENT)
    }

    @After
    fun restore() {
        // Leave the channel the rest of the suite expects, as the app's own start does.
        MessageNotifier.createChannel(targetContext())
    }

    @Test
    fun aFreshInstallStartsWithTheSoundingChannelAndNoLegacyOne() {
        assertNull("precondition: no legacy channel", manager.getNotificationChannel(LEGACY))
        assertNull("precondition: no current channel", manager.getNotificationChannel(CURRENT))

        MessageNotifier.createChannel(targetContext())

        assertSoundingChannel()
    }

    @Test
    fun anInstallThatHadTheMessagesChannelLosesItAndGainsTheNewOne() {
        // The channel every build before MSGR-20.1-ANDROID created: "Messages", importance high, the default sound.
        manager.createNotificationChannel(
            NotificationChannelCompat
                .Builder(LEGACY, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName(targetContext().getString(R.string.notification_channel_messages))
                .build(),
        )
        assertNotNull("precondition: the legacy channel exists", manager.getNotificationChannel(LEGACY))

        MessageNotifier.createChannel(targetContext())

        assertSoundingChannel()
    }

    private fun assertSoundingChannel() {
        val current = manager.getNotificationChannel(CURRENT)
        assertNotNull("channel $CURRENT after the start; channels: ${channelIds()}", current)
        val sound = checkNotNull(current).sound
        assertTrue("$CURRENT's sound URI is $sound", sound?.toString().orEmpty().endsWith("/raw/notification"))
        assertEquals("$CURRENT's importance", NotificationManagerCompat.IMPORTANCE_HIGH, current.importance)
        assertNull("channel $LEGACY after the start; channels: ${channelIds()}", manager.getNotificationChannel(LEGACY))
    }

    private fun channelIds(): List<String> = manager.notificationChannels.map { it.id }

    private companion object {
        const val CURRENT = "messages_v2"
        const val LEGACY = "messages"
    }
}
