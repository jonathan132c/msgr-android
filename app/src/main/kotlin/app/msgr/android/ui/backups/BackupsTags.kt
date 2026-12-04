package app.msgr.android.ui.backups

/** Test tags of the Backups screen (MSGR-9.2-ANDROID) and the restore screen. */
object BackupsTags {
    const val ROOT = "backups.root"
    const val BACK = "backups.back"
    const val KEY_CARD = "backups.key_card"
    const val KEY_GROUP = "backups.key_group"
    const val COPY = "backups.copy"
    const val PASSWORD_MANAGER = "backups.password_manager"
    const val PRINT = "backups.print"
    const val TIER_FREE = "backups.tier.free"
    const val TIER_PAID = "backups.tier.paid"
    const val ACKNOWLEDGE = "backups.acknowledge"

    /** MSGR-11.217-ANDROID: the acknowledgement's checkbox square alone, so its pixels are read without the label. */
    const val ACKNOWLEDGE_BOX = "backups.acknowledge.box"
    const val CONTINUE = "backups.continue"
    const val TURN_ON = "backups.turn_on"
    const val TURN_OFF = "backups.turn_off"
    const val NOTICE = "backups.notice"

    /** MSGR-11.30-ANDROID: the settings-loading spinner, the could-not-open message, and its "Try again". */
    const val LOADING = "backups.loading"
    const val ERROR = "backups.error"
    const val RETRY = "backups.retry"
    const val TIERS = "backups.tiers"

    const val RESTORE_START = "restore.start"
    const val RESTORE_SKIP = "restore.skip"
    const val RESTORE_FIELD = "restore.field"
    const val RESTORE_SUBMIT = "restore.submit"
    const val RESTORE_NOTICE = "restore.notice"
}
