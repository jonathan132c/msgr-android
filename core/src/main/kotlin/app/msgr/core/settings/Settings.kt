package app.msgr.core.settings

import app.msgr.core.username.UsernameRules
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.Locale

/** The settings table's keys (MSGR-3.8-ANDROID); the stored names never change once shipped. */
object SettingKeys {
    /** Lock the app behind BiometricPrompt after more than 30 s in the background. */
    const val APP_LOCK = "app_lock"

    /** FLAG_SECURE on every shell screen (no screenshots, blank recents thumbnail). */
    const val BLOCK_SCREENSHOTS = "block_screenshots"

    /** Send read receipts for messages this device displays. */
    const val READ_RECEIPTS = "read_receipts"

    /** Send typing indicators while composing. */
    const val TYPING_INDICATORS = "typing_indicators"

    /** The disappearing-message timer new chats start with, in seconds; 0 is off. */
    const val DEFAULT_TIMER_S = "default_timer_s"

    /** Whether the phone number goes into anything the app shares ([NumberVisibility]). */
    const val NUMBER_VISIBILITY = "number_visibility"

    /**
     * Who can find this account by its number ([FindByNumber]). Since MSGR-2.8-ANDROID it is written only after PUT
     * /accounts/discoverability accepted it (app.msgr.core.discovery.DiscoverabilitySync).
     */
    const val FIND_BY_NUMBER = "find_by_number"

    /**
     * The find_by_number value the server last accepted (MSGR-2.8-ANDROID), absent until the first PUT
     * /accounts/discoverability; a difference from [FIND_BY_NUMBER] is pushed again at the next start.
     */
    const val FIND_BY_NUMBER_SYNCED = "find_by_number_synced"

    /** Route every call through the relay so the peer never learns this device's IP address. */
    const val ALWAYS_RELAY_CALLS = "always_relay_calls"

    /**
     * The local record of the server's registration lock: true after a 2xx from PUT /accounts/registration-lock,
     * false after a 2xx from DELETE. The server has no read route, so this is what the Registration lock PIN row shows.
     */
    const val REGISTRATION_LOCK = "registration_lock"

    /**
     * The local record of this account's confirmed username (MSGR-3.9-ANDROID): set after a 2xx from PUT
     * /accounts/username/confirm, cleared ("") after a 2xx from DELETE /accounts/username. The server has no read
     * route for the current username, so this is what the Privacy screen's Username row and the Username screen show.
     */
    const val USERNAME = "username"

    /**
     * The secure-backup tier while backups are on (MSGR-9.2-ANDROID): "free" or "paid"; "" once they are turned off.
     * The recovery key itself is never here — only DeviceCredentialStore's msgr.device holds it.
     */
    const val BACKUP_TIER = "backup_tier"

    /** When the last secure backup finished, epoch ms (MSGR-9.2-ANDROID): the Privacy row's "On · last <date>". */
    const val LAST_BACKUP_AT = "last_backup_at"

    /**
     * When the last secure backup run ended in a failure a retry would repeat, epoch ms (MSGR-11.35-ANDROID): the
     * foreground catch-up waits a retry window after it instead of re-running a full backup on every app open.
     */
    const val LAST_BACKUP_ATTEMPT_AT = "last_backup_attempt_at"

    /**
     * Whether a new-message notification may show the conversation title and the text decrypted on this device
     * (MSGR-3.11-ANDROID); off means every notification reads only "New message". App lock still wins when on.
     */
    const val NOTIFICATION_PREVIEWS = "notification_previews"

    /**
     * Whether the composer previews an https link in a draft (MSGR-5.12-ANDROID): the consent gate. Off means no
     * preview is ever offered or fetched; on lets the sender's device generate it by itself after a pause in typing
     * (MSGR-5.19-ANDROID).
     */
    const val LINK_PREVIEWS = "link_previews"

    /**
     * Whether the in-app message tones play (MSGR-20.4-ANDROID): off silences message_incoming and message_outgoing
     * while the app is open; the messages_v2 notification channel's own sound is not this setting's and keeps sounding.
     */
    const val IN_APP_SOUNDS = "in_app_sounds"

    /**
     * Stories (MSGR-23.2-ANDROID): on shows the Stories tab and accepts incoming stories; off hides the tab, deletes
     * every stored story and acknowledges-and-drops incoming story envelopes. Missing or unparseable reads on.
     */
    const val STORIES = "stories"

    /**
     * The aci whose Note to Self the user deleted from the chat list (MSGR-11.88-ANDROID); "" or absent while none is.
     * Not a privacy setting and never shown: while set, the runtime's seed recreates nothing, so a deletion sticks
     * across launches; an explicit open of the own account, or a sentSync naming it, recreates the row and clears it.
     */
    const val NOTE_TO_SELF_DELETED = "note_to_self_deleted"

    /**
     * The app's Appearance choice (MSGR-25.2-ANDROID): "system", "light" or "dark" ([AppearanceSetting]). Missing or
     * unparseable reads as system, so a fresh install and one upgraded from a build without the setting both follow
     * the device with no migration.
     */
    const val APPEARANCE = "appearance"
}

/**
 * The Appearance setting's stored choice (MSGR-25.2-ANDROID); stored as the lowercase name. It lives here, not beside
 * :app's theme resolver, because :core cannot import :app — :app maps it onto its own Appearance for resolveDarkTheme.
 */
enum class AppearanceSetting {
    System,
    Light,
    Dark,
    ;

    /** The stored form ("system", "light", "dark"). */
    val stored: String get() = name.lowercase(Locale.ROOT)

    /** Parsing of the stored form. */
    companion object {
        /** The value stored as [value], or null when it names none. */
        fun fromStored(value: String?): AppearanceSetting? = entries.firstOrNull { it.stored == value }
    }
}

/** Who sees this account's phone number in what the app shares; stored as the lowercase name. */
enum class NumberVisibility {
    Nobody,
    Everyone,
    ;

    /** The stored form ("nobody", "everyone"). */
    val stored: String get() = name.lowercase(Locale.ROOT)

    /** Parsing of the stored form. */
    companion object {
        /** The value stored as [value], or null when it names none. */
        fun fromStored(value: String?): NumberVisibility? = entries.firstOrNull { it.stored == value }
    }
}

/** Who can find this account by its number; stored as the lowercase name. */
enum class FindByNumber {
    Everyone,
    Nobody,
    ;

    /** The stored form ("everyone", "nobody"). */
    val stored: String get() = name.lowercase(Locale.ROOT)

    /** Parsing of the stored form. */
    companion object {
        /** The value stored as [value], or null when it names none. */
        fun fromStored(value: String?): FindByNumber? = entries.firstOrNull { it.stored == value }
    }
}

/**
 * The single rule for whether the phone number may appear in anything the app shares (MSGR-3.8-ANDROID): the New
 * message sheet and MSGR-3.9-ANDROID's username share text call this and show the username only when it is false.
 */
fun NumberVisibility.includeNumberInShares(): Boolean = this == NumberVisibility.Everyone

/**
 * Every privacy setting with its value; [DEFAULTS] is what a fresh install (an empty settings table) reads as. A
 * plain value so the policy code ([app.msgr.core.privacy.ReceiptTypingPolicy]) takes it without touching storage.
 */
data class PrivacySettings(
    val appLock: Boolean = false,
    val blockScreenshots: Boolean = false,
    val readReceipts: Boolean = true,
    val typingIndicators: Boolean = true,
    val defaultTimerSeconds: Long = 0L,
    val numberVisibility: NumberVisibility = NumberVisibility.Nobody,
    val findByNumber: FindByNumber = FindByNumber.Everyone,
    val alwaysRelayCalls: Boolean = false,
    val registrationLock: Boolean = false,
    val username: String? = null,
    /** The secure-backup tier ("free" / "paid") while backups are on, null while off (MSGR-9.2-ANDROID). */
    val backupTier: String? = null,
    /** When the last secure backup finished (epoch ms), or null when none has (MSGR-9.2-ANDROID). */
    val lastBackupAt: Long? = null,
    /** When the last backup run failed for good (epoch ms), or null when none has since backups turned on. */
    val lastBackupAttemptAt: Long? = null,
    /** Message previews in notifications (MSGR-3.11-ANDROID); on by default, which is the pre-setting behavior. */
    val notificationPreviews: Boolean = true,
    /**
     * The composer's link previews (MSGR-5.12-ANDROID), on by default. Since MSGR-5.19-ANDROID on means the sender's
     * device contacts the linked site by itself after a pause in typing; receivers never fetch it.
     *
     * Why on stays the default although the fetch is now automatic (MSGR-11.182-ANDROID): only a 1:1 chat's composer
     * fetches, and only the first https link the user typed — a site they are about to share anyway. The fetch runs
     * under LinkPreviewFetcher's policy (https only, at most 3 redirects each checked again, every address checked by
     * AddressPolicy so loopback, private and link-local hosts are refused, a 10 s budget, size caps) on the app's own
     * preview client, which sends no credential; the card shows on the chip before Send with Remove, and a removed
     * preview is not fetched again. Receivers never contact the site. A user who wants no automatic contact at all
     * turns this off in Privacy.
     */
    val linkPreviews: Boolean = true,
    /** The in-app message tones (MSGR-20.4-ANDROID); on by default, which is MSGR-20.1's behavior before the switch. */
    val inAppSounds: Boolean = true,
    /** Stories (MSGR-23.2-ANDROID): the tab, the stored stories and incoming story envelopes; on by default. */
    val stories: Boolean = true,
    /** Appearance (MSGR-25.2-ANDROID): System by default — no choice saved means follow the device. */
    val appearance: AppearanceSetting = AppearanceSetting.System,
) {
    /** True while secure backups are on. */
    val backupsOn: Boolean get() = backupTier != null

    /** Defaults and parsing of the stored rows. */
    companion object {
        /**
         * The MSGR-3.8-ANDROID defaults: app_lock off, block_screenshots off, read_receipts on, typing_indicators on,
         * default_timer_s 0, number_visibility nobody, find_by_number everyone, always_relay_calls off,
         * registration_lock off, (MSGR-3.9-ANDROID) no username, and (MSGR-3.11-ANDROID) notification_previews on.
         */
        val DEFAULTS = PrivacySettings()

        /** Reads [rows]; a missing or unparseable value falls back to its default rather than failing the screen. */
        fun fromStored(rows: Map<String, String?>): PrivacySettings = PrivacySettings(
            appLock = rows.bool(SettingKeys.APP_LOCK, DEFAULTS.appLock),
            blockScreenshots = rows.bool(SettingKeys.BLOCK_SCREENSHOTS, DEFAULTS.blockScreenshots),
            readReceipts = rows.bool(SettingKeys.READ_RECEIPTS, DEFAULTS.readReceipts),
            typingIndicators = rows.bool(SettingKeys.TYPING_INDICATORS, DEFAULTS.typingIndicators),
            defaultTimerSeconds =
            rows[SettingKeys.DEFAULT_TIMER_S]?.toLongOrNull()?.takeIf { it >= 0 } ?: DEFAULTS.defaultTimerSeconds,
            numberVisibility =
            NumberVisibility.fromStored(rows[SettingKeys.NUMBER_VISIBILITY]) ?: DEFAULTS.numberVisibility,
            findByNumber = FindByNumber.fromStored(rows[SettingKeys.FIND_BY_NUMBER]) ?: DEFAULTS.findByNumber,
            alwaysRelayCalls = rows.bool(SettingKeys.ALWAYS_RELAY_CALLS, DEFAULTS.alwaysRelayCalls),
            registrationLock = rows.bool(SettingKeys.REGISTRATION_LOCK, DEFAULTS.registrationLock),
            // Blank means "none"; anything that is not a canonical nickname.NN is read as none rather than shown.
            username = rows[SettingKeys.USERNAME]?.takeIf(UsernameRules::isUsername),
            backupTier = rows[SettingKeys.BACKUP_TIER]?.takeIf { it in BACKUP_TIERS },
            lastBackupAt = rows[SettingKeys.LAST_BACKUP_AT]?.toLongOrNull()?.takeIf { it > 0 },
            lastBackupAttemptAt = rows[SettingKeys.LAST_BACKUP_ATTEMPT_AT]?.toLongOrNull()?.takeIf { it > 0 },
            notificationPreviews = rows.bool(SettingKeys.NOTIFICATION_PREVIEWS, DEFAULTS.notificationPreviews),
            linkPreviews = rows.bool(SettingKeys.LINK_PREVIEWS, DEFAULTS.linkPreviews),
            inAppSounds = rows.bool(SettingKeys.IN_APP_SOUNDS, DEFAULTS.inAppSounds),
            stories = rows.bool(SettingKeys.STORIES, DEFAULTS.stories),
            appearance = AppearanceSetting.fromStored(rows[SettingKeys.APPEARANCE]) ?: DEFAULTS.appearance,
        )

        /** The stored backup tiers; anything else (including "") reads as off. */
        private val BACKUP_TIERS = setOf("free", "paid")

        private fun Map<String, String?>.bool(
            key: String,
            default: Boolean,
        ): Boolean = when (this[key]) {
            TRUE -> true
            FALSE -> false
            else -> default
        }

        internal const val TRUE = "true"
        internal const val FALSE = "false"
    }
}

/**
 * The typed view of the settings table (MSGR-3.8-ANDROID): one Flow per setting, each starting from its default
 * when the row is absent, plus a suspend setter that writes through [storage]. :app builds one over msgr.db.
 */
// detekt TooManyFunctions: one typed setter per settings key is the API's shape; splitting it would scatter the keys.
@Suppress("TooManyFunctions")
class Settings(
    private val storage: SettingsStorage,
) {
    /** Every privacy setting at once; emits only when a value actually changes. */
    val privacy: Flow<PrivacySettings> = storage.values.map(PrivacySettings::fromStored).distinctUntilChanged()

    /** app_lock (default off). */
    val appLock: Flow<Boolean> = field { it.appLock }

    /** block_screenshots (default off). */
    val blockScreenshots: Flow<Boolean> = field { it.blockScreenshots }

    /** read_receipts (default on). */
    val readReceipts: Flow<Boolean> = field { it.readReceipts }

    /** typing_indicators (default on). */
    val typingIndicators: Flow<Boolean> = field { it.typingIndicators }

    /** default_timer_s (default 0, off). */
    val defaultTimerSeconds: Flow<Long> = field { it.defaultTimerSeconds }

    /** number_visibility (default nobody). */
    val numberVisibility: Flow<NumberVisibility> = field { it.numberVisibility }

    /** find_by_number (default everyone). */
    val findByNumber: Flow<FindByNumber> = field { it.findByNumber }

    /** always_relay_calls (default off). */
    val alwaysRelayCalls: Flow<Boolean> = field { it.alwaysRelayCalls }

    /** registration_lock, the local record of the server state (default off). */
    val registrationLock: Flow<Boolean> = field { it.registrationLock }

    /** username, the local record of the confirmed username (default none). */
    val username: Flow<String?> = field { it.username }

    /** notification_previews (default on, MSGR-3.11-ANDROID). */
    val notificationPreviews: Flow<Boolean> = field { it.notificationPreviews }

    /** link_previews (default on, MSGR-5.12-ANDROID): whether the composer generates link previews (MSGR-5.19). */
    val linkPreviews: Flow<Boolean> = field { it.linkPreviews }

    /** in_app_sounds (default on, MSGR-20.4-ANDROID): whether the in-app message tones play. */
    val inAppSounds: Flow<Boolean> = field { it.inAppSounds }

    /** stories (default on, MSGR-23.2-ANDROID): the Stories tab and incoming stories. */
    val stories: Flow<Boolean> = field { it.stories }

    /** appearance (default System, MSGR-25.2-ANDROID): the theme choice MainActivity follows live. */
    val appearance: Flow<AppearanceSetting> = field { it.appearance }

    /** find_by_number_synced: the value the server last accepted, or null before the first sync (MSGR-2.8-ANDROID). */
    val findByNumberSynced: Flow<FindByNumber?> =
        storage.values.map { FindByNumber.fromStored(it[SettingKeys.FIND_BY_NUMBER_SYNCED]) }.distinctUntilChanged()

    /** Sets app_lock; the caller has already required a successful device authentication. */
    suspend fun setAppLock(on: Boolean) = storage.putBoolean(SettingKeys.APP_LOCK, on)

    /** Sets block_screenshots. */
    suspend fun setBlockScreenshots(on: Boolean) = storage.putBoolean(SettingKeys.BLOCK_SCREENSHOTS, on)

    /** Sets read_receipts. */
    suspend fun setReadReceipts(on: Boolean) = storage.putBoolean(SettingKeys.READ_RECEIPTS, on)

    /** Sets typing_indicators. */
    suspend fun setTypingIndicators(on: Boolean) = storage.putBoolean(SettingKeys.TYPING_INDICATORS, on)

    /** Sets default_timer_s; negative values are refused. */
    suspend fun setDefaultTimerSeconds(seconds: Long) {
        require(seconds >= 0) { "default_timer_s must be >= 0, got $seconds" }
        storage.put(SettingKeys.DEFAULT_TIMER_S, seconds.toString())
    }

    /** Sets number_visibility. */
    suspend fun setNumberVisibility(value: NumberVisibility) = storage.put(SettingKeys.NUMBER_VISIBILITY, value.stored)

    /** Sets find_by_number. */
    suspend fun setFindByNumber(value: FindByNumber) = storage.put(SettingKeys.FIND_BY_NUMBER, value.stored)

    /** Records that the server accepted find_by_number [value] (MSGR-2.8-ANDROID). */
    suspend fun setFindByNumberSynced(value: FindByNumber) {
        storage.put(SettingKeys.FIND_BY_NUMBER_SYNCED, value.stored)
    }

    /** Sets always_relay_calls. */
    suspend fun setAlwaysRelayCalls(on: Boolean) = storage.putBoolean(SettingKeys.ALWAYS_RELAY_CALLS, on)

    /** Sets notification_previews (MSGR-3.11-ANDROID). */
    suspend fun setNotificationPreviews(on: Boolean) = storage.putBoolean(SettingKeys.NOTIFICATION_PREVIEWS, on)

    /** Sets link_previews (MSGR-5.12-ANDROID). */
    suspend fun setLinkPreviews(on: Boolean) = storage.putBoolean(SettingKeys.LINK_PREVIEWS, on)

    /** Sets in_app_sounds (MSGR-20.4-ANDROID). */
    suspend fun setInAppSounds(on: Boolean) = storage.putBoolean(SettingKeys.IN_APP_SOUNDS, on)

    /** Sets stories (MSGR-23.2-ANDROID); the caller also clears the stories table when it turns off. */
    suspend fun setStories(on: Boolean) = storage.putBoolean(SettingKeys.STORIES, on)

    /** Sets appearance (MSGR-25.2-ANDROID); the running app re-themes from the [appearance] flow, no relaunch. */
    suspend fun setAppearance(value: AppearanceSetting) = storage.put(SettingKeys.APPEARANCE, value.stored)

    /** Records the server's registration lock state after a successful PUT (true) or DELETE (false). */
    suspend fun setRegistrationLock(on: Boolean) = storage.putBoolean(SettingKeys.REGISTRATION_LOCK, on)

    /**
     * Records the confirmed username after a 2xx confirm, or none (null) after a 2xx DELETE. Stored as "" for none,
     * because a settings row always holds a value; a value that is not a canonical `nickname.NN` is refused.
     */
    suspend fun setUsername(value: String?) {
        require(value == null || UsernameRules.isUsername(value)) { "username must be canonical nickname.NN" }
        storage.put(SettingKeys.USERNAME, value.orEmpty())
    }

    /**
     * Records secure backups on at [tier] ("free" or "paid"), or off (null, stored as "") — MSGR-9.2-ANDROID. Turning
     * them off also forgets the last backup time and the last failed attempt (MSGR-11.35-ANDROID): the stored copy is
     * gone, and turning them on again starts with no retry window.
     */
    suspend fun setBackupTier(tier: String?) {
        require(tier == null || tier == "free" || tier == "paid") { "backup tier must be free or paid" }
        storage.put(SettingKeys.BACKUP_TIER, tier.orEmpty())
        if (tier == null) {
            storage.put(SettingKeys.LAST_BACKUP_AT, "")
            storage.put(SettingKeys.LAST_BACKUP_ATTEMPT_AT, "")
        }
    }

    /** Records that a secure backup finished at [at] (epoch ms). */
    suspend fun setLastBackupAt(at: Long) = storage.put(SettingKeys.LAST_BACKUP_AT, at.toString())

    /** Records that a secure backup run failed for good at [at] (epoch ms) — MSGR-11.35-ANDROID. */
    suspend fun setLastBackupAttemptAt(at: Long) = storage.put(SettingKeys.LAST_BACKUP_ATTEMPT_AT, at.toString())

    private fun <T> field(select: (PrivacySettings) -> T): Flow<T> = privacy.map(select).distinctUntilChanged()
}

/** Booleans are stored as "true"/"false", the only spellings [PrivacySettings.fromStored] accepts. */
private suspend fun SettingsStorage.putBoolean(
    key: String,
    on: Boolean,
) = put(key, if (on) PrivacySettings.TRUE else PrivacySettings.FALSE)
