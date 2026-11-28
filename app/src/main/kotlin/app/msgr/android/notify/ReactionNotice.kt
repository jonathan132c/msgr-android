package app.msgr.android.notify

import android.content.Context
import app.msgr.android.R
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.live.IncomingNotice
import app.msgr.core.messaging.ReceiveResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * One reaction notification's text (MSGR-19.4-ANDROID), composed on this device after the reaction was decrypted —
 * the push that woke the app carries none of it. Shared by the system notification ([MessageNotifier]) and the in-app
 * banner ([InAppBannerFeed]) so both show the same title and body. Never printed: it carries a name.
 */
internal class ReactionArrival(
    val conversation: ConversationRow,
    val title: String,
    val text: String,
) {
    override fun toString(): String = "ReactionArrival"
}

/** Resolves a [ReceiveResult.ReactionStored] against msgr.db into what the user sees (MSGR-19.4-ANDROID). */
internal object ReactionNotice {
    /**
     * The arrival for [stored], or null when it must not notify: the reacted row is gone, the user did not author it
     * or reacted themself ([NotificationGate.reactionNotifies], re-checked over the stored row), or the reactor's 1:1
     * conversation is not the row's. The title is the reactor's profile name ([title]).
     */
    // detekt ReturnCount: three guards (row gone, not the user's message, not the reactor's chat).
    @Suppress("ReturnCount")
    suspend fun resolve(
        context: Context,
        runtime: MessagingRuntime,
        stored: ReceiveResult.ReactionStored,
    ): ReactionArrival? {
        val target = withContext(MsgrDb.dispatcher) { runtime.dao.message(stored.messageId) } ?: return null
        if (!NotificationGate.reactionNotifies(target, stored.reactorAci, runtime.selfAci)) return null
        val conversation =
            withContext(MsgrDb.dispatcher) { runtime.conversations.conversationNow(target.conversationId) }
                ?.takeIf { it.peerAci == stored.reactorAci }
                ?: return null
        val profileName = withContext(MsgrDb.dispatcher) { runtime.db.profiles.contact(stored.reactorAci)?.name }
        val title = title(profileName, ChatListFormat.displayTitle(conversation))
            .ifBlank { context.getString(R.string.notification_generic_title) }
        return ReactionArrival(conversation, title, text(context, NotificationGate.reactionTarget(target), title))
    }

    /**
     * The ticket's title: the reactor's decrypted profile name — not a nickname or address-book name the chat may be
     * titled by — and the chat's [displayTitle] only when no profile name is known (no shared profile key yet).
     */
    fun title(
        profileName: String?,
        displayTitle: String,
    ): String = profileName?.trim()?.takeIf { it.isNotEmpty() } ?: displayTitle

    /**
     * The system notification for [stored] — the conversation id it is posted under and what it may show — or null
     * when [resolve] refuses it. The text goes through the SAME [IncomingNotice] rule as a message, on one snapshot of
     * msgr.db's settings: "New message" under the app lock or with previews off.
     */
    suspend fun notice(
        context: Context,
        runtime: MessagingRuntime,
        stored: ReceiveResult.ReactionStored,
    ): Pair<String, IncomingNotice>? {
        val arrival = resolve(context, runtime, stored) ?: return null
        val privacy = runtime.db.privacy.privacy.first()
        val notice =
            IncomingNotice.noticeFor(
                appLock = privacy.appLock,
                previews = privacy.notificationPreviews,
                senderTitle = arrival.title,
                body = arrival.text,
            )
        return arrival.conversation.id to notice
    }

    /** "<name> liked your comment / photo / file". */
    fun text(
        context: Context,
        target: ReactionTarget,
        title: String,
    ): String {
        val resource =
            when (target) {
                ReactionTarget.Comment -> R.string.notification_reaction_comment
                ReactionTarget.Photo -> R.string.notification_reaction_photo
                ReactionTarget.File -> R.string.notification_reaction_file
            }
        return context.getString(resource, title)
    }
}
