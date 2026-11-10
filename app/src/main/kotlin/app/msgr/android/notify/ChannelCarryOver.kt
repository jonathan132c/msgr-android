package app.msgr.android.notify

import androidx.core.app.NotificationManagerCompat

/**
 * What the messages_v2 channel takes over from the legacy "messages" channel on upgrade (MSGR-11.127-ANDROID): the
 * user's importance (incl. IMPORTANCE_NONE, the channel turned off) and lock-screen visibility. Pure, so the rule is
 * pinned on the JVM; [MessageNotifier.createChannel] applies it only when messages_v2 does not exist yet.
 */
data class ChannelCarryOver(
    val importance: Int,
    /** Null = leave the platform default ("no override"). */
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
         * A channel's lock-screen visibility when nothing overrides it. Public as
         * NotificationListenerService.Ranking.VISIBILITY_NO_OVERRIDE only since API 31, but the platform has used
         * this value since channels exist (API 26, our minSdk), so it is a literal here rather than an inlined field.
         */
        const val VISIBILITY_NO_OVERRIDE = -1000
    }
}
