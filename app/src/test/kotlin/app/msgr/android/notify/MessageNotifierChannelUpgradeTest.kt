package app.msgr.android.notify

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.service.notification.NotificationListenerService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * MSGR-11.127-ANDROID: the upgrade from the legacy "messages" channel to messages_v2 keeps the user's importance and
 * lock-screen visibility. Calls the real MessageNotifier.createChannel and reads the channels back from the system.
 * The ids are literals so the test pins what the system holds, not the constants.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MessageNotifierChannelUpgradeTest {
    private lateinit var context: Application
    private lateinit var manager: NotificationManager

    @Before
    fun freshInstall() {
        context = RuntimeEnvironment.getApplication()
        manager = context.getSystemService(NotificationManager::class.java)
        manager.deleteNotificationChannel(LEGACY)
        manager.deleteNotificationChannel(CURRENT)
    }

    @Test
    fun `an upgrade keeps the legacy channel's lowered importance and secret lock-screen visibility`() {
        legacy(NotificationManager.IMPORTANCE_LOW, Notification.VISIBILITY_SECRET)

        MessageNotifier.createChannel(context)

        val current = current()
        assertEquals("$CURRENT importance", NotificationManager.IMPORTANCE_LOW, current.importance)
        assertEquals("$CURRENT lock-screen visibility", Notification.VISIBILITY_SECRET, current.lockscreenVisibility)
        assertSoundAndNoLegacy(current)
    }

    @Test
    fun `an upgrade keeps a legacy channel the user turned off as off`() {
        legacy(NotificationManager.IMPORTANCE_NONE, Notification.VISIBILITY_PRIVATE)

        MessageNotifier.createChannel(context)

        val current = current()
        assertEquals("$CURRENT importance", NotificationManager.IMPORTANCE_NONE, current.importance)
        assertEquals("$CURRENT lock-screen visibility", Notification.VISIBILITY_PRIVATE, current.lockscreenVisibility)
        assertSoundAndNoLegacy(current)
    }

    @Test
    fun `a fresh install gets the defaults`() {
        MessageNotifier.createChannel(context)

        val current = current()
        assertEquals("$CURRENT importance", NotificationManager.IMPORTANCE_HIGH, current.importance)
        assertEquals(
            "$CURRENT lock-screen visibility",
            NotificationListenerService.Ranking.VISIBILITY_NO_OVERRIDE,
            current.lockscreenVisibility,
        )
        assertSoundAndNoLegacy(current)
    }

    @Test
    fun `once the new channel exists a later start copies nothing`() {
        MessageNotifier.createChannel(context)
        // A legacy channel appearing again (it cannot in production) must not overwrite the existing channel.
        legacy(NotificationManager.IMPORTANCE_LOW, Notification.VISIBILITY_SECRET)

        MessageNotifier.createChannel(context)

        val current = current()
        assertEquals("$CURRENT importance", NotificationManager.IMPORTANCE_HIGH, current.importance)
        assertEquals(
            "$CURRENT lock-screen visibility",
            NotificationListenerService.Ranking.VISIBILITY_NO_OVERRIDE,
            current.lockscreenVisibility,
        )
        assertSoundAndNoLegacy(current)
    }

    @Test
    fun `the carry-over rule falls back to the defaults for missing or unspecified values`() {
        assertEquals(
            ChannelCarryOver(NotificationManager.IMPORTANCE_HIGH, null),
            ChannelCarryOver.from(null, null),
        )
        assertEquals(
            ChannelCarryOver(NotificationManager.IMPORTANCE_HIGH, null),
            ChannelCarryOver.from(
                NotificationManager.IMPORTANCE_UNSPECIFIED,
                NotificationListenerService.Ranking.VISIBILITY_NO_OVERRIDE,
            ),
        )
        assertEquals(
            ChannelCarryOver(NotificationManager.IMPORTANCE_DEFAULT, Notification.VISIBILITY_PUBLIC),
            ChannelCarryOver.from(NotificationManager.IMPORTANCE_DEFAULT, Notification.VISIBILITY_PUBLIC),
        )
    }

    private fun legacy(
        importance: Int,
        visibility: Int,
    ) {
        manager.createNotificationChannel(
            NotificationChannel(LEGACY, "Messages", importance).apply { lockscreenVisibility = visibility },
        )
        val stored = checkNotNull(manager.getNotificationChannel(LEGACY)) { "precondition: legacy channel exists" }
        assertEquals("precondition: legacy importance", importance, stored.importance)
        assertEquals("precondition: legacy visibility", visibility, stored.lockscreenVisibility)
    }

    private fun current(): NotificationChannel = checkNotNull(manager.getNotificationChannel(CURRENT)) {
        "channel $CURRENT after the start; channels: ${manager.notificationChannels.map { it.id }}"
    }

    private fun assertSoundAndNoLegacy(current: NotificationChannel) {
        assertEquals(
            "$CURRENT sound",
            "android.resource://${context.packageName}/raw/notification",
            current.sound?.toString(),
        )
        assertNull("channel $LEGACY after the start", manager.getNotificationChannel(LEGACY))
    }

    private companion object {
        const val CURRENT = "messages_v2"
        const val LEGACY = "messages"
    }
}
