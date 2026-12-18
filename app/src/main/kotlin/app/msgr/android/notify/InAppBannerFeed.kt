package app.msgr.android.notify

import android.content.Context
import app.msgr.android.R
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.privacy.AppLockController
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.messaging.EnvelopeOutcome
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.screenshots.ScreenshotPrivacy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Feeds the in-app banner (MSGR-19.1-ANDROID) from the outcome MessageNotifier receives while an activity is resumed:
 * the same candidacy as a notification (a freshly stored incoming text, [NotificationGate]) over the row the receiver
 * already stored — no second decrypt — then the conversation (title, muted, kind, mention) and the
 * notification_previews setting from msgr.db. The same arrival plays the incoming tone (MSGR-20.1-ANDROID,
 * [MessageSounds]) whether or not a banner shows. Nothing here is logged.
 */
internal object InAppBannerFeed {
    /** Offers [outcome]'s message to [InAppBannerController]; true when a banner now stands for it. */
    // detekt ReturnCount: five guards (a reaction, not a stored envelope, row gone, not an incoming text, chat gone).
    @Suppress("ReturnCount")
    suspend fun offer(
        context: Context,
        runtime: MessagingRuntime,
        outcome: EnvelopeOutcome,
    ): Boolean {
        // foreground = false: the candidate rule without its background-only guard, which this path replaces.
        val reaction = NotificationGate.reactionCandidate(outcome, foreground = false)
        if (reaction != null) return offerReaction(context, runtime, reaction)
        val id = NotificationGate.candidate(outcome, foreground = false) ?: return false
        val row = withContext(MsgrDb.dispatcher) { runtime.dao.message(id) } ?: return false
        if (!NotificationGate.notifies(row, runtime.selfAci)) return false
        // MSGR-33.9-ANDROID: the chat's screenshot requirement is read in the SAME hop as the conversation (the nested
        // hop runs inline), so no suspension sits between the privacy read and the final lock re-read (MSGR-11.128).
        val (conversation, requiresBlock) =
            withContext(MsgrDb.dispatcher) {
                runtime.conversations.conversationNow(row.conversationId)?.let {
                    it to ConversationLock.requires(runtime.db, it)
                }
            } ?: return false
        val locked = AppLockController.lock.locked.value
        // MSGR-20.1-ANDROID: the incoming tone, decided apart from the banner — the open conversation still sounds.
        MessageSounds.get(context).incoming(
            muted = conversation.muted,
            isGroup = conversation.kind == ConversationKind.Group,
            mentionsSelf = ChatListFormat.hasMention(conversation),
            locked = locked,
        )
        val privacy = runtime.db.privacy.privacy.first()
        val arrival =
            InAppBannerGate.arrival(
                conversation = conversation,
                body = row.body,
                previews = privacy.notificationPreviews,
                fallbackTitle = context.getString(R.string.notification_generic_title),
                chatLocked = ScreenshotPrivacy.locked(privacy.blockScreenshots, requiresBlock),
            )
        // MSGR-11.128-ANDROID: read the lock again, not [locked] — the app may have locked during the privacy read.
        return InAppBannerController.state.offer(arrival, locked = AppLockController.lock.locked.value)
    }

    /**
     * MSGR-19.4-ANDROID: a peer's reaction to a message the user sent shows the banner with the SAME title and
     * "<name> liked / disliked / loves / reacted to your message" text as its notification ([ReactionNotice]),
     * through the same [InAppBannerGate] rules (lock, call screen, the reacted chat on top, muted) and previews
     * setting. No in-app tone: a reaction is not a message, and the ticket names none.
     */
    private suspend fun offerReaction(
        context: Context,
        runtime: MessagingRuntime,
        stored: ReceiveResult.ReactionStored,
    ): Boolean {
        val reaction = ReactionNotice.resolve(context, runtime, stored) ?: return false
        val privacy = runtime.db.privacy.privacy.first()
        val chatLocked = ConversationLock.locked(runtime, reaction.conversation, privacy.blockScreenshots)
        val genericTitle = context.getString(R.string.notification_generic_title)
        val arrival =
            InAppBannerGate.arrival(
                conversation = reaction.conversation,
                body = reaction.text,
                previews = privacy.notificationPreviews,
                fallbackTitle = if (chatLocked) genericTitle else reaction.title,
                chatLocked = chatLocked,
                // The notification's own title (the reactor's profile name first), not the chat's display title.
                titleOverride = reaction.title,
            )
        // message = false: the reaction's text shows as the latest, but it is not counted as a message.
        val locked = AppLockController.lock.locked.value
        return InAppBannerController.state.offer(arrival, locked = locked, message = false)
    }
}
