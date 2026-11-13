package app.msgr.android.ui.privacy

/** Test tags of the Privacy screen, its PIN dialog and the app-lock view (MSGR-3.8-ANDROID). */
object PrivacyTags {
    const val ROOT = "privacy.root"
    const val BACK = "privacy.back"
    const val USERNAME = "privacy.row.username"
    const val NUMBER_VISIBILITY = "privacy.row.number_visibility"
    const val FIND_BY_NUMBER = "privacy.row.find_by_number"
    const val READ_RECEIPTS = "privacy.row.read_receipts"
    const val TYPING_INDICATORS = "privacy.row.typing_indicators"

    /** The message-previews-in-notifications switch (MSGR-3.11-ANDROID). */
    const val NOTIFICATION_PREVIEWS = "privacy.row.notification_previews"

    /** The link-previews switch (MSGR-5.12-ANDROID). */
    const val LINK_PREVIEWS = "privacy.row.link_previews"

    /** The In-app sounds switch (MSGR-20.4-ANDROID): the in-app message tones, not the notification's sound. */
    const val IN_APP_SOUNDS = "privacy.row.in_app_sounds"

    /** The Stories switch (MSGR-23.2-ANDROID): the Stories tab, stored stories and incoming story envelopes. */
    const val STORIES = "privacy.row.stories"
    const val DEFAULT_TIMER = "privacy.row.default_timer"
    const val APP_LOCK = "privacy.row.app_lock"
    const val BLOCK_SCREENSHOTS = "privacy.row.block_screenshots"
    const val ALWAYS_RELAY_CALLS = "privacy.row.always_relay_calls"
    const val REGISTRATION_LOCK = "privacy.row.registration_lock"
    const val LINKED_DEVICES = "privacy.row.linked_devices"
    const val SECURE_BACKUPS = "privacy.row.secure_backups"
    const val BLOCKED_USERS = "privacy.row.blocked_users"
    const val BLOCKED_ROOT = "privacy.blocked.root"
    const val BLOCKED_BACK = "privacy.blocked.back"
    const val BLOCKED_EMPTY = "privacy.blocked.empty"

    /** The Unblock button of blocked conversation [id] (MSGR-5.6-ANDROID). */
    fun blockedUnblock(id: String): String = "privacy.blocked.unblock.$id"
    const val NOTICE = "privacy.notice"
    const val PIN_FIRST = "privacy.pin.first"
    const val PIN_SECOND = "privacy.pin.second"
    const val PIN_CONFIRM = "privacy.pin.confirm"
    const val SETTINGS_PRIVACY_ROW = "settings.row.privacy"
    const val LOCK_VIEW = "app_lock.view"
    const val LOCK_UNLOCK = "app_lock.unlock"
    const val LOCK_PENDING = "app_lock.pending"
    const val LOCK_OPEN_FAILED = "app_lock.open_failed"
    const val LOCK_RETRY = "app_lock.retry"
    const val LOCK_SETTINGS = "app_lock.settings"
}
