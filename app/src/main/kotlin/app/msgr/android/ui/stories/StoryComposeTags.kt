package app.msgr.android.ui.stories

/** Test tags of the New story screen (MSGR-23.8-ANDROID) and its custom-list picker. */
object StoryComposeTags {
    const val SCREEN = "story-compose"
    const val CANCEL = "story-compose-cancel"
    const val CANVAS = "story-compose-canvas"
    const val TEXT_FIELD = "story-compose-text"
    const val CAPTION_FIELD = "story-compose-caption"
    const val FONT_BUTTON = "story-compose-font"
    const val LINK_BUTTON = "story-compose-link-button"
    const val LINK_CHIP = "story-compose-link-chip"
    const val LINK_FIELD = "story-compose-link-field"
    const val PICK_MEDIA = "story-compose-pick-media"
    const val VIDEO_TOO_LONG = "story-compose-video-too-long"
    const val VIDEO_PREVIEW = "story-compose-video-preview"
    const val SWATCHES = "story-compose-swatches"
    const val SEND_TO = "story-compose-send-to"
    const val NEW_LIST = "story-compose-new-list"
    const val POST = "story-compose-post"
    const val POST_FAILED = "story-compose-post-failed"
    const val DISCARD_DIALOG = "story-compose-discard-dialog"

    const val LIST_PICKER = "story-list-picker"
    const val LIST_NAME = "story-list-name"
    const val LIST_SAVE = "story-list-save"
    const val LIST_BACK = "story-list-back"

    fun tab(name: String) = "story-compose-tab-$name"

    fun swatch(name: String) = "story-compose-swatch-$name"

    fun audience(key: String) = "story-compose-audience-$key"
}
