package app.msgr.android

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import androidx.core.app.NotificationManagerCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.LiveDelivery
import app.msgr.android.messaging.Messaging
import app.msgr.android.notify.InAppBannerController
import app.msgr.android.notify.MessageNotifier
import app.msgr.android.push.MsgrMessagingService
import app.msgr.core.content.Content
import app.msgr.core.content.TypingAction
import app.msgr.core.messaging.EnvelopeType
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.UUID

/**
 * MSGR-3.21-ANDROID, instrumented over the FCM-wake background path: a peer's typing started and typing stopped, each
 * a `typing` PQXDH envelope served by the TLS relay stand-in, reach the app through a content-free wake push to the
 * real MsgrMessagingService with no activity resumed — each is decrypted on device (the peer shows as typing, then
 * not) and acknowledged, and the shade stays empty. A real text from the same peer through the identical wake then
 * posts exactly one notification, so an empty shade means "typing never posts", not "the wake path is broken".
 */
@RunWith(AndroidJUnit4::class)
class TypingNotificationTest {
    private val mailbox = MailboxServer()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(FreshMsgrDbRule()).around(SeededCredentialsRule()).around(mailbox)

    private val context = targetContext()
    private val manager = context.getSystemService(NotificationManager::class.java)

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
    fun typingStartAndStopThroughAWakePostNothingWhileARealMessageThroughTheSameWakePostsOne() {
        assertFalse("background precondition: an activity is resumed", InAppBannerController.state.activityResumed)
        val peer = Peer()

        wakeWith(peer, Content.Typing(TypingAction.Started, System.currentTimeMillis()), EnvelopeType.TYPING)
        assertTrue("the started envelope was not decoded as typing", runtimeTyping(peer))
        assertEquals("notifications after typing started", emptyList<String>(), shown())

        wakeWith(peer, Content.Typing(TypingAction.Stopped, System.currentTimeMillis()), EnvelopeType.TYPING)
        assertFalse("the stopped envelope was not decoded as typing", runtimeTyping(peer))
        assertEquals("notifications after typing stopped", emptyList<String>(), shown())
        assertNull("typing opened a conversation", directConversation(peer))

        val body = "typing-control-${UUID.randomUUID()}"
        wakeWith(peer, Content.Text(System.currentTimeMillis(), body), EnvelopeType.PREKEY)
        val conversationId = checkNotNull(directConversation(peer)) { "the text was not decrypted and stored" }
        val posted = awaitNotification(context, conversationId).notification
        assertEquals("posted body", body, posted.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
        assertEquals("posted channel", CHANNEL, posted.channelId)
        assertEquals("notifications after the text", listOf(conversationId), shown())
    }

    /**
     * Serves [document] from [peer] tagged [type], wakes MsgrMessagingService with a content-free push, and waits —
     * bounded, on the relay's own record — for the envelope's acknowledgement, which the bridge sends only after
     * MessageNotifier.onOutcome returned.
     */
    private fun wakeWith(
        peer: Peer,
        document: Content,
        type: String,
    ) {
        val (guid, json) = peer.envelopeOf(document, type)
        mailbox.enqueue(guid, json)
        val push = RemoteMessage.Builder("msgr@fcm.googleapis.com").addData("wake", "1").build()

        MsgrMessagingService().also(::attach).onMessageReceived(push)

        assertTrue(
            "the relay received no ack for the $type envelope: ${mailbox.received}",
            mailbox.awaitReceived { it.startsWith("DELETE /v1/messages/$guid") },
        )
    }

    /** The conversation tags of every message notification in the shade. */
    private fun shown(): List<String?> = manager.activeNotifications
        .filter { it.notification.channelId == CHANNEL }
        .map { it.tag }

    private fun runtimeTyping(peer: Peer): Boolean = runBlocking {
        checkNotNull(Messaging.get(context)) { "no messaging runtime" }.typing.isTyping(peer.aci)
    }

    private fun directConversation(peer: Peer): String? = runBlocking {
        val db = msgrDb()
        withContext(MsgrDb.dispatcher) { db.messages.findDirectConversation(peer.aci) }?.id
    }

    /** Gives a directly constructed service the app's context, as the system does before onMessageReceived. */
    private fun attach(service: MsgrMessagingService) {
        val attachBase = ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
        attachBase.isAccessible = true
        attachBase.invoke(service, context)
    }

    private companion object {
        // A literal pins the system contract independently of MessageNotifier's constants.
        const val CHANNEL = "messages_v2"
    }
}
