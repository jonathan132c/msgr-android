package app.msgr.android.ui.contact

/**
 * Stable test identifiers of the contact profile (MSGR-18.1-ANDROID). The screen and its four chat-setting rows carry
 * the ids the ticket names (contact-profile, contact-profile-verify, -mute, -timer, -block); the rest follow them.
 */
object ContactProfileTags {
    const val ROOT = "contact-profile"
    const val VERIFY = "contact-profile-verify"
    const val MUTE = "contact-profile-mute"
    const val TIMER = "contact-profile-timer"
    const val BLOCK = "contact-profile-block"

    const val BACK = "contact-profile-back"
    const val AVATAR = "contact-profile-avatar"

    /** The avatar's screenshot warning dot (MSGR-33.6-ANDROID), present only when the peer's flag is true. */
    const val SCREENSHOT_DOT = "contact-profile-screenshot-dot"
    const val TITLE = "contact-profile-title"
    const val VERIFIED_CHECK = "contact-profile-verified-check"
    const val MESSAGE = "contact-profile-message"
    const val VOICE = "contact-profile-voice"
    const val VIDEO = "contact-profile-video"
    const val PROFILE_NAME = "contact-profile-profile-name"
    const val USERNAME = "contact-profile-username"
    const val BLOCK_CONFIRM = "contact-profile-block-confirm"
    const val BLOCK_CANCEL = "contact-profile-block-cancel"
    const val NOTICE = "contact-profile-notice"

    /** MSGR-11.90-ANDROID: the spinner while msgr.db's row loads, the failed-load message and its "Try again". */
    const val LOADING = "contact-profile-loading"
    const val LOAD_FAILED = "contact-profile-load-failed"
    const val RETRY = "contact-profile-retry"

    /** MSGR-18.4-ANDROID: the Nickname row, the line under the title, and the nickname sheet's nodes. */
    const val NICKNAME = "contact-profile-nickname"
    const val NICKNAME_SUBTITLE = "contact-profile-nickname-subtitle"
    const val NICKNAME_SHEET = "contact-profile-nickname-sheet"
    const val NICKNAME_FIELD = "contact-profile-nickname-field"
    const val NICKNAME_COUNTER = "contact-profile-nickname-counter"
    const val NICKNAME_PREVIEW = "contact-profile-nickname-preview"
    const val NICKNAME_SAVE = "contact-profile-nickname-save"
    const val NICKNAME_CANCEL = "contact-profile-nickname-cancel"
    const val NICKNAME_REMOVE = "contact-profile-nickname-remove"
}
