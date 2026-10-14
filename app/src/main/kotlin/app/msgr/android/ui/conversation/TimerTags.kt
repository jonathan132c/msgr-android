package app.msgr.android.ui.conversation

/** Test tags for the Timer screen's nodes that have no unique visible text (MSGR-5.2-ANDROID). */
object TimerTags {
    const val ROOT = "timer.root"
    const val BACK = "timer.back"

    /** The single-select option card (a radio group). */
    const val OPTIONS = "timer.options"

    /** The "Custom time" row, which opens the number + unit picker. */
    const val CUSTOM = "timer.option.custom"

    /** The explanation card (For you / For them / Backups). */
    const val NOTES = "timer.notes"

    /** The custom-time picker's number field, its unit rows and its "Set" button. */
    const val CUSTOM_AMOUNT = "timer.custom.amount"
    const val CUSTOM_SET = "timer.custom.set"

    /** The number field's out-of-range message, shown as its supporting text (MSGR-11.26-ANDROID). */
    const val CUSTOM_ERROR = "timer.custom.error"

    /** The preset row of a timer of [seconds] (0 = Off). */
    fun option(seconds: Int): String = "timer.option.$seconds"

    /** The custom-time picker's row for a unit, by its name ("Days"). */
    fun unit(name: String): String = "timer.custom.unit.$name"
}
