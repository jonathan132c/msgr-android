package app.msgr.android.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import android.service.notification.StatusBarNotification
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import app.msgr.android.MainActivity
import app.msgr.android.R
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.core.live.IncomingNotice
import app.msgr.core.messaging.EnvelopeOutcome
import app.msgr.core.messaging.ReceiveResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * New-message notifications (MSGR-3.7-ANDROID) on the "Messages" channel: while the app is not in the foreground, a
 * received text shows the conversation's title and the body decrypted on this device — or only "New message" when
 * the app-lock setting is on, when the notification_previews setting is off (MSGR-3.11-ANDROID), or when the message
 * has no text (both settings read from msgr.db, since an FCM-started process has no UI state). The lock-screen
 * (public) version is always the generic one. Tapping opens the conversation. Turning previews off also redacts the
 * notifications already shown ([redactShown], MSGR-11.39-ANDROID). While an activity is resumed, a message shows the
 * in-app banner instead of a notification (MSGR-19.1-ANDROID, [InAppBannerFeed]). The channel sounds the bundled
 * notification tone (MSGR-20.1-ANDROID; the in-app tones are [MessageSounds]'). Nothing here is logged.
 */
object MessageNotifier {
    /**
     * The one channel, "Messages" (MSGR-20.1-ANDROID: `messages_v2`, sounding raw/notification). A channel's sound is
     * immutable once created, so the sound needed a new channel id; [LEGACY_CHANNEL_ID] is deleted on every start.
     */
    const val CHANNEL_ID = "messages_v2"

    /** The soundless "Messages" channel every build before MSGR-20.1-ANDROID created; [createChannel] deletes it. */
    const val LEGACY_CHANNEL_ID = "messages"

    /** The MainActivity extra naming the conversation a tapped notification opens. */
    const val EXTRA_CONVERSATION_ID = "app.msgr.android.extra.CONVERSATION_ID"

    /**
     * Held while a reaction is posted, cancelled or redacted (MSGR-19.4-ANDROID), so a redaction never runs between
     * a reaction's last privacy check and its post.
     */
    private val redactionLock = Any()

    /** Bumped by every [redactShown]; a reaction prepared under an older value posts only the generic copy. */
    private var redactionVersion = 0L

    /**
     * Conversations whose reaction notification this process last posted with a preview. Android can accept a post
     * before it lists the notification in activeNotifications, so [redactShown] revokes these by tag even when its
     * snapshot does not show them yet. Guarded by [redactionLock].
     */
    private val detailedReactions = mutableSetOf<String>()

    /**
     * Creates (or updates) the "Messages" channel and deletes the legacy one; idempotent, called on every app start
     * (MsgrApp.onCreate). The channel sounds the bundled raw/notification as an instant-message notification
     * (MSGR-20.1-ANDROID).
     *
     * Upgrade (MSGR-11.127-ANDROID): when messages_v2 does not exist yet and the legacy channel does, the new channel
     * is created with the legacy channel's importance (incl. a user's "off", IMPORTANCE_NONE) BEFORE the legacy one is
     * deleted, so the user's choice survives the id change; the platform honours importance on a channel's first
     * creation. The legacy lock-screen visibility is recorded ([CarriedLockScreen]) and applied to every posted
     * notification ([ChannelCarryOver.notificationVisibility]), because AOSP overwrites an app-supplied channel
     * lockscreenVisibility with "no override" on creation (seen on mediumPhoneApi35). It is recorded BEFORE messages_v2
     * is created (MSGR-11.142-ANDROID): a crash between creation and the record would lose a SECRET choice for good,
     * since the next start sees messages_v2 and copies nothing; a crash before creation just re-records it next start.
     * Once messages_v2 exists nothing is copied: the system owns it, and createNotificationChannel can only update it.
     */
    fun createChannel(context: Context) = migrateChannel(context, CHANNEL_ID, LEGACY_CHANNEL_ID)

    /**
     * [createChannel]'s body over explicit ids. The platform un-deletes a re-created channel id with the settings it
     * had, and an app can never raise a channel's importance again, so an instrumented upgrade check with a lowered
     * importance runs it over ids of its own instead of leaving messages_v2 lowered for the rest of the suite.
     */
    @VisibleForTesting
    internal fun migrateChannel(
        context: Context,
        channelId: String,
        legacyChannelId: String,
    ) {
        val manager = NotificationManagerCompat.from(context)
        val legacy =
            if (manager.getNotificationChannel(channelId) == null) {
                manager.getNotificationChannel(legacyChannelId)
            } else {
                null
            }
        val carry = ChannelCarryOver.from(legacy?.importance, legacy?.lockscreenVisibility)
        val channel =
            NotificationChannel(
                channelId,
                context.getString(R.string.notification_channel_messages),
                carry.importance,
            ).apply { setSound(soundUri(context), soundAttributes()) }
        // Recorded BEFORE messages_v2 exists (MSGR-11.142-ANDROID): a crash after creating it would lose the choice.
        carry.lockscreenVisibility?.let { CarriedLockScreen.record(context, it) }
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        manager.deleteNotificationChannel(legacyChannelId)
    }

    /**
     * android.resource://<package>/raw/notification, built from the resource's own names so the reference to
     * R.raw.notification is a compiled one (no resource is kept alive by a string alone).
     */
    private fun soundUri(context: Context): Uri {
        val resources = context.resources
        val id = R.raw.notification
        val path = "${resources.getResourceTypeName(id)}/${resources.getResourceEntryName(id)}"
        return "${ContentResolver.SCHEME_ANDROID_RESOURCE}://${context.packageName}/$path".toUri()
    }

    // The ticket's usage for a chat message's notification; API 33 deprecated it in favour of USAGE_NOTIFICATION,
    // which the platform maps it to anyway, so keeping the more specific value changes nothing on newer releases.
    @Suppress("DEPRECATION")
    private fun soundAttributes(): AudioAttributes = AudioAttributes
        .Builder()
        .setUsage(AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_INSTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    /**
     * Posts a notification for [outcome] when [NotificationGate] says it is a text received in the background. While
     * an activity is resumed (MSGR-19.1-ANDROID) the message goes to the in-app banner INSTEAD ([InAppBannerFeed]) and
     * nothing is posted; with no activity resumed this is exactly the background path it always was.
     *
     * MSGR-19.4-ANDROID: a peer's reaction to a message the user sent ([NotificationGate.reactionCandidate]) posts
     * "<name> liked / disliked / loves / reacted to your message" ([ReactionNotice.notice]) through the SAME privacy
     * rule, public version and per-conversation tag as a message, so app lock / previews off show "New message". It
     * has its own id under that tag ([REACTION_NOTIFICATION_ID]), so it never replaces an unread message's
     * notification; [cancel] and [redactShown] cover both ids. A muted chat posts no reaction notification.
     */
    // detekt ReturnCount: five guards (banner instead, a reaction, not a background text, row gone, not incoming).
    @Suppress("ReturnCount")
    suspend fun onOutcome(
        context: Context,
        runtime: MessagingRuntime,
        outcome: EnvelopeOutcome,
        foreground: Boolean,
    ) {
        if (InAppBannerController.state.activityResumed) {
            InAppBannerFeed.offer(context, runtime, outcome)
            return
        }
        NotificationGate.reactionCandidate(outcome, foreground)?.let { stored ->
            postReaction(context, runtime, stored)
            return
        }
        val id = NotificationGate.candidate(outcome, foreground) ?: return
        val row = withContext(MsgrDb.dispatcher) { runtime.dao.message(id) } ?: return
        if (!NotificationGate.notifies(row, runtime.selfAci)) return
        val conversation = withContext(MsgrDb.dispatcher) { runtime.conversations.conversationNow(row.conversationId) }
        // One snapshot of msgr.db's settings: an FCM-started process has no UI state to ask (MSGR-3.11-ANDROID).
        val privacy = runtime.db.privacy.privacy.first()
        // MSGR-33.9-ANDROID: a chat locked on this phone shows no sender and no text; one this device cannot read at
        // all is treated the same way.
        val locked =
            conversation == null || ConversationLock.locked(runtime, conversation, privacy.blockScreenshots)
        val notice =
            IncomingNotice.noticeFor(
                appLock = privacy.appLock,
                previews = privacy.notificationPreviews,
                senderTitle = conversation?.title ?: context.getString(R.string.notification_generic_title),
                body = row.body,
                locked = locked,
            )
        post(context, row.conversationId, notice)
    }

    /**
     * Posts [stored]'s reaction notification (MSGR-19.4-ANDROID). Its privacy settings are read while suspended, so a
     * preview is posted only when no [redactShown] ran since the read began (the generic copy otherwise), and the
     * check and the post happen under [redactionLock]. Muting is checked again after the preview was prepared.
     *
     * MSGR-11.203-ANDROID: only the msgr.db reads run on its single-writer dispatcher, each a short hop; the post
     * (binder IPC, under [redactionLock], which the main thread also takes) runs off it, so message writes are never
     * queued behind the notification service. A mute can therefore land between that check and the post, so once
     * posted the chat is read again and a reaction posted into a chat muted meanwhile is cancelled: no mute keeps one.
     */
    private suspend fun postReaction(
        context: Context,
        runtime: MessagingRuntime,
        stored: ReceiveResult.ReactionStored,
    ) {
        val version = synchronized(redactionLock) { redactionVersion }
        val (conversationId, notice) = ReactionNotice.notice(context, runtime, stored) ?: return
        if (mutedNow(runtime, conversationId)) return
        val posted =
            synchronized(redactionLock) {
                val copy = if (version == redactionVersion) notice else IncomingNotice.Generic
                val posted = post(context, conversationId, copy, REACTION_NOTIFICATION_ID)
                if (posted && copy is IncomingNotice.Detailed) {
                    detailedReactions += conversationId
                } else {
                    detailedReactions -= conversationId
                }
                posted
            }
        if (posted && mutedNow(runtime, conversationId)) {
            synchronized(redactionLock) {
                detailedReactions -= conversationId
                NotificationManagerCompat.from(context).cancel(conversationId, REACTION_NOTIFICATION_ID)
            }
        }
    }

    /** Whether [conversationId] is muted (or gone), read in one short hop onto msgr.db's single-writer dispatcher. */
    private suspend fun mutedNow(
        runtime: MessagingRuntime,
        conversationId: String,
    ): Boolean = withContext(MsgrDb.dispatcher) {
        runtime.conversations.conversationNow(conversationId)?.muted != false
    }

    /**
     * Removes [conversationId]'s notification, if one is showing (MSGR-11.26-ANDROID): the expiry job calls it for
     * every conversation it deleted messages from, because the notification may still show a deleted body in the
     * shade. There is one notification per conversation, so this also removes it when it announced a newer message
     * that has no timer — accepted: an expired body staying readable is worse than a notification gone early. The
     * conversation's reaction notification (MSGR-19.4-ANDROID) goes with it.
     */
    fun cancel(
        context: Context,
        conversationId: String,
    ): Unit = synchronized(redactionLock) {
        detailedReactions -= conversationId
        val manager = NotificationManagerCompat.from(context)
        NOTIFICATION_IDS.forEach { manager.cancel(conversationId, it) }
    }

    /**
     * Redacts every message notification already in the shade (MSGR-11.39-ANDROID): Privacy calls it right after
     * notification_previews is turned off, because [onOutcome] reads the setting only when it posts, so a
     * notification posted earlier would otherwise keep showing its message text. Each one is re-posted as the generic
     * form — exactly what [IncomingNotice.noticeFor] gives with previews off — under the same conversation tag, so
     * a tap still opens that conversation and its original time is kept; it never sounds or pops up again. One that
     * cannot be re-posted (permission revoked, notifications off) is removed instead, like [cancel] (MSGR-11.26).
     * Only this channel's per-conversation notifications are touched, never the backup or call ones.
     *
     * MSGR-19.4-ANDROID: reaction notifications are redacted the same way. A reaction this process posted with a
     * preview that Android does not list yet is cancelled (the cancel is queued after its post), and any reaction
     * still being prepared posts the generic copy ([postReaction]).
     *
     * MSGR-33.9-ANDROID: [only] narrows it to the conversations it accepts — [LockedNotifications] redacts the chats
     * that became locked on this phone, and leaves every other chat's notification as it was.
     */
    fun redactShown(
        context: Context,
        only: (conversationId: String) -> Boolean = { true },
    ): Unit = synchronized(redactionLock) {
        redactionVersion++
        val shown = shownTagged(context).filter { posted -> posted.tag?.let(only) == true }
        val listedReactions = shown.filter { it.id == REACTION_NOTIFICATION_ID }.mapNotNull { it.tag }.toSet()
        val manager = NotificationManagerCompat.from(context)
        val revoked = detailedReactions.filter(only).toSet()
        (revoked - listedReactions).forEach { manager.cancel(it, REACTION_NOTIFICATION_ID) }
        detailedReactions -= revoked
        shown.forEach { posted ->
            val conversationId = posted.tag ?: return@forEach
            val postedAt = posted.notification.`when`
            if (!post(context, conversationId, IncomingNotice.Generic, posted.id, redactedAt = postedAt)) {
                cancel(context, conversationId)
            }
        }
    }

    /**
     * Posts [notice] for [conversationId] under [id] (a message or, MSGR-19.4-ANDROID, a reaction); false when the
     * system would not show it (no grant, or turned off). [redactedAt] marks a re-post that replaces a notification
     * already shown ([redactShown]): it keeps that original time and does not alert a second time.
     */
    private fun post(
        context: Context,
        conversationId: String,
        notice: IncomingNotice,
        id: Int = NOTIFICATION_ID,
        redactedAt: Long? = null,
    ): Boolean {
        // API 33+ needs the runtime POST_NOTIFICATIONS grant; the user can also turn notifications off entirely.
        val granted =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        val manager = NotificationManagerCompat.from(context)
        if (!granted || !manager.areNotificationsEnabled()) return false
        val generic =
            builder(context, conversationId)
                .setContentTitle(context.getString(R.string.notification_generic_title))
                .setContentText(context.getString(R.string.notification_new_message))
        // The public (lock-screen) version is built before the branch, so it is the generic one in every case.
        val lockScreen = generic.build()
        // The Detailed branch is the ONLY place a conversation title or any message text is set (MSGR-3.11-ANDROID).
        val shown =
            when (notice) {
                IncomingNotice.Generic -> generic
                is IncomingNotice.Detailed -> builder(context, conversationId)
                    .setContentTitle(notice.title)
                    .setContentText(notice.text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(notice.text))
            }
        redactedAt?.let { shown.setWhen(it).setOnlyAlertOnce(true) }
        // Private with the generic public version, or secret when the legacy channel hid it (MSGR-11.127-ANDROID).
        val visibility =
            ChannelCarryOver.notificationVisibility(
                carried = CarriedLockScreen.carried(context),
                channelVisibility = manager.getNotificationChannel(CHANNEL_ID)?.lockscreenVisibility,
            )
        val notification =
            shown
                .setVisibility(visibility)
                .setPublicVersion(lockScreen)
                .build()
        // One notification per conversation and kind: a newer message (or reaction) replaces the older one.
        manager.notify(conversationId, id, notification)
        return true
    }

    private const val NOTIFICATION_ID = 1

    /** A conversation's reaction notification (MSGR-19.4-ANDROID), beside its message notification. */
    private const val REACTION_NOTIFICATION_ID = 2
    internal val NOTIFICATION_IDS = listOf(NOTIFICATION_ID, REACTION_NOTIFICATION_ID)
}

/**
 * This channel's per-conversation message and reaction notifications now in the shade (tag = conversation id); never
 * the backup or call ones. Outside the object, which sits at detekt's function cap.
 */
internal fun shownTagged(context: Context): List<StatusBarNotification> = context
    .getSystemService(NotificationManager::class.java)
    ?.activeNotifications
    .orEmpty()
    .filter {
        it.id in MessageNotifier.NOTIFICATION_IDS &&
            it.notification.channelId == MessageNotifier.CHANNEL_ID &&
            it.tag != null
    }

// Outside the object since MSGR-19.4-ANDROID's reaction path, which keeps MessageNotifier under detekt's function cap.
private fun builder(
    context: Context,
    conversationId: String,
): NotificationCompat.Builder = NotificationCompat
    .Builder(context, MessageNotifier.CHANNEL_ID)
    .setSmallIcon(R.drawable.ic_stat_message)
    .setCategory(NotificationCompat.CATEGORY_MESSAGE)
    .setPriority(NotificationCompat.PRIORITY_HIGH)
    .setAutoCancel(true)
    .setContentIntent(openIntent(context, conversationId))

/** Opens MainActivity on [conversationId]; immutable, so no receiver can rewrite where it goes. */
private fun openIntent(
    context: Context,
    conversationId: String,
): PendingIntent {
    val intent =
        Intent(context, MainActivity::class.java)
            .putExtra(MessageNotifier.EXTRA_CONVERSATION_ID, conversationId)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
    return PendingIntent.getActivity(
        context,
        conversationId.hashCode(),
        intent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
