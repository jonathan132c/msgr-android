package app.msgr.android.messaging

import app.msgr.android.notify.MessageSounds
import app.msgr.core.messaging.SettingsMessagingPrefs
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
 */
internal suspend fun followMessagingSettings(
    settings: Settings,
    scope: CoroutineScope,
): SettingsMessagingPrefs {
    // MSGR-11.156-ANDROID: StoriesRaceProbe.beforeFollow (null in production) lets a test hold the follower behind a
    // write, the window the story gate reads stale in.
    val privacy = settings.privacy.onEach { StoriesRaceProbe.beforeFollow?.invoke(it.stories) }.stateIn(scope)
    MessageSounds.follow(privacy, scope)
    return SettingsMessagingPrefs.of(privacy)
}
