package app.msgr.android.ui.camera

/** Test tags of the camera and its review placeholder (MSGR-31.3-ANDROID); controls are found by their descriptions. */
object CameraTags {
    const val SCREEN = "camera"
    const val VIEWFINDER = "camera.viewfinder"
    const val CONTROL_AREA = "camera.controls"
    const val GRID = "camera.grid"
    const val FOCUS = "camera.focus"
    const val STATUS = "camera.status"
    const val SCREEN_FLASH = "camera.screenFlash"
    const val RATIONALE = "camera.rationale"
    const val DENIED = "camera.denied"
    const val OPEN_SETTINGS = "camera.openSettings"
    const val UNAVAILABLE = "camera.unavailable"
    const val CAPTURE_FAILED = "camera.captureFailed"
    const val REVIEW = "camera.review"
    const val REVIEW_IMAGE = "camera.review.image"
    const val REVIEW_FAILED = "camera.review.failed"

    // MSGR-31.5-ANDROID: video.
    const val SHUTTER = "camera.shutter"
    const val RECORDING_DOT = "camera.recording.dot"
    const val RECORDING_TIMER = "camera.recording.timer"
    const val RECORDING_NO_SOUND = "camera.recording.noSound"
    const val HINT = "camera.hint"
    const val RECORD_FAILED = "camera.recordFailed"
    const val REVIEW_VIDEO = "camera.review.video"
    const val REVIEW_LOADING = "camera.review.loading"

    // MSGR-31.19-ANDROID: review and send.
    const val REVIEW_CAPTURE = "camera.review.capture"
    const val RETAKE = "camera.review.retake"
    const val EDIT_TOOLBAR = "camera.review.edit"
    const val MESSAGE_FIELD = "camera.review.message"

    /** MSGR-31.20-ANDROID: the options row's View once toggle. */
    const val VIEW_ONCE = "camera.review.viewOnce"
    const val HD = "camera.review.hd"
    const val SEND_SHEET = "camera.send.sheet"
    const val SEND_TITLE = "camera.send.title"
    const val SEND_NOTE = "camera.send.note"
    const val SEND_SEARCH = "camera.send.search"

    /** The sheet's scrolling recipient list. */
    const val SEND_LIST = "camera.send.list"
    const val SEND_BUTTON = "camera.send.button"
    const val SEND_PROGRESS = "camera.send.progress"
    const val SEND_ERROR = "camera.send.error"
    const val SEND_LOADING = "camera.send.loading"
    const val SEND_LOAD_FAILED = "camera.send.loadFailed"
    const val SEND_LOAD_RETRY = "camera.send.loadRetry"
    const val DISCARD_DIALOG = "camera.discard"

    /** A recipient row of the Send to sheet, by its [app.msgr.core.camera.SendTarget] key. */
    fun sendRow(key: String) = "camera.send.row.$key"

    // MSGR-31.13-ANDROID: the QR chip and the screens its tap opens over the camera.
    const val QR_CHIP = "camera.qr.chip"
    const val QR_COPY = "camera.qr.copy"
    const val QR_BACK = "camera.qr.back"
    const val QR_GROUP = "camera.qr.group"
    const val QR_GROUP_NAME = "$QR_GROUP.title"
    const val QR_GROUP_JOIN = "camera.qr.group.join"
    const val QR_GROUP_MESSAGE = "camera.qr.group.message"
    const val QR_SAFETY = "camera.qr.safety"
    const val QR_SAFETY_RESULT = "camera.qr.safety.result"
    const val QR_NOTICE = "camera.qr.notice"
}
