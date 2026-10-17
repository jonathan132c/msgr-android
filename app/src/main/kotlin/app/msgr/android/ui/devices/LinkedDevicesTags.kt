package app.msgr.android.ui.devices

/** Test tags of the Linked devices screen, its unlink dialog, the link scanner and its confirm screen (MSGR-7.2). */
object LinkedDevicesTags {
    const val ROOT = "devices.root"
    const val BACK = "devices.back"
    const val TITLE = "devices.title"
    const val NOTICE = "devices.notice"
    const val LINK = "devices.link"
    const val UNLINK_CONFIRM = "devices.unlink.confirm"
    const val UNLINK_CANCEL = "devices.unlink.cancel"

    // MSGR-11.31: the list's loading and failed-to-load states, and why "Link a device" is disabled.
    const val LOADING = "devices.loading"
    const val LOAD_FAILED = "devices.load.failed"
    const val RETRY = "devices.retry"
    const val LINK_REASON = "devices.link.reason"

    /** Device [id]'s row. */
    fun row(id: Int): String = "devices.row.$id"

    /** Device [id]'s Unlink action (absent on the primary row). */
    fun unlink(id: Int): String = "devices.unlink.$id"

    const val SCAN_ROOT = "link.scan.root"
    const val SCAN_BACK = "link.scan.back"
    const val SCANNER = "link.scanner"
    const val SCAN_INVALID = "link.scan.invalid"
    const val SCAN_NOTICE = "link.scan.notice"
    const val CAMERA_DENIED = "link.camera.denied"
    const val CAMERA_FAILED = "link.camera.failed"

    // MSGR-11.31: the ways out of a refused or unavailable camera.
    const val CAMERA_ALLOW = "link.camera.allow"
    const val CAMERA_SETTINGS = "link.camera.settings"
    const val CAMERA_RETRY = "link.camera.retry"
    const val CONFIRM_ROOT = "link.confirm.root"
    const val DEVICE_NAME = "link.confirm.name"
    const val CONFIRM = "link.confirm"
    const val CANCEL = "link.cancel"
    const val CONFIRM_NOTICE = "link.confirm.notice"
}
