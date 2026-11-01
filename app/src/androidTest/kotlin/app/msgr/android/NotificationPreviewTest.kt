package app.msgr.android

import android.app.Activity
import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import app.msgr.android.messaging.LiveDelivery
import app.msgr.android.notify.MessageNotifier
import app.msgr.android.notify.PendingOpen
import app.msgr.android.push.MsgrMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * MSGR-3.11-ANDROID, instrumented over the REAL incoming-message path: a peer's PQXDH ciphertext is served by a TLS
 * relay stand-in, LiveDelivery's drain (the call an FCM wake makes) fetches it, msgr.db's protocol store decrypts it on
 * this device, and MessageNotifier posts — read back from the system's own shade. Previews on shows the decrypted text;
 * previews off, app lock, and a message with no text all show only "New message" in every field, including the
 * lock-screen public version; the setting survives a reopened msgr.db; a tap still opens the conversation; and the
 * relay never carried the plaintext. Turning previews off redacts what is already in the shade: NotificationRedactionTest
 * (MSGR-11.39-ANDROID), kept apart because its compose rule would run MainActivity's effects under the test clock here.
 */
@RunWith(AndroidJUnit4::class)
class NotificationPreviewTest {
    private val mailbox = MailboxServer()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(FreshMsgrDbRule()).around(SeededCredentialsRule()).around(mailbox)

    private val context = targetContext()
    private val genericTitle = context.getString(R.string.notification_generic_title)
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

    @Test
    fun previewsOnShowTheTextDecryptedOnThisDeviceWhilePublicStaysGeneric() {
        val body = uniqueBody()

        val (posted, conversation) = deliver(body)

        assertDetailed(posted.notification, conversation, body, "previews on")
        assertNoPlaintextOnTheRelay(body)
    }

    @Test
    fun previewsOffShowOnlyNewMessageAndTheBodyAppearsInNoField() {
        runBlocking { msgrDb().privacy.setNotificationPreviews(false) }
        val body = uniqueBody()

        val (posted, _) = deliver(body)

        assertGenericEverywhere(posted.notification, body)
        assertNoPlaintextOnTheRelay(body)
    }

    /**
     * MSGR-3.18-ANDROID: the switch takes effect for the very next message, in this one process — on, off, on again,
     * with no restart and no reopened msgr.db between deliveries. MessageNotifier reads msgr.db's setting once per post,
     * so a setting cached at startup (or read once by the runtime) would show the previous state's text here. Each
     * delivery comes from a new peer, so each reads its own conversation's notification, never an earlier one.
     */
    @Test
    fun previewsToggleTakesEffectForTheNextIncomingMessageWithoutRestart() {
        runBlocking { msgrDb().privacy.setNotificationPreviews(true) }
        val first = uniqueBody()
        val (shown, firstConversation) = deliver(first)
        assertDetailed(shown.notification, firstConversation, first, "previews on, first delivery")

        runBlocking { msgrDb().privacy.setNotificationPreviews(false) }
        val second = uniqueBody()
        val (hidden, _) = deliver(second)
        assertGenericEverywhere(hidden.notification, second)

        runBlocking { msgrDb().privacy.setNotificationPreviews(true) }
        val third = uniqueBody()
        val (shownAgain, thirdConversation) = deliver(third)
        assertDetailed(shownAgain.notification, thirdConversation, third, "previews on again, third delivery")
        assertNoPlaintextOnTheRelay(third)
    }

    @Test
    fun appLockKeepsTheNotificationGenericEvenWithPreviewsOn() {
        runBlocking {
            msgrDb().privacy.setNotificationPreviews(true)
            msgrDb().privacy.setAppLock(true)
        }
        val body = uniqueBody()

        val (posted, _) = deliver(body)

        assertGenericEverywhere(posted.notification, body)
    }

    @Test
    fun aMessageWithNoTextIsGenericEvenWithPreviewsOn() {
        // Before MSGR-3.11 this posted a "detailed" notification with an empty text under the conversation title.
        val (posted, conversation) = deliver("")

        val notification = posted.notification
        assertEquals("title", genericTitle, notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertEquals("text", newMessage, notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
        val title = conversation.second
        if (title != null && title != genericTitle) {
            assertFalse("conversation title leaked: ${notification.allText()}", title in notification.allText())
        }
    }

    @Test
    fun previewsOffSurviveAReopenedDatabaseAsANewProcessWouldSee() {
        runBlocking { msgrDb().privacy.setNotificationPreviews(false) }
        // A new process opens msgr.db afresh (and Messaging rebuilds its runtime over it): nothing is held in memory.
        closeMsgrDb()
        val reread = runBlocking { msgrDb().privacy.privacy.first().notificationPreviews }
        assertFalse("notification_previews after reopening msgr.db: $reread", reread)
        val body = uniqueBody()

        val (posted, _) = deliver(body)

        assertGenericEverywhere(posted.notification, body)
    }

    @Test
    fun tappingTheNotificationOpensItsConversation() {
        runBlocking { msgrDb().privacy.setNotificationPreviews(false) }
        val (posted, conversation) = deliver(uniqueBody())
        val conversationId = conversation.first
        val contentIntent = checkNotNull(posted.notification.contentIntent) { "no content intent" }
        // The intent still targets MainActivity with the per-conversation request code, whatever the preview setting.
        val expected =
            PendingIntent.getActivity(
                context,
                conversationId.hashCode(),
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE,
            )
        assertEquals("content intent target", expected, contentIntent)

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val monitor = instrumentation.addMonitor(MainActivity::class.java.name, null, false)
        try {
            sendFromTest(contentIntent)
            val activity =
                checkNotNull(monitor.waitForActivityWithTimeout(ASYNC_TIMEOUT_MS)) { "MainActivity not opened" }
            val opened = activity.intent.getStringExtra(MessageNotifier.EXTRA_CONVERSATION_ID)
            finishAndAwaitDestroyed(activity)
            assertEquals("conversation the tap opens", conversationId, opened)
        } finally {
            instrumentation.removeMonitor(monitor)
            // MainActivity recorded the tap in the process-wide PendingOpen, and it can finish before its shell
            // consumed it; left set, the next test's launch would open this conversation instead of the chat list.
            PendingOpen.conversationId.value?.let(PendingOpen::consume)
        }
    }

    /**
     * The FCM-started path itself: a push carrying only data["wake"] = "1" reaches MsgrMessagingService, whose drain
     * posts the notification; with previews off it is generic, and neither the push nor the relay carried the text.
     */
    @Test
    fun aContentFreeWakePushDrainsAndPostsAGenericNotification() {
        runBlocking { msgrDb().privacy.setNotificationPreviews(false) }
        val peer = Peer()
        val body = uniqueBody()
        val (guid, json) = peer.envelope(body)
        mailbox.enqueue(guid, json)
        val push = RemoteMessage.Builder("msgr@fcm.googleapis.com").addData("wake", "1").build()

        MsgrMessagingService().also(::attach).onMessageReceived(push)

        assertEquals("push data", mapOf("wake" to "1"), push.data)
        val conversationId = conversationOf(peer).first
        assertGenericEverywhere(awaitNotification(context, conversationId).notification, body)
        assertNoPlaintextOnTheRelay(body)
    }

    private fun deliver(body: String): Pair<StatusBarNotification, Pair<String, String?>> = mailbox.deliver(context, body)

    /**
     * The shade shows [conversation]'s title and exactly [body] (text and big text, string equality), while the
     * lock-screen version stays generic; [state] names which delivery a failure is about.
     */
    private fun assertDetailed(
        notification: Notification,
        conversation: Pair<String, String?>,
        body: String,
        state: String,
    ) {
        val title = conversation.second ?: genericTitle
        val extras = notification.extras
        assertEquals("$state: title", title, extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertEquals("$state: text", body, extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
        assertEquals("$state: big text", body, extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString())
        assertGenericPublicVersion(notification, body)
    }

    /**
     * No plaintext crossed the relay in either direction. [MailboxServer.served] holds only bodies the stand-in built
     * from its own queued ciphertext, so on its own this could never fail (MSGR-11.39-ANDROID); [MailboxServer.received]
     * is what the app actually sent — first pinned non-vacuous (the drain's fetch and its ack were observed), then
     * searched for the body.
     */
    private fun assertNoPlaintextOnTheRelay(body: String) {
        assertTrue("the relay served nothing", mailbox.served.isNotEmpty())
        assertFalse("plaintext crossed the relay", mailbox.served.any { body in it })
        assertTrue(
            "the relay received no mailbox fetch: ${mailbox.received}",
            mailbox.awaitReceived { it.startsWith("GET /v1/messages") },
        )
        assertTrue(
            "the relay received no ack: ${mailbox.received}",
            mailbox.awaitReceived { it.startsWith("DELETE /v1/messages/") },
        )
        val leaked = mailbox.received.filter { body in it }
        assertTrue("plaintext sent to the relay: $leaked", leaked.isEmpty())
    }

    /** Gives a directly constructed service the app's context, as the system does before onMessageReceived. */
    private fun attach(service: MsgrMessagingService) {
        val attachBase = ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
        attachBase.isAccessible = true
        attachBase.invoke(service, context)
    }

    /** Sends [intent] as the shade would on a tap (on API 34+ the sender must allow the activity start). */
    private fun sendFromTest(intent: PendingIntent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val options =
                ActivityOptions
                    .makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            intent.send(context, 0, null, null, null, null, options.toBundle())
        } else {
            intent.send()
        }
    }

    /**
     * Finishes [activity] and waits, bounded, for its DESTROYED stage: the monitor hands the activity over before its
     * onCreate ran, so only then is the PendingOpen it records certain to be set (and safe to clear).
     */
    private fun finishAndAwaitDestroyed(activity: Activity) {
        val destroyed = CountDownLatch(1)
        val callback =
            ActivityLifecycleCallback { changed, stage ->
                if (changed === activity && stage == Stage.DESTROYED) destroyed.countDown()
            }
        val registry = ActivityLifecycleMonitorRegistry.getInstance()
        registry.addLifecycleCallback(callback)
        try {
            activity.finish()
            assertTrue("MainActivity not destroyed", destroyed.await(ASYNC_TIMEOUT_MS, TimeUnit.MILLISECONDS))
        } finally {
            registry.removeLifecycleCallback(callback)
        }
    }

    private fun uniqueBody(): String = "preview-${UUID.randomUUID()}"
}
