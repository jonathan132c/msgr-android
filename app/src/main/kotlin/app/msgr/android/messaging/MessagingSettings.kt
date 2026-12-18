package app.msgr.android.messaging

import app.msgr.android.BuildConfig
import app.msgr.android.notify.MessageSounds
import app.msgr.core.messaging.SettingsMessagingPrefs
import app.msgr.core.profile.ScreenshotFlagSync
import app.msgr.core.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn

/**
 * The messaging runtime's settings followers (MSGR-11.137-ANDROID, split out of Messaging.build so it tests on the
 * JVM): read_receipts / typing_indicators for :core's rules (MSGR-3.8-ANDROID) and the In-app sounds switch for the
 * tones (MSGR-20.4-ANDROID). Both read ONE subscription to [settings]' privacy flow, followed in [scope]: each
 * collection of SettingsDao's flow is its own query chain over msgr.db, and a second follower would also be a second
 * first read to wait for. Returns once the stored values have been read, so the first tone and the first receipt after
 * a runtime build already honor switches stored before a relaunch.
 *
 * MSGR-33.6-ANDROID: the same shared flow also feeds [ScreenshotFlagSync.follow]: on the PRIMARY device ([selfDeviceId]
 * 1, re-derived from the stored credential by the caller, never relayed) [onBlockScreenshots] runs once with the stored
 * Block screenshots value (the launch publish) and again on every change; a linked device never starts it. No second
 * subscription to the settings table is opened.
 */
internal suspend fun followMessagingSettings(
    settings: Settings,
    scope: CoroutineScope,
    selfDeviceId: Int,
    onBlockScreenshots: (Boolean) -> Unit,
): SettingsMessagingPrefs {
    // MSGR-11.156-ANDROID: debug tests can hold the follower behind a write, the window the story gate reads stale
    // in. MSGR-11.159-ANDROID: release never reads or invokes the probe, even if a callback has been installed.
    val updates =
        if (BuildConfig.DEBUG) {
            settings.privacy.onEach { StoriesRaceProbe.beforeFollow?.invoke(it.stories) }
        } else {
            settings.privacy
        }
    val privacy = updates.stateIn(scope)
    MessageSounds.follow(privacy, scope)
    ScreenshotFlagSync.follow(privacy, selfDeviceId, onBlockScreenshots, scope)
    return SettingsMessagingPrefs.of(privacy)
}
