package app.msgr.android

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.LiveDelivery
import app.msgr.android.messaging.Messaging
import app.msgr.android.notify.InAppBannerController
import app.msgr.android.notify.MessageNotifier
import app.msgr.android.push.MsgrMessagingService
import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener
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

/**
 * MSGR-19.4-ANDROID AC1, AC2, AC4 and AC5 on a device over the FCM-wake background path: messages this account sent
 * to Mara are seeded into msgr.db, Mara's reaction to one of them is served by the TLS relay stand-in as PQXDH
 * ciphertext, and a content-free wake push (`wake` only) to the real MsgrMessagingService drains it with no activity
 * resumed — decrypted on this device, applied, and handed to MessageNotifier, which composes the text. Every wait is
 * on its own signal (the relay's record of the ack, the shade), never a sleep.
 */
@RunWith(AndroidJUnit4::class)
class ReactionNotificationTest {
    private val mailbox = MailboxServer()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(mailbox)
            .around(FreshSettingsRule())

    private val context = targetContext()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val mara = Peer()

    @Before
    fun background() {
        // Notifications post only while the app is NOT in the foreground; reset leaves the foreground state.
        LiveDelivery.resetForTest()
        MessageNotifier.createChannel(context)
        NotificationManagerCompat.from(context).cancelAll()
        seedDirectChat(MARA_CHAT, mara, MARA)
        awaitProtocolLockFree()
        // Model an already-opened app in the background. Complete cold runtime setup before the wake's deadline starts.
        val runtime = runBlocking { withTimeoutOrNull(ASYNC_TIMEOUT_MS) { Messaging.get(context) } }
        assertNotNull("messaging runtime was not ready within $ASYNC_TIMEOUT_MS ms", runtime)
    }

    @After
    fun clear() {
        LiveDelivery.resetForTest()
        NotificationManagerCompat.from(context).cancelAll()
    }

    /**
     * AC1 + AC4: a reaction to the user's text posts "<name> reacted to your message" (the 👏 has no verb of its own,
     * MSGR-5.25-ANDROID) titled with Mara's PROFILE name —
     * stored as her decrypted profile while the chat is titled by a nickname this account gave her, so the title can
     * only be the profile name; the push that woke the app held only `wake`, and neither her name, the composed text
     * nor the emoji crossed the relay in plaintext in either direction — the text was composed on this device.
     */
    @Test
    fun aReactionToTheUsersTextThroughAContentFreeWakePostsReactedToYourMessage() {
        assertFalse("background precondition: an activity is resumed", InAppBannerController.state.activityResumed)
        storeProfileNameAndNickname(mara, MARA, MARA_NICKNAME)
        assertEquals("the chat's stored title", MARA_NICKNAME, storedTitle(MARA_CHAT))
        val mine = seedMessage(MARA_CHAT)

        val push = wakeWith(reactionTo(mine))

        val posted = awaitReaction().notification
        assertEquals(
            "reactor's profile name in the posted title for the nickname-titled chat",
            MARA,
            posted.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
        )
        assertEquals("text", "$MARA reacted to your message", text(posted))
        assertEquals("channel", MessageNotifier.CHANNEL_ID, posted.channelId)
        assertGenericPublicVersion(posted, "your message")
        assertEquals("wake push data", mapOf("wake" to "1"), push.data)
        val wire = mailbox.served + mailbox.received
        val composed = listOf("liked your", "disliked your", "loves your", "reacted to your", "your message")
        (listOf(MARA, MARA_NICKNAME, REACTION_EMOJI) + composed).forEach { plaintext ->
            assertTrue("'$plaintext' crossed the relay", wire.none { containsPlaintext(it, plaintext) })
        }
    }

    @Test
    fun relayPrivacyCheckDetectsJsonEscapedReactions() {
        val escaped = """{"reaction":"\ud83d\udc4f"}"""
        assertTrue("a JSON-escaped reaction is readable on the relay", containsPlaintext(escaped, REACTION_EMOJI))
    }

    /** Relay records include raw request lines and headers as well as JSON bodies. */
    private fun containsPlaintext(
        wire: String,
        plaintext: String,
    ): Boolean {
        if (plaintext in wire) return true
        return jsonStrings.findAll(wire).any { match ->
            (JSONTokener(match.value).nextValue() as? String)?.contains(plaintext) == true
        }
    }

    /** AC2: a photo or a file names no noun: a 👍 reads "liked your message", a ❤ "loves your message". */
    @Test
    fun aReactionToTheUsersPhotoOrFileReadsAsAMessage() {
        val photo = seedMessage(MARA_CHAT, SeededKind.Photo)
        val file = seedMessage(MARA_CHAT, SeededKind.File)

        wakeWith(reactionTo(photo, emoji = "👍"))
        val onPhoto = awaitNotification(context, MARA_CHAT) { text(it) == "$MARA liked your message" }
        wakeWith(reactionTo(file, emoji = "❤"))
        val onFile = awaitNotification(context, MARA_CHAT) { text(it) == "$MARA loves your message" }

        assertEquals("photo title", MARA, title(onPhoto))
        assertEquals("file title", MARA, title(onFile))
    }

    /**
     * AC5: a reaction to a message Mara authored and a removed reaction are applied (the stored reactions show it)
     * yet post nothing; then a reaction to the user's own message through the identical wake posts one, so the empty
     * shade means "no notification for these", not "the wake path is broken". The user's own reaction:
     * [theUsersOwnReactionFromTheirOtherDeviceRaisesNoNotification].
     */
    @Test
    fun aReactionToAMessageTheUserDidNotAuthorOrARemovedOneRaisesNoNotification() {
        val theirs = seedMessage(MARA_CHAT, senderAci = mara.aci)
        val mine = seedMessage(MARA_CHAT)

        wakeWith(reactionTo(theirs))
        assertEquals("reactions on Mara's message", listOf(mara.aci), storedReactions(theirs.id).map { it.authorAci })
        assertEquals("notifications after a reaction to Mara's message", emptyList<String>(), messageNotifications())

        wakeWith(reactionTo(mine))
        awaitReaction()
        NotificationManagerCompat.from(context).cancelAll()
        wakeWith(reactionTo(mine, remove = true))
        assertTrue("the remove was not applied", storedReactions(mine.id).isEmpty())
        assertEquals("notifications after a removed reaction", emptyList<String>(), messageNotifications())

        wakeWith(reactionTo(mine))
        assertEquals("the control reaction", "$MARA reacted to your message", text(awaitReaction()))
    }

    /**
     * AC5, the user's own reaction, driven as it arrives: the user reacts on their other device (device 2 of this
     * account, holding its identity key), which sends this device the reaction as a sentSync, the way MessageSender's
     * SelfSync does, through the same content-free wake. First a synced TEXT through that channel is stored here as
     * the user's own message to Mara so the test proves the sibling can sync messages. The sibling's synced reaction
     * to the user's own message is acknowledged and leaves the shade empty. Mara's reaction to that same message
     * through the same wake posts a notification.
     */
    @Test
    fun theUsersOwnReactionFromTheirOtherDeviceRaisesNoNotification() {
        val tablet = Peer.sibling()
        val mine = seedMessage(MARA_CHAT)
        val syncedAt = System.currentTimeMillis()
        val syncedText = Content.Text(syncedAt, "sent from the tablet")

        wakeWith(sentSync(syncedText, syncedAt), from = tablet)
        assertTrue("the sibling's synced text was not stored as the user's own", storedOwnMessage(syncedAt))

        wakeWith(sentSync(reactionTo(mine), System.currentTimeMillis()), from = tablet)
        assertEquals(
            "notifications after receiving the user's own reaction from the sibling device",
            emptyList<String>(),
            messageNotifications(),
        )

        wakeWith(reactionTo(mine))
        assertEquals("the control reaction", "$MARA reacted to your message", text(awaitReaction()))
    }

    /** [inner] as this account's other device syncs what it sent to Mara (MessageSender's SelfSync shape). */
    private fun sentSync(
        inner: Content,
        timestamp: Long,
    ): Content.SentSync = Content.SentSync(mara.aci, timestamp, ContentCodec.encodeJson(inner))

    /** True when msgr.db holds this account's own message sent at [sentAt] in Mara's chat. */
    private fun storedOwnMessage(sentAt: Long): Boolean = runBlocking {
        val db = msgrDb()
        withContext(MsgrDb.dispatcher) { db.messages.findMessage(MARA_CHAT, SERVED_ACI, sentAt) } != null
    }

    /**
     * Serves [document] from [from] (Mara by default), wakes MsgrMessagingService with a content-free push, and waits —
     * bounded, on the relay's own record — for the envelope's acknowledgement, which the bridge sends only after
     * MessageNotifier.onOutcome returned. Checks decryption since the relay also acks quarantined envelopes.
     * Returns the push it delivered.
     */
    private fun wakeWith(
        document: Content,
        from: Peer = mara,
    ): RemoteMessage {
        val (guid, json) = from.envelopeOf(document)
        mailbox.enqueue(guid, json)
        val push = RemoteMessage.Builder("msgr@fcm.googleapis.com").addData("wake", "1").build()

        MsgrMessagingService().also(::attach).onMessageReceived(push)

        assertTrue(
            "the relay received no ack for the envelope: ${mailbox.received}",
            mailbox.awaitReceived { it.startsWith("DELETE /v1/messages/$guid") },
        )
        val quarantined = runBlocking {
            val db = msgrDb()
            withContext(MsgrDb.dispatcher) { db.messages.isQuarantined(guid) }
        }
        assertFalse("the acknowledged envelope failed to decrypt", quarantined)
        return push
    }

    private fun awaitReaction() = awaitNotification(context, MARA_CHAT) {
        text(it) == "$MARA reacted to your message"
    }

    private fun text(notification: Notification): String? = notification.extras
        .getCharSequence(Notification.EXTRA_TEXT)
        ?.toString()

    private fun text(shown: StatusBarNotification): String? = text(shown.notification)

    private fun title(shown: StatusBarNotification): String? = shown.notification.extras
        .getCharSequence(Notification.EXTRA_TITLE)
        ?.toString()

    /** Gives a directly constructed service the app's context, as the system does before onMessageReceived. */
    private fun attach(service: MsgrMessagingService) {
        val attachBase = ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
        attachBase.isAccessible = true
        attachBase.invoke(service, context)
    }

    private companion object {
        const val MARA_CHAT = "c-mara"
        const val MARA = "Mara Okafor"
        const val MARA_NICKNAME = "Coach M"
        val jsonStrings = Regex("""["](?:[^"\\\x00-\x1F]|\\(?:["\\/bfnrt]|u[0-9a-fA-F]{4}))*["]""")
    }
}
