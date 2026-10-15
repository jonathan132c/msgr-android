package app.msgr.android.calls

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import app.msgr.android.MainActivity
import app.msgr.android.R

/**
 * Call notifications (MSGR-8.2-ANDROID) on their own "Calls" channel, beside MessageNotifier's "Messages": an incoming
 * offer posts a full-screen CallStyle notification with Answer / Decline (the full-screen intent opens the call screen
 * over the lock screen), and the foreground service shows an ongoing CallStyle with Hang up. Under app lock the caller
 * is named only "msgr", and the ongoing call never names the peer at all; the lock-screen version is always generic.
 */
object CallNotifier {
    /** The "Calls" channel. */
    const val CHANNEL_ID = "calls"

    /** The ongoing call's notification id, shared with the foreground service. */
    const val ONGOING_ID = 2
    private const val RINGING_ID = 3

    /** Creates (or updates) the "Calls" channel; idempotent, called on every app start. */
    fun createChannel(context: Context) {
        val channel =
            NotificationChannelCompat
                .Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName(context.getString(R.string.notification_channel_calls))
                .build()
        NotificationManagerCompat.from(context).createNotificationChannel(channel)
    }

    /** Rings: the incoming-call notification for [callerTitle] (generic under [appLock]), voice or [video]. */
    fun ring(
        context: Context,
        callerTitle: String,
        video: Boolean,
        appLock: Boolean,
    ) {
        // API 33+ needs the POST_NOTIFICATIONS grant, and the user can turn notifications off entirely.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        val generic = context.getString(R.string.notification_generic_title)
        val name = if (appLock || callerTitle.isBlank()) generic else callerTitle
        val text = context.getString(if (video) R.string.call_incoming_video else R.string.call_incoming_voice)
        val show = activityIntent(context, CallLaunch.ACTION_SHOW)
        val style =
            NotificationCompat.CallStyle.forIncomingCall(
                person(name),
                broadcastIntent(context, CallActionReceiver.ACTION_DECLINE),
                activityIntent(context, CallLaunch.ACTION_ANSWER),
            )
        val public =
            builder(context)
                .setContentTitle(generic)
                .setContentText(text)
                .build()
        val notification =
            builder(context)
                .setContentText(text)
                .setStyle(style)
                .setContentIntent(show)
                .setFullScreenIntent(show, true)
                .setOngoing(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(public)
                .build()
        NotificationManagerCompat.from(context).notify(RINGING_ID, notification)
    }

    /** Stops ringing (answered, declined, missed or hung up). */
    fun cancelRinging(context: Context) {
        NotificationManagerCompat.from(context).cancel(RINGING_ID)
    }

    /** The foreground service's notification: an ongoing call, named only "msgr", with Hang up. */
    fun ongoing(context: Context): Notification {
        val generic = context.getString(R.string.notification_generic_title)
        val style =
            NotificationCompat.CallStyle.forOngoingCall(
                person(generic),
                broadcastIntent(context, CallActionReceiver.ACTION_HANG_UP),
            )
        return builder(context)
            .setContentText(context.getString(R.string.notification_ongoing_call))
            .setStyle(style)
            .setContentIntent(activityIntent(context, CallLaunch.ACTION_SHOW))
            .setOngoing(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
    }

    private fun builder(context: Context): NotificationCompat.Builder = NotificationCompat
        .Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_stat_message)
        .setCategory(NotificationCompat.CATEGORY_CALL)
        .setPriority(NotificationCompat.PRIORITY_HIGH)

    private fun person(name: String): Person = Person
        .Builder()
        .setName(name)
        .setImportant(true)
        .build()

    /**
     * Opens MainActivity on the call screen for [action]; explicit and immutable. Answer carries
     * [CallLaunch.answerToken], so only this PendingIntent — never another app's intent to the exported launcher —
     * answers a call.
     */
    private fun activityIntent(
        context: Context,
        action: String,
    ): PendingIntent {
        val intent =
            Intent(context, MainActivity::class.java)
                .putExtra(CallLaunch.EXTRA_CALL_ACTION, action)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (action == CallLaunch.ACTION_ANSWER) intent.putExtra(CallLaunch.EXTRA_CALL_TOKEN, CallLaunch.answerToken)
        return PendingIntent.getActivity(
            context,
            action.hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    /** Delivers [action] to the app's own non-exported [CallActionReceiver]; explicit and immutable. */
    private fun broadcastIntent(
        context: Context,
        action: String,
    ): PendingIntent = PendingIntent.getBroadcast(
        context,
        action.hashCode(),
        Intent(context, CallActionReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
