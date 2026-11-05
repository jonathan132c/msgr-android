package app.msgr.android.ui.safety

/** Test tags for the "Verify safety number" screen's nodes that have no unique visible text (MSGR-2.6-ANDROID). */
object SafetyNumberTags {
    const val ROOT = "safety.root"
    const val BACK = "safety.back"

    /**
     * "Compare this with <name>'s screen, …", shown only once there is a number to compare (MSGR-11.23-ANDROID; the
     * displayed name since MSGR-18.4-ANDROID).
     */
    const val INTRO = "safety.intro"

    /** MSGR-18.4-ANDROID: "<nickname> is your nickname for <profile name>.", only while a nickname is set. */
    const val NICKNAME_NOTE = "safety.nicknameNote"

    /** MSGR-18.4-ANDROID: the Mark as verified footnote, "A check shows next to <name> in your chats." */
    const val VERIFIED_FOOTNOTE = "safety.verifiedFootnote"

    /** The spinner shown while the number is computed (MSGR-11.23-ANDROID). */
    const val LOADING = "safety.loading"

    /** The explanation shown when there is no key on record, so no number yet (MSGR-11.23-ANDROID). */
    const val UNAVAILABLE = "safety.unavailable"

    /** The 12 groups of 5 digits. */
    const val DIGITS = "safety.digits"

    /** The QR code tile of this device's scannable fingerprint. */
    const val QR = "safety.qr"

    /** "Scan" (opens the camera viewfinder). */
    const val SCAN = "safety.scan"

    /** The camera viewfinder, while scanning. */
    const val SCANNER = "safety.scanner"

    /** "Cancel" under the viewfinder, while scanning: back to the Scan button. */
    const val SCAN_CANCEL = "safety.scanCancel"

    /** The explanation shown when the camera permission was refused. */
    const val CAMERA_DENIED = "safety.cameraDenied"

    /** The error shown when the camera could not be started. */
    const val CAMERA_FAILED = "safety.cameraFailed"

    /** The scan result rows. */
    const val MATCH = "safety.match"
    const val MISMATCH = "safety.mismatch"

    /** The "Mark as verified" switch row. */
    const val VERIFIED_SWITCH = "safety.verified"

    /** One displayed group of 5 digits, by its position 0..11. */
    fun group(index: Int): String = "safety.group.$index"
}
