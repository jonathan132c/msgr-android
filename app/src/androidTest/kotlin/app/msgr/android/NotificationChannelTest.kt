package app.msgr.android

import android.app.NotificationChannel
import android.app.NotificationManager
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

    /**
     * MSGR-11.127-ANDROID: a customized legacy channel's importance survives the upgrade. Lock-screen visibility is
     * not checked here: the platform overwrites an app-supplied lockscreenVisibility with the package default
     * ("no override", -1000) when it first creates a channel, so an app can neither seed a customized legacy channel
     * nor set one on messages_v2 (read back on mediumPhoneApi35: VISIBILITY_SECRET in, -1000 out). The carry-over
     * rule itself is pinned on the JVM (MessageNotifierChannelUpgradeTest).
     *
     * Runs createChannel's body over ids unique to this run: the platform un-deletes a re-created id with its old
     * settings and an app can never raise importance again, so lowering the real messages_v2 here would leave it at
     * LOW for every later test (seen: the two tests above then read importance 2).
     */
    @Test
    fun anUpgradeKeepsTheLegacyChannelsImportance() {
        val run = System.nanoTime()
        val legacyId = "test_legacy_$run"
        val currentId = "test_current_$run"
        try {
            val name = targetContext().getString(R.string.notification_channel_messages)
            manager.createNotificationChannel(NotificationChannel(legacyId, name, LOW))
            val legacy = checkNotNull(manager.getNotificationChannel(legacyId)) { "precondition: $legacyId exists" }
            assertEquals("precondition: legacy importance", LOW, legacy.importance)

            MessageNotifier.migrateChannel(targetContext(), currentId, legacyId)

            val current = checkNotNull(manager.getNotificationChannel(currentId)) { "channels: ${channelIds()}" }
            val sound = current.sound
            assertTrue("$currentId's sound URI is $sound", sound?.toString().orEmpty().endsWith("/raw/notification"))
            assertEquals("$currentId's importance", LOW, current.importance)
            assertNull("$legacyId after the upgrade: ${channelIds()}", manager.getNotificationChannel(legacyId))
        } finally {
            manager.deleteNotificationChannel(legacyId)
            manager.deleteNotificationChannel(currentId)
        }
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
        const val LOW = NotificationManager.IMPORTANCE_LOW
    }
}
