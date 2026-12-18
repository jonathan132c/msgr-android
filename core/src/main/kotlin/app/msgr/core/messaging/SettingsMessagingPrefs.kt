package app.msgr.core.messaging

import app.msgr.core.settings.PrivacySettings
import app.msgr.core.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * [MessagingPrefs] over msgr.db's settings table (MSGR-3.8-ANDROID's [Settings]): the read_receipts and
 * typing_indicators the Privacy screen writes are the ones the messaging rules read. The privacy flow is followed in
 * the caller's scope, so each call reads the latest stored value without touching storage on the caller's thread.
 */
class SettingsMessagingPrefs private constructor(
    private val current: StateFlow<PrivacySettings>,
) : MessagingPrefs {
    override fun readReceipts(): Boolean = current.value.readReceipts

    override fun typingIndicators(): Boolean = current.value.typingIndicators

    /**
     * MSGR-33.6-ANDROID / MSGR-33.9-ANDROID: the Block screenshots setting as last stored, from the same follower (so
     * never null once followed): the screenshot flag's live read, and what this device's lock state for a chat is
     * computed from.
     */
    fun blockScreenshots(): Boolean = current.value.blockScreenshots

    /** Every distinct value of [blockScreenshots], the current one first, from the same follower. */
    val blockScreenshotsChanges: Flow<Boolean> = current.map { it.blockScreenshots }.distinctUntilChanged()

    /** MSGR-23.2-ANDROID: the Stories switch as last stored — the story gate's live read. */
    fun stories(): Boolean = current.value.stories

    /**
     * MSGR-11.156-ANDROID: suspends until [stories] reads [expected] — the SAME follower the story gate reads, so a
     * caller knows the gate has seen a write (Privacy's second clear once off has reached it). Never opens another
     * subscription to the settings table.
     */
    suspend fun awaitStories(expected: Boolean) {
        current.first { it.stories == expected }
    }

    /** Construction: waits for the stored values first, so a fresh read never falls back to a default. */
    companion object {
        /** Follows [settings] in [scope] until it is cancelled; returns once the first stored values are read. */
        suspend fun follow(
            settings: Settings,
            scope: CoroutineScope,
        ): SettingsMessagingPrefs = of(settings.privacy.stateIn(scope))

        /**
         * Over [privacy], an already-followed settings flow (MSGR-11.137-ANDROID): lets the caller share ONE
         * subscription to the settings table with its other followers instead of opening another query chain.
         */
        fun of(privacy: StateFlow<PrivacySettings>): SettingsMessagingPrefs = SettingsMessagingPrefs(privacy)
    }
}
