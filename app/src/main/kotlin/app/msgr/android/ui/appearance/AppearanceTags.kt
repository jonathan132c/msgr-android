package app.msgr.android.ui.appearance

import app.msgr.android.ui.theme.Appearance
import java.util.Locale

/** Test tags of the Appearance screen and its Settings row (MSGR-25.2-ANDROID). */
object AppearanceTags {
    const val ROOT = "appearance.root"
    const val BACK = "appearance.back"
    const val OPTIONS = "appearance.options"

    /** The Settings tab's "Appearance" row. */
    const val SETTINGS_APPEARANCE_ROW = "settings.row.appearance"

    /** One radio row: appearance.row.system / appearance.row.light / appearance.row.dark. */
    fun option(appearance: Appearance): String = "appearance.row.${appearance.name.lowercase(Locale.ROOT)}"
}
