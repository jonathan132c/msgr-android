package app.msgr.android.notify

import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.live.IncomingNotice

/**
 * What the screen behind the in-app banner shows (MSGR-19.1-ANDROID), as the banner host reports it: the conversation
 * on top of the chat shell's back stack (null on any other screen) and whether the call screen is up.
 */
internal data class BannerScreen(
    val topConversationId: String? = null,
    val callShowing: Boolean = false,
)

/**
 * One received message as the in-app banner sees it (MSGR-19.1-ANDROID): built from the SAME decrypted outcome
 * MessageNotifier receives, never a second decrypt. [text] is the message text only when the notification_previews
 * setting allows it (null: "New message"). Never printed: it carries a name and message text.
 */
// detekt LongParameterList: each field is one fact a suppression or content rule reads; a plain value, no builder.
@Suppress("LongParameterList")
internal class BannerArrival(
    val conversationId: String,
    val title: String,
    val peerAci: String?,
    val isGroup: Boolean,
    val muted: Boolean,
    val mentionsSelf: Boolean,
    val text: String?,
) {
    override fun toString(): String = "BannerArrival"
}

/** The banner's second line, chosen by [InAppBannerGate.body]; the strings are :app resources. */
internal sealed interface BannerBody {
    /** One message, previews on: its text. */
    data class Single(
        val text: String,
    ) : BannerBody {
        override fun toString(): String = "Single"
    }

    /** One message with previews off (or no text): "New message". */
    data object NewMessage : BannerBody

    /** [count] messages from one conversation, previews on: "N new messages · <latest text>". */
    data class Grouped(
        val count: Int,
        val text: String,
    ) : BannerBody {
        override fun toString(): String = "Grouped($count)"
    }

    /** [count] messages, previews off (or the latest has no text): "N new messages". */
    data class GroupedGeneric(
        val count: Int,
    ) : BannerBody
}

/**
 * The in-app banner's rules (MSGR-19.1-ANDROID), free of Android types so they are a plain JVM test
 * (InAppBannerGateTest), beside [NotificationGate] rather than inside it: the background notification path stays
 * exactly as it was.
 */
internal object InAppBannerGate {
    /**
     * True when [arrival] may show a banner over [screen]: never while the app lock requires authentication
     * ([locked]), never over the call screen, never for the conversation on top of the back stack (the message just
     * lands in its transcript), and never for a muted conversation — except a muted GROUP's message that mentions this
     * user. Any other screen, a different conversation included, shows it.
     */
    fun shows(
        arrival: BannerArrival,
        screen: BannerScreen,
        locked: Boolean,
    ): Boolean = when {
        locked -> false
        screen.callShowing -> false
        screen.topConversationId == arrival.conversationId -> false
        arrival.muted -> arrival.isGroup && arrival.mentionsSelf
        else -> true
    }

    /**
     * The arrival for a message reading [body] in [conversation], read right after the message was stored: the title is
     * [titleOverride] when one is given and not blank (MSGR-19.4: a reaction's title is the reactor's profile name, the
     * same as its notification, even in a chat titled by a nickname), else the conversation's display title
     * ([fallbackTitle] when it has none yet); a mention of this user is the
     * conversation's preview_meta `mention` the group receiver just wrote, and the text follows the
     * notification_previews setting ([previews]) through the SAME [IncomingNotice] rule MessageNotifier uses. The app
     * lock is passed as off: a locked app never shows a banner ([shows]), and an unlocked one is already on screen.
     *
     * MSGR-33.9-ANDROID: [chatLocked] (the chat requires screenshot blocking while this phone allows screenshots, or
     * the setting is unread) shows no text and — as the banner can be screenshotted — [fallbackTitle] as its title, so
     * the sender's name is not shown either. Required, so no caller can leave a chat's lock out by omission.
     */
    @Suppress("LongParameterList")
    fun arrival(
        conversation: ConversationRow,
        body: String?,
        previews: Boolean,
        fallbackTitle: String,
        chatLocked: Boolean,
        titleOverride: String? = null,
    ): BannerArrival {
        val title =
            when {
                chatLocked -> fallbackTitle
                else ->
                    titleOverride?.takeIf { it.isNotBlank() }
                        ?: ChatListFormat.displayTitle(conversation).ifBlank { fallbackTitle }
            }
        val notice =
            IncomingNotice.noticeFor(
                appLock = false,
                previews = previews,
                senderTitle = title,
                body = body,
                locked = chatLocked,
            )
        return BannerArrival(
            conversationId = conversation.id,
            title = title,
            peerAci = conversation.peerAci.takeIf { conversation.kind == ConversationKind.Direct },
            isGroup = conversation.kind == ConversationKind.Group,
            muted = conversation.muted,
            mentionsSelf = ChatListFormat.hasMention(conversation),
            text = (notice as? IncomingNotice.Detailed)?.text,
        )
    }

    /** The second line for [count] messages whose latest shows [latestText] (null: previews off or no text). */
    fun body(
        count: Int,
        latestText: String?,
    ): BannerBody = when {
        count <= 1 && latestText != null -> BannerBody.Single(latestText)
        count <= 1 -> BannerBody.NewMessage
        latestText != null -> BannerBody.Grouped(count, latestText)
        else -> BannerBody.GroupedGeneric(count)
    }
}
