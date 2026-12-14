package app.msgr.android.notify

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.EnvelopeOutcome
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.StoredAttachment
import app.msgr.core.messaging.StoredReaction
import app.msgr.core.settings.Settings
import app.msgr.core.settings.SettingsStorage
import kotlinx.coroutines.flow.flow
import org.junit.After
import org.junit.Before
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyCollection
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito
import org.mockito.Mockito.RETURNS_DEEP_STUBS
import org.mockito.Mockito.mock
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** Shared set-up of the MSGR-19.4-ANDROID notifier tests: a backgrounded app over mocked msgr.db collaborators. */
abstract class MessageNotifierReactionFixture {
    protected lateinit var context: Application
    protected lateinit var manager: NotificationManager
    protected lateinit var runtime: MessagingRuntime
    protected lateinit var settings: Settings
    protected lateinit var storage: MemorySettingsStorage
    private val storedReactions = mutableMapOf<String, List<StoredReaction>>()

    @Before
    fun background() {
        context = RuntimeEnvironment.getApplication()
        manager = context.getSystemService(NotificationManager::class.java)
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        InAppBannerController.state.activityResumed = false
        InAppBannerController.state.dismiss()
        storage = MemorySettingsStorage()
        settings = Settings(storage)
        runtime = mock(MessagingRuntime::class.java, RETURNS_DEEP_STUBS)
        Mockito.`when`(runtime.selfAci).thenReturn(SELF)
        Mockito.`when`(runtime.db.privacy).thenReturn(settings)
        stubRow(MINE_TEXT, row(MINE_TEXT, SELF))
        stubRow(MINE_PHOTO, row(MINE_PHOTO, SELF, MessageKind.Attachment, "image/jpeg"))
        stubRow(MINE_FILE, row(MINE_FILE, SELF, MessageKind.Attachment, "application/pdf"))
        stubRow(THEIRS, row(THEIRS, PEER))
        Mockito.`when`(runtime.conversations.conversationNow(CONVERSATION)).thenReturn(
            ConversationRow(id = CONVERSATION, peerAci = PEER, title = TITLE),
        )
        // No profile known by default: the title falls back to the chat's stored title.
        Mockito.`when`(runtime.db.profiles.contact(anyString())).thenReturn(null)
        // msgr.db's reactions rows, as ReactionNotice reads the reactor's current emoji (MSGR-5.25-ANDROID).
        Mockito.`when`(runtime.dao.reactions(anyCollection<String>())).thenAnswer { call ->
            call.getArgument<Collection<String>>(0).mapNotNull { id -> storedReactions[id]?.let { id to it } }.toMap()
        }
        MessageNotifier.createChannel(context)
        manager.cancelAll()
    }

    @After
    fun clear() {
        MessageNotifier.cancel(context, CONVERSATION)
        InAppBannerController.state.activityResumed = false
        InAppBannerController.state.onScreen(BannerScreen())
        InAppBannerController.state.dismiss()
    }

    private fun stubRow(
        id: String,
        row: MessageRow,
    ) {
        Mockito.`when`(runtime.dao.message(id)).thenReturn(row)
    }

    private fun row(
        id: String,
        sender: String,
        kind: MessageKind = MessageKind.Text,
        contentType: String? = null,
    ): MessageRow {
        val attachments =
            contentType?.let {
                val pointer = AttachmentPointer("a-$id", ByteArray(32), ByteArray(12), ByteArray(32), 10, it)
                listOf(StoredAttachment(0, pointer, AttachmentState.Ready))
            } ?: emptyList()
        val body = if (kind == MessageKind.Text) "lunch?" else null
        return MessageRow(id, CONVERSATION, sender, sentAt = 1, body = body, kind = kind, attachments = attachments)
    }

    /**
     * The receiver's signal for [reactor]'s reaction to [messageId], with [emoji] already stored in msgr.db's
     * reactions (ids only travel in the signal); a null [emoji] stores nothing, as a reaction removed since.
     */
    protected fun reacted(
        messageId: String,
        reactor: String = PEER,
        emoji: String? = LIKE,
    ): EnvelopeOutcome.Ack {
        storedReactions.remove(messageId)
        emoji?.let { storedReactions[messageId] = listOf(StoredReaction(messageId, reactor, it)) }
        return EnvelopeOutcome.Ack(ReceiveResult.ReactionStored(messageId, reactor))
    }

    protected fun posted(): Notification? = manager.activeNotifications.singleOrNull()?.notification

    /**
     * A shade where Android has accepted a post but not listed it yet: every notify waits in [queue]
     * (activeNotifications stays the real, empty shade) until a cancel of the same tag and id removes it, as
     * NotificationManagerService processes an app's enqueue and cancel in order.
     */
    protected inner class QueuedShade {
        private val queuedManager = mock(NotificationManager::class.java)
        private val queue = mutableListOf<Triple<String, Int, Notification>>()

        /** Runs inside every notify before it is queued, on the posting thread (MSGR-11.203-ANDROID: a held post). */
        @Volatile
        var onNotify: () -> Unit = {}
        val context =
            object : ContextWrapper(this@MessageNotifierReactionFixture.context) {
                override fun getSystemService(name: String): Any? = if (name == Context.NOTIFICATION_SERVICE) {
                    queuedManager
                } else {
                    super.getSystemService(name)
                }
            }

        init {
            Mockito.`when`(queuedManager.areNotificationsEnabled()).thenReturn(true)
            Mockito.`when`(queuedManager.getNotificationChannel(CHANNEL)).thenAnswer {
                NotificationChannel(CHANNEL, "Messages", NotificationManager.IMPORTANCE_HIGH)
            }
            Mockito.`when`(queuedManager.activeNotifications).thenAnswer { manager.activeNotifications }
            Mockito.doAnswer { call ->
                onNotify()
                queue += Triple(call.getArgument(0), call.getArgument(1), call.getArgument(2))
                null
            }.`when`(queuedManager).notify(anyString(), anyInt(), any(Notification::class.java))
            Mockito.doAnswer { call ->
                queue.removeAll { it.first == call.getArgument<String>(0) && it.second == call.getArgument<Int>(1) }
                null
            }.`when`(queuedManager).cancel(anyString(), anyInt())
        }

        /** The text of the last notification still waiting to be shown, or null when none is. */
        fun queuedText(): String? = queue.lastOrNull()?.third?.extras?.getString(Notification.EXTRA_TEXT)
    }

    protected class MemorySettingsStorage : SettingsStorage {
        private var rows = emptyMap<String, String?>()
        var afterRead: (suspend () -> Unit)? = null
        override val values = flow {
            try {
                emit(rows)
            } finally {
                // first() has captured the snapshot, but the caller has yet to act on it.
                afterRead?.invoke()
            }
        }

        override suspend fun put(
            key: String,
            value: String,
        ) {
            rows = rows + (key to value)
        }
    }

    protected companion object {
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
        const val MINE_TEXT = "mine-text"
        const val MINE_PHOTO = "mine-photo"
        const val MINE_FILE = "mine-file"
        const val THEIRS = "theirs"
        const val CONVERSATION = "c1"
        const val TITLE = "Mara"
        const val PROFILE_NAME = "Mara Okafor"

        // The quick bar's thumbs up and heart (Reactions.kt), a thumbs down, and one the copy has no verb for.
        const val LIKE = "👍"
        const val DISLIKE = "👎"
        const val HEART = "❤"
        const val LAUGH = "😂"

        // A literal pins the system contract independently of MessageNotifier's constants.
        const val CHANNEL = "messages_v2"
    }
}
