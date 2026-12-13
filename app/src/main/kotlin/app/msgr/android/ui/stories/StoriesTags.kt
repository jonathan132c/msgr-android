package app.msgr.android.ui.stories

/** Test tags of the Stories tab (MSGR-23.2-ANDROID). */
object StoriesTags {
    const val ROOT = "stories.root"
    const val NEW_TEXT = "stories.new_text"
    const val NEW_PHOTO = "stories.new_photo"
    const val MY_STORY = "stories.my_story"

    /** The My story avatar while an own story is active (MSGR-23.18-ANDROID): preview, ring and its own tap target. */
    const val MY_STORY_IMAGE = "stories.my_story.image"

    /** The plus badge on the My story avatar while no own story is active (MSGR-23.18-ANDROID). */
    const val MY_STORY_PLUS = "stories.my_story.plus"
    const val SECTION_NEW = "stories.section.new"
    const val SECTION_VIEWED = "stories.section.viewed"
    const val EMPTY = "stories.empty"
    const val FOOTER = "stories.footer"
    const val FAILED = "stories.failed"
    const val RETRY = "stories.retry"

    /** The row of story owner [key] (a person's aci or a group's id). */
    fun row(key: String): String = "stories.row.$key"

    /** A person row's screenshot warning dot (MSGR-33.6-ANDROID), by the row key (the person's aci). */
    fun screenshotDot(key: String): String = "stories.screenshotDot.$key"
}
