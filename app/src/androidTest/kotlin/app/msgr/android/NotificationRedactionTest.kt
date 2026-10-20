package app.msgr.android

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isOff
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.core.app.NotificationManagerCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.messaging.LiveDelivery
import app.msgr.android.notify.MessageNotifier
import app.msgr.android.ui.privacy.PrivacyRoute
import app.msgr.android.ui.privacy.PrivacyTags
import app.msgr.android.ui.theme.MsgrTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.UUID

/**
 * MSGR-11.39-ANDROID, over the same real incoming-message path as NotificationPreviewTest: a notification posted with
 * previews on shows the text; turning previews off through the real Privacy switch then redacts it IN the shade.
 *
 * Its own class because it needs a compose rule, and a compose rule installs the test clock for every composition in
 * the process — under it, NotificationPreviewTest's tap test would run MainActivity's effects before its NavHost
 * (composed later, inside the Scaffold's subcomposition) has a graph.
 */
@RunWith(AndroidJUnit4::class)
class NotificationRedactionTest {
    private val mailbox = MailboxServer()

    // Empty: the screen is shown only after the notification was posted in the background.
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(mailbox)
            .around(compose)

    private val context = targetContext()
    private val newMessage = context.getString(R.string.notification_new_message)

    @Before
    fun background() {
        // Notifications post only while the app is NOT in the foreground; reset leaves the foreground state.
        LiveDelivery.resetForTest()
        MessageNotifier.createChannel(context)
        NotificationManagerCompat.from(context).cancelAll()
    }

    @After
    fun clear() {
        LiveDelivery.resetForTest()
        NotificationManagerCompat.from(context).cancelAll()
    }

    /**
     * Same conversation, generic in every field, its original time kept, no second alert, the tap still opening the
     * conversation.
     */
    @Test
    fun turningPreviewsOffRedactsNotificationsAlreadyInTheShade() {
        val body = "preview-${UUID.randomUUID()}"
        val (posted, conversation) = mailbox.deliver(context, body)
        val conversationId = conversation.first
        val text = posted.notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        assertEquals("text before turning previews off", body, text)

        // Launched only now: a foreground app gets no notification, so the message was delivered first.
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent { MsgrTheme { PrivacyRoute(onBack = {}, onOpenUsername = {}) } }
            }
            compose.tapPrivacyRow(PrivacyTags.NOTIFICATION_PREVIEWS)
            compose.awaitNode(hasTestTag(PrivacyTags.NOTIFICATION_PREVIEWS) and isOff())

            val redacted =
                awaitNotification(context, conversationId) { shown ->
                    shown.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() == newMessage &&
                        shown.allText().none { body in it }
                }.notification
            assertGenericEverywhere(redacted, body)
            assertEquals("time kept", posted.notification.`when`, redacted.`when`)
            val alertOnce = redacted.flags and Notification.FLAG_ONLY_ALERT_ONCE
            assertEquals("alerts again: flags ${redacted.flags}", Notification.FLAG_ONLY_ALERT_ONCE, alertOnce)
            val expected =
                PendingIntent.getActivity(
                    context,
                    conversationId.hashCode(),
                    Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE,
                )
            assertEquals("content intent target", expected, redacted.contentIntent)
        }
        val stored = runBlocking { msgrDb().privacy.privacy.first().notificationPreviews }
        assertFalse("notification_previews after the switch: $stored", stored)
    }
}
