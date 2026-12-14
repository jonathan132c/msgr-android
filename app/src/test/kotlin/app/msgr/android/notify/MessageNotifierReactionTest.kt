package app.msgr.android.notify

import android.app.Application
import android.app.Notification
import app.msgr.android.db.MsgrDb
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.messaging.EnvelopeOutcome
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.profile.ContactProfile
import app.msgr.core.settings.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.anyCollection
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * MSGR-19.4-ANDROID: the real MessageNotifier.onOutcome — the door LiveDelivery.bridge hands every processed envelope
 * to — turns a peer's reaction to a message the user sent ([ReceiveResult.ReactionStored]) into "<name> liked /
 * disliked / loves / reacted to your message" (MSGR-5.25: the verb follows the emoji stored in msgr.db, whatever the
 * message was), titled with the reactor's profile name (the chat's stored title when none is known), on
 * messages_v2 beside, never replacing, an unread message notification of the same chat; the privacy rule still makes
 * it "New message"; a reaction to the peer's own message, the user's own reaction and an edit post nothing. With an
 * activity resumed the same text goes to the in-app banner instead. Only msgr.db's collaborators are mocked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MessageNotifierReactionTest : MessageNotifierReactionFixture() {
    @Test
    fun `a backgrounded thumbs up on the user's text posts the reactor's title and liked your message`() {
        runBlocking { MessageNotifier.onOutcome(context, runtime, reacted(MINE_TEXT), foreground = false) }

        val shown = manager.activeNotifications
        assertEquals("notifications", 1, shown.size)
        assertEquals("tag", CONVERSATION, shown.single().tag)
        val notification = shown.single().notification
        assertEquals("channel", CHANNEL, notification.channelId)
        assertEquals("title", TITLE, notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("text", "$TITLE liked your message", notification.extras.getString(Notification.EXTRA_TEXT))
        val public = notification.publicVersion.extras
        assertEquals("public title", "msgr", public.getString(Notification.EXTRA_TITLE))
        assertEquals("public text", "New message", public.getString(Notification.EXTRA_TEXT))
    }

    @Test
    fun `the title is the reactor's profile name, not a nickname the chat is titled by`() {
        Mockito.`when`(runtime.db.profiles.contact(PEER)).thenReturn(ContactProfile(PEER, name = PROFILE_NAME))

        runBlocking { MessageNotifier.onOutcome(context, runtime, reacted(MINE_TEXT), foreground = false) }

        val extras = posted()?.extras
        assertEquals("title", PROFILE_NAME, extras?.getString(Notification.EXTRA_TITLE))
        assertEquals("text", "$PROFILE_NAME liked your message", extras?.getString(Notification.EXTRA_TEXT))
    }

    @Test
    fun `a reaction posts beside an unread message notification, and redactShown and cancel cover both`() {
        runBlocking {
            val message = EnvelopeOutcome.Ack(ReceiveResult.Stored(THEIRS, false))
            MessageNotifier.onOutcome(context, runtime, message, foreground = false)
            MessageNotifier.onOutcome(context, runtime, reacted(MINE_TEXT), foreground = false)
        }

        val texts = manager.activeNotifications.map { it.notification.extras.getString(Notification.EXTRA_TEXT) }
        assertEquals("both shown", setOf("lunch?", "$TITLE liked your message"), texts.toSet())
        assertEquals("tags", setOf(CONVERSATION), manager.activeNotifications.map { it.tag }.toSet())

        MessageNotifier.redactShown(context)
        val redacted = manager.activeNotifications.map { it.notification.extras.getString(Notification.EXTRA_TEXT) }
        assertEquals("redacted", listOf("New message", "New message"), redacted)

        MessageNotifier.cancel(context, CONVERSATION)
        assertEquals("after cancel", 0, manager.activeNotifications.size)
    }

    @Test
    fun `a reaction to the user's photo or file reads the same, naming no noun`() {
        runBlocking {
            MessageNotifier.onOutcome(context, runtime, reacted(MINE_PHOTO), foreground = false)
            val photo = posted()?.extras?.getString(Notification.EXTRA_TEXT)
            manager.cancelAll()
            MessageNotifier.onOutcome(context, runtime, reacted(MINE_FILE), foreground = false)
            val file = posted()?.extras?.getString(Notification.EXTRA_TEXT)

            assertEquals("photo", "$TITLE liked your message", photo)
            assertEquals("file", "$TITLE liked your message", file)
        }
    }

    // MSGR-5.25-ANDROID AC1: the verb is picked by the emoji stored in msgr.db, one case per clause.
    @Test
    fun `the posted text follows the reactor's emoji`() {
        val expected =
            listOf(
                LIKE to "$TITLE liked your message",
                DISLIKE to "$TITLE disliked your message",
                HEART to "$TITLE loves your message",
                LAUGH to "$TITLE reacted to your message",
            )
        runBlocking {
            expected.forEach { (emoji, text) ->
                manager.cancelAll()
                MessageNotifier.onOutcome(context, runtime, reacted(MINE_TEXT, emoji = emoji), foreground = false)

                assertEquals("text for $emoji", text, posted()?.extras?.getString(Notification.EXTRA_TEXT))
            }
        }
    }

    @Test
    fun `a reaction no longer in msgr db still posts, as reacted to your message`() {
        runBlocking {
            MessageNotifier.onOutcome(context, runtime, reacted(MINE_TEXT, emoji = null), foreground = false)
        }

        val text = posted()?.extras?.getString(Notification.EXTRA_TEXT)
        assertEquals("text", "$TITLE reacted to your message", text)
    }

    @Test
    fun `with previews off or the app lock on the reaction posts only New message`() {
        runBlocking {
            settings.setNotificationPreviews(false)
            MessageNotifier.onOutcome(context, runtime, reacted(MINE_TEXT), foreground = false)
            val previewsOff = posted()?.extras
            manager.cancelAll()
            settings.setNotificationPreviews(true)
            settings.setAppLock(true)
            MessageNotifier.onOutcome(context, runtime, reacted(MINE_TEXT), foreground = false)
            val locked = posted()?.extras

            assertEquals("title, previews off", "msgr", previewsOff?.getString(Notification.EXTRA_TITLE))
            assertEquals("text, previews off", "New message", previewsOff?.getString(Notification.EXTRA_TEXT))
            assertEquals("title, app lock", "msgr", locked?.getString(Notification.EXTRA_TITLE))
            assertEquals("text, app lock", "New message", locked?.getString(Notification.EXTRA_TEXT))
        }
        verify(runtime.db.profiles, never()).contact(PEER)
        verify(runtime.dao, never()).reactions(anyCollection<String>())
    }

    @Test
    fun `disabling previews during the profile lookup posts only New message`() {
        assertGenericAfterProfileLookup { setNotificationPreviews(false) }
    }

    @Test
    fun `enabling app lock during the profile lookup posts only New message`() {
        assertGenericAfterProfileLookup { setAppLock(true) }
    }

    private fun assertGenericAfterProfileLookup(restrictPrivacy: suspend Settings.() -> Unit) {
        Mockito.`when`(runtime.db.profiles.contact(PEER)).thenAnswer {
            runBlocking { settings.restrictPrivacy() }
            ContactProfile(PEER, name = PROFILE_NAME)
        }

        runBlocking { MessageNotifier.onOutcome(context, runtime, reacted(MINE_TEXT), foreground = false) }

        val extras = posted()?.extras
        assertEquals("title after the privacy change", "msgr", extras?.getString(Notification.EXTRA_TITLE))
        assertEquals("text after the privacy change", "New message", extras?.getString(Notification.EXTRA_TEXT))
    }

    @Test
    fun `a shade redaction after the privacy snapshot also redacts the pending reaction`() {
        Mockito.`when`(runtime.db.profiles.contact(PEER)).thenAnswer {
            storage.afterRead = {
                settings.setNotificationPreviews(false)
                MessageNotifier.redactShown(context)
                assertNull("nothing in the shade when redaction scanned it", posted())
            }
            ContactProfile(PEER, name = PROFILE_NAME)
        }

        runBlocking { MessageNotifier.onOutcome(context, runtime, reacted(MINE_TEXT), foreground = false) }

        val extras = posted()?.extras
        assertEquals("title after shade redaction", "msgr", extras?.getString(Notification.EXTRA_TITLE))
        assertEquals("text after shade redaction", "New message", extras?.getString(Notification.EXTRA_TEXT))
    }

    @Test
    fun `a redaction revokes a reaction preview Android accepted but has not listed yet`() {
        Mockito.`when`(runtime.db.profiles.contact(PEER)).thenReturn(ContactProfile(PEER, name = PROFILE_NAME))
        val shade = QueuedShade()

        runBlocking { MessageNotifier.onOutcome(shade.context, runtime, reacted(MINE_TEXT), foreground = false) }
        assertEquals("the queued preview", "$PROFILE_NAME liked your message", shade.queuedText())
        assertNull("listed in the shade before the redaction", posted())
        runBlocking { settings.setNotificationPreviews(false) }
        MessageNotifier.redactShown(shade.context)

        assertNull("a preview still queued after the redaction", shade.queuedText())
    }

    @Test
    fun `a background reaction in a muted conversation posts nothing`() {
        Mockito.`when`(runtime.conversations.conversationNow(CONVERSATION)).thenReturn(
            ConversationRow(id = CONVERSATION, peerAci = PEER, title = TITLE, muted = true),
        )

        runBlocking { MessageNotifier.onOutcome(context, runtime, reacted(MINE_TEXT), foreground = false) }

        assertNull("muted reaction notification", posted())
        verify(runtime.db.profiles, never()).contact(PEER)
    }

    @Test
    fun `muting during the profile lookup suppresses the pending reaction`() {
        val openChat = ConversationRow(id = CONVERSATION, peerAci = PEER, title = TITLE)
        var currentChat = openChat
        Mockito.`when`(runtime.conversations.conversationNow(CONVERSATION)).thenAnswer { currentChat }
        Mockito.`when`(runtime.db.profiles.contact(PEER)).thenAnswer {
            currentChat = openChat.copy(muted = true)
            ContactProfile(PEER, name = PROFILE_NAME)
        }

        runBlocking { MessageNotifier.onOutcome(context, runtime, reacted(MINE_TEXT), foreground = false) }

        assertNull("a reaction prepared before the chat was muted must not alert", posted())
    }

    // MSGR-11.203-ANDROID: the post (binder IPC) no longer holds msgr.db's single-writer dispatcher.
    @Test
    fun `the single-writer dispatcher is free while the reaction posts`() {
        val shade = QueuedShade()
        val held = HeldPost(shade)

        val probe =
            held.whilePosting {
                withTimeoutOrNull(PROBE_BOUND_MS) { withContext(MsgrDb.dispatcher) { "ran" } }
            }

        assertEquals("a msgr.db hop while the reaction post is held", "ran", probe)
        assertEquals("posted once released", "$TITLE liked your message", shade.queuedText())
    }

    // MSGR-11.203-ANDROID: the guarantee the old dispatcher-wide hold bought — a muted chat keeps no reaction.
    @Test
    fun `a mute landing while the reaction posts leaves no reaction notification`() {
        val openChat = ConversationRow(id = CONVERSATION, peerAci = PEER, title = TITLE)
        val currentChat = AtomicReference(openChat)
        Mockito.`when`(runtime.conversations.conversationNow(CONVERSATION)).thenAnswer { currentChat.get() }
        val shade = QueuedShade()
        val held = HeldPost(shade)

        val muted =
            held.whilePosting {
                withTimeoutOrNull(PROBE_BOUND_MS) {
                    withContext(MsgrDb.dispatcher) { currentChat.set(openChat.copy(muted = true)) }
                }
            }

        assertEquals("the mute landed while the post was held", Unit, muted)
        assertNull("a reaction notification left after the mute", shade.queuedText())
    }

    /** Holds [shade]'s notify open on the posting thread until [whilePosting]'s block has run (bounded either way). */
    private inner class HeldPost(
        private val shade: QueuedShade,
    ) {
        private val entered = CountDownLatch(1)
        private val release = CountDownLatch(1)

        init {
            shade.onNotify = {
                entered.countDown()
                release.await(HOLD_BOUND_MS, TimeUnit.MILLISECONDS)
            }
        }

        fun <T> whilePosting(block: suspend () -> T): T = runBlocking {
            val posting =
                launch(Dispatchers.IO) {
                    MessageNotifier.onOutcome(shade.context, runtime, reacted(MINE_TEXT), foreground = false)
                }
            try {
                val reached = withContext(Dispatchers.IO) { entered.await(HOLD_BOUND_MS, TimeUnit.MILLISECONDS) }
                assertTrue("the reaction reached its post", reached)
                block()
            } finally {
                release.countDown()
                posting.join()
            }
        }
    }

    @Test
    fun `a reaction from an unnamed contact uses a neutral actor`() {
        Mockito.`when`(runtime.conversations.conversationNow(CONVERSATION)).thenReturn(
            ConversationRow(id = CONVERSATION, peerAci = PEER, title = " "),
        )

        runBlocking { MessageNotifier.onOutcome(context, runtime, reacted(MINE_TEXT), foreground = false) }

        val extras = posted()?.extras
        assertEquals("title", "Someone", extras?.getString(Notification.EXTRA_TITLE))
        assertEquals("text", "Someone liked your message", extras?.getString(Notification.EXTRA_TEXT))
    }

    @Test
    fun `a reaction to the peer's own message or the user's own reaction posts nothing`() {
        runBlocking {
            MessageNotifier.onOutcome(context, runtime, reacted(THEIRS), foreground = false)
            MessageNotifier.onOutcome(context, runtime, reacted(MINE_TEXT, reactor = SELF), foreground = false)

            assertEquals("notifications", 0, manager.activeNotifications.size)
        }
    }

    @Test
    fun `an edit, a remove or a replayed reaction (MessageChanged) and a foreground reaction look nothing up`() {
        runBlocking {
            val changed = EnvelopeOutcome.Ack(ReceiveResult.MessageChanged(MINE_TEXT))
            MessageNotifier.onOutcome(context, runtime, changed, foreground = false)
            MessageNotifier.onOutcome(context, runtime, reacted(MINE_TEXT), foreground = true)

            assertEquals("notifications", 0, manager.activeNotifications.size)
            verify(runtime.dao, never()).message(anyString())
        }
    }

    @Test
    fun `with an activity resumed on another chat the reaction raises the banner with the same title and text`() {
        InAppBannerController.state.activityResumed = true
        InAppBannerController.state.onScreen(BannerScreen(topConversationId = "another-chat"))

        runBlocking {
            MessageNotifier.onOutcome(context, runtime, reacted(MINE_TEXT, emoji = HEART), foreground = true)
        }

        val banner = InAppBannerController.state.banner.value
        assertEquals("banner title", TITLE, banner?.title)
        assertEquals("banner text", "$TITLE loves your message", banner?.latestText)
        assertEquals("notifications while resumed", 0, manager.activeNotifications.size)
    }

    @Test
    fun `with the reacted chat on top no banner shows`() {
        InAppBannerController.state.activityResumed = true
        InAppBannerController.state.onScreen(BannerScreen(topConversationId = CONVERSATION))

        runBlocking { MessageNotifier.onOutcome(context, runtime, reacted(MINE_TEXT), foreground = true) }

        assertNull("banner", InAppBannerController.state.banner.value)
    }

    private companion object {
        /** How long a msgr.db hop may wait while the post is held; pre-fix it never runs, so this bound fails it. */
        const val PROBE_BOUND_MS = 2_000L

        /** The most a held post or the wait for it may take, so a broken run fails instead of hanging the suite. */
        const val HOLD_BOUND_MS = 10_000L
    }
}
