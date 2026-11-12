package app.msgr.android.notify

import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit

/**
 * What the messages_v2 channel takes over from the legacy "messages" channel on upgrade (MSGR-11.127-ANDROID): the
 * user's importance (incl. IMPORTANCE_NONE, the channel turned off) and lock-screen visibility. Pure, so the rule is
 * pinned on the JVM; [MessageNotifier.createChannel] applies it only when messages_v2 does not exist yet.
 *
 * Importance goes onto the new channel. Lock-screen visibility cannot: AOSP's PreferencesHelper replaces an
 * app-supplied lockscreenVisibility with the package default ("no override") when it creates a channel (seen on
 * mediumPhoneApi35: VISIBILITY_SECRET in, -1000 out). So the carried value is recorded ([CarriedLockScreen]) and
 * applied per notification instead ([notificationVisibility]).
 */
data class ChannelCarryOver(
    val importance: Int,
    /** Null = the legacy channel had no override (or there was none). */
    val lockscreenVisibility: Int?,
) {
    companion object {
        /** No legacy channel (null values) or an unspecified value falls back to the fresh-install defaults. */
        fun from(
            legacyImportance: Int?,
            legacyLockscreenVisibility: Int?,
        ): ChannelCarryOver {
            val importance = legacyImportance?.takeUnless { it == NotificationManagerCompat.IMPORTANCE_UNSPECIFIED }
            val visibility = legacyLockscreenVisibility?.takeUnless { it == VISIBILITY_NO_OVERRIDE }
            return ChannelCarryOver(importance ?: NotificationManagerCompat.IMPORTANCE_HIGH, visibility)
        }

        /**
         * The visibility a message notification is posted with. A legacy "hide on the lock screen" (VISIBILITY_SECRET)
         * makes every notification secret while messages_v2 still has no override of its own; once the user picks a
         * lock-screen setting for messages_v2 the system applies theirs. Otherwise VISIBILITY_PRIVATE, with the generic
         * public version, as always. A carried VISIBILITY_PRIVATE is exactly that; a carried VISIBILITY_PUBLIC is
         * deliberately not widened to content on the lock screen: the public version stays the generic one
         * (MSGR-3.11's rule), which is what the user already saw under the legacy channel.
         */
        fun notificationVisibility(
            carried: Int?,
            channelVisibility: Int?,
        ): Int {
            val channelHasNoOverride = channelVisibility == null || channelVisibility == VISIBILITY_NO_OVERRIDE
            return if (carried == NotificationCompat.VISIBILITY_SECRET && channelHasNoOverride) {
                NotificationCompat.VISIBILITY_SECRET
            } else {
                NotificationCompat.VISIBILITY_PRIVATE
            }
        }

        /**
         * A channel's lock-screen visibility when nothing overrides it. Public as
         * NotificationListenerService.Ranking.VISIBILITY_NO_OVERRIDE only since API 31, but the platform has used
         * this value since channels exist (API 26, our minSdk), so it is a literal here rather than an inlined field.
         */
        const val VISIBILITY_NO_OVERRIDE = -1000
    }
}

/**
 * The legacy channel's lock-screen visibility, kept after the channel is deleted (MSGR-11.127-ANDROID) in the
 * app-private "msgr.notify" preferences: a notification setting only, never message content, excluded from backups
 * like every app file. Written by the upgrade, before messages_v2 is created (MSGR-11.142-ANDROID), so a crash cannot
 * lose it; re-recorded idempotently if that start crashed before the channel existed.
 */
object CarriedLockScreen {
    private const val FILE = "msgr.notify"
    private const val KEY = "legacy_lockscreen_visibility"

    fun record(
        context: Context,
        visibility: Int,
    ) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit(commit = true) { putInt(KEY, visibility) }
    }

    fun carried(context: Context): Int? {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        return if (prefs.contains(KEY)) prefs.getInt(KEY, ChannelCarryOver.VISIBILITY_NO_OVERRIDE) else null
    }
}
