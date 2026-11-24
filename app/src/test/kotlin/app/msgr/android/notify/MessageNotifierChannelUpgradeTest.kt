package app.msgr.android.notify

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.service.notification.NotificationListenerService
import app.msgr.android.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * MSGR-11.127-ANDROID: the upgrade from the legacy "messages" channel to messages_v2 keeps the user's importance and
 * lock-screen visibility. Calls the real MessageNotifier.createChannel and reads the channels back from the system.
 * Importance is carried on the channel; visibility is carried per posted notification (the platform drops an
 * app-supplied channel visibility on a device, so no assertion here claims the channel keeps it).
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
    fun `an upgrade keeps the legacy channel's lowered importance and records its secret lock-screen visibility`() {
        legacy(NotificationManager.IMPORTANCE_LOW, Notification.VISIBILITY_SECRET)

        MessageNotifier.createChannel(context)

        val current = current()
        assertEquals("$CURRENT importance", NotificationManager.IMPORTANCE_LOW, current.importance)
        // Not put on the channel: on a device the platform overwrites it with "no override" (see ChannelCarryOver).
        assertNoChannelVisibility(current)
        assertEquals("carried visibility", Notification.VISIBILITY_SECRET, CarriedLockScreen.carried(context))
        assertSoundAndNoLegacy(current)
    }

    @Test
    fun `an upgrade keeps a legacy channel the user turned off as off`() {
        legacy(NotificationManager.IMPORTANCE_NONE, Notification.VISIBILITY_PRIVATE)

        MessageNotifier.createChannel(context)

        val current = current()
        assertEquals("$CURRENT importance", NotificationManager.IMPORTANCE_NONE, current.importance)
        assertNoChannelVisibility(current)
        assertEquals("carried visibility", Notification.VISIBILITY_PRIVATE, CarriedLockScreen.carried(context))
        assertSoundAndNoLegacy(current)
    }

    @Test
    fun `a fresh install gets the defaults`() {
        MessageNotifier.createChannel(context)

        val current = current()
        assertEquals("$CURRENT importance", NotificationManager.IMPORTANCE_HIGH, current.importance)
        assertNoChannelVisibility(current)
        assertNull("carried visibility", CarriedLockScreen.carried(context))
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
        assertNoChannelVisibility(current)
        assertNull("carried visibility", CarriedLockScreen.carried(context))
        assertSoundAndNoLegacy(current)
    }

    /**
     * MSGR-11.142-ANDROID: a start that dies at the record step (simulated by a context whose "msgr.notify"
     * preferences throw) must not lose the legacy SECRET choice. The next start (the real context) still sees the
     * legacy channel and no messages_v2, so it records the visibility and completes the upgrade.
     */
    @Test
    fun `a crash between creating the new channel and recording the legacy visibility does not lose it`() {
        legacy(NotificationManager.IMPORTANCE_LOW, Notification.VISIBILITY_SECRET)

        val crashed = runCatching { MessageNotifier.createChannel(CrashingAtRecord(context)) }
        assertEquals(
            "the first start crashed at the record step: $crashed",
            CrashingAtRecord.MESSAGE,
            crashed.exceptionOrNull()?.message,
        )

        MessageNotifier.createChannel(context)

        val carried = CarriedLockScreen.carried(context)
        assertEquals("carried visibility (was $carried)", Notification.VISIBILITY_SECRET, carried)
        val current = current()
        assertEquals("$CURRENT importance", NotificationManager.IMPORTANCE_LOW, current.importance)
        assertSoundAndNoLegacy(current)
    }

    /** Delegates everything, except that opening the "msgr.notify" preferences throws: the crash at the record. */
    private class CrashingAtRecord(
        base: Context,
    ) : ContextWrapper(base) {
        override fun getSharedPreferences(
            name: String?,
            mode: Int,
        ): SharedPreferences {
            check(name != "msgr.notify") { MESSAGE }
            return super.getSharedPreferences(name, mode)
        }

        companion object {
            const val MESSAGE = "simulated crash at CarriedLockScreen.record"
        }
    }

    @Test
    fun `a secret notification follows the user's own later lock-screen choice for the new channel`() {
        val secret = Notification.VISIBILITY_SECRET
        val noOverride = NotificationListenerService.Ranking.VISIBILITY_NO_OVERRIDE
        assertEquals(secret, ChannelCarryOver.notificationVisibility(secret, noOverride))
        assertEquals(secret, ChannelCarryOver.notificationVisibility(secret, null))
        assertEquals(
            Notification.VISIBILITY_PRIVATE,
            ChannelCarryOver.notificationVisibility(secret, Notification.VISIBILITY_PUBLIC),
        )
        for (carried in listOf(null, Notification.VISIBILITY_PRIVATE, Notification.VISIBILITY_PUBLIC)) {
            assertEquals(
                "carried $carried",
                Notification.VISIBILITY_PRIVATE,
                ChannelCarryOver.notificationVisibility(carried, noOverride),
            )
        }
    }

    @Test
    fun `after an upgrade from a secret legacy channel every posted message notification is secret`() {
        legacy(NotificationManager.IMPORTANCE_HIGH, Notification.VISIBILITY_SECRET)
        MessageNotifier.createChannel(context)

        assertEquals("visibility posted after the upgrade", Notification.VISIBILITY_SECRET, postedVisibility())
    }

    @Test
    fun `without a secret legacy channel posted message notifications stay private with the generic public version`() {
        legacy(NotificationManager.IMPORTANCE_HIGH, Notification.VISIBILITY_PUBLIC)
        MessageNotifier.createChannel(context)

        assertEquals("visibility posted after the upgrade", Notification.VISIBILITY_PRIVATE, postedVisibility())
    }

    /**
     * Posts through MessageNotifier's own post path: a shown message notification is re-posted by [redactShown]
     * (MSGR-11.39), which builds it exactly like a new one. Returns the visibility the system holds for it.
     */
    private fun postedVisibility(): Int {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val shown =
            Notification
                .Builder(context, CURRENT)
                .setSmallIcon(R.drawable.ic_stat_message)
                .setContentText("seed")
                .build()
        manager.notify(TAG, 1, shown)

        MessageNotifier.redactShown(context)

        val posted = manager.activeNotifications.filter { it.tag == TAG && it.id == 1 }
        assertEquals("message notifications for $TAG: $posted", 1, posted.size)
        val notification = posted.single().notification
        val text = notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        assertEquals("posted text", context.getString(R.string.notification_new_message), text)
        return notification.visibility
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

    private fun assertNoChannelVisibility(current: NotificationChannel) {
        assertEquals(
            "$CURRENT lock-screen visibility",
            NotificationListenerService.Ranking.VISIBILITY_NO_OVERRIDE,
            current.lockscreenVisibility,
        )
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
        const val TAG = "conversation-1"
    }
}
