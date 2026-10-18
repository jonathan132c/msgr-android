package app.msgr.android.messaging

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.ForegroundInfo
import app.msgr.android.R

/**
 * The daily backup's foreground notification (MSGR-11.35-ANDROID), on its own silent "Backups" channel beside
 * MessageNotifier's "Messages" and CallNotifier's "Calls". It says only "Backing up your chats" under "msgr" — never a
 * conversation, contact, count or size — so it is the same text with or without app lock, and on the lock screen.
 */
object BackupNotifier {
    /** The "Backups" channel. */
    const val CHANNEL_ID = "backups"

    /** The backup's foreground notification id (Messages use 1, Calls 2 and 3). */
    const val NOTIFICATION_ID = 4

    /**
     * The [ForegroundInfo] [BackupWorker] runs under: a dataSync foreground service on API 29+ (the type the manifest
     * declares on WorkManager's SystemForegroundService), untyped below it, where the platform has no service types.
     * Creates the channel first; idempotent.
     */
    fun foregroundInfo(context: Context): ForegroundInfo {
        val channel =
            NotificationChannelCompat
                .Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(context.getString(R.string.notification_channel_backups))
                .setShowBadge(false)
                .build()
        NotificationManagerCompat.from(context).createNotificationChannel(channel)
        val notification =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_message)
                .setContentTitle(context.getString(R.string.notification_generic_title))
                .setContentText(context.getString(R.string.notification_backing_up))
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .setSilent(true)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }
}
