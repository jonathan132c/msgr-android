package app.msgr.android.notify

import android.content.Context
import app.msgr.android.R
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.live.IncomingNotice
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.ReceiveResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * One reaction notification's text (MSGR-19.4-ANDROID; its wording MSGR-5.25-ANDROID's: the verb follows the emoji),
 * composed on this device after the reaction was decrypted — the push that woke the app carries none of it. Shared by
 * the system notification ([MessageNotifier]) and the in-app banner ([InAppBannerFeed]) so both show the same title
 * and body. Never printed: it carries a name.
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
     * conversation is not the row's. The title prefers the reactor's profile name.
     */
    suspend fun resolve(
        context: Context,
        runtime: MessagingRuntime,
        stored: ReceiveResult.ReactionStored,
    ): ReactionArrival? {
        val (conversation, target) = eligibleTarget(runtime, stored) ?: return null
        return preview(context, runtime, stored.reactorAci, conversation, target)
    }

    // detekt ReturnCount: three guards (row gone, not the user's message, not the reactor's chat).
    @Suppress("ReturnCount")
    private suspend fun eligibleTarget(
        runtime: MessagingRuntime,
        stored: ReceiveResult.ReactionStored,
    ): Pair<ConversationRow, MessageRow>? {
        val target = withContext(MsgrDb.dispatcher) { runtime.dao.message(stored.messageId) } ?: return null
        if (!NotificationGate.reactionNotifies(target, stored.reactorAci, runtime.selfAci)) return null
        val conversation =
            withContext(MsgrDb.dispatcher) { runtime.conversations.conversationNow(target.conversationId) }
                ?.takeIf { it.peerAci == stored.reactorAci }
                ?: return null
        return conversation to target
    }

    private suspend fun preview(
        context: Context,
        runtime: MessagingRuntime,
        reactorAci: String,
        conversation: ConversationRow,
        target: MessageRow,
    ): ReactionArrival {
        // One msgr.db hop for both lookups. The emoji is read here, not carried by the receiver's signal (ids only),
        // and only when a preview is built, so the app-lock / previews-off path never touches it (MSGR-5.25).
        val (profileName, emoji) =
            withContext(MsgrDb.dispatcher) {
                val name = runtime.db.profiles.contact(reactorAci)?.name
                val reactions = runtime.dao.reactions(listOf(target.id))[target.id].orEmpty()
                name to reactions.firstOrNull { it.authorAci == reactorAci }?.emoji
            }
        val title = title(profileName, ChatListFormat.displayTitle(conversation))
            .ifBlank { context.getString(R.string.notification_reaction_unknown_actor) }
        return ReactionArrival(conversation, title, text(context, emoji, title))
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
     * when the reaction is ineligible or the conversation is muted. With app lock on or previews off, skip building
     * a personalized preview and use the same generic copy as a message.
     */
    suspend fun notice(
        context: Context,
        runtime: MessagingRuntime,
        stored: ReceiveResult.ReactionStored,
    ): Pair<String, IncomingNotice>? {
        val (conversation, target) =
            eligibleTarget(runtime, stored)?.takeUnless { (conversation, _) -> conversation.muted } ?: return null
        val privacy = runtime.db.privacy.privacy
        val initialPrivacy = privacy.first()
        val notice =
            if (initialPrivacy.appLock ||
                !initialPrivacy.notificationPreviews ||
                ConversationLock.locked(runtime, conversation, initialPrivacy.blockScreenshots)
            ) {
                IncomingNotice.Generic
            } else {
                val arrival = preview(context, runtime, stored.reactorAci, conversation, target)
                // A setting may have changed while the profile lookup suspended.
                val currentPrivacy = privacy.first()
                IncomingNotice.noticeFor(
                    appLock = currentPrivacy.appLock,
                    previews = currentPrivacy.notificationPreviews,
                    senderTitle = arrival.title,
                    body = arrival.text,
                    locked = ConversationLock.locked(runtime, conversation, currentPrivacy.blockScreenshots),
                )
            }
        return conversation.id to notice
    }

    /** "<name> liked / disliked / loves / reacted to your message", the verb picked by [emoji] ([ReactionCopy]). */
    fun text(
        context: Context,
        emoji: String?,
        title: String,
    ): String {
        val resource =
            when (ReactionCopy.verb(emoji)) {
                ReactionVerb.Liked -> R.string.notification_reaction_liked
                ReactionVerb.Disliked -> R.string.notification_reaction_disliked
                ReactionVerb.Loves -> R.string.notification_reaction_loves
                ReactionVerb.Reacted -> R.string.notification_reaction_reacted
            }
        return context.getString(resource, title)
    }
}
