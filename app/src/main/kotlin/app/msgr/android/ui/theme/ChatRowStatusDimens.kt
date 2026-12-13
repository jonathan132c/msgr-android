package app.msgr.android.ui.theme

import androidx.compose.ui.unit.dp

/**
 * The chat list's delivery mark before a row's preview (MSGR-31.19-ANDROID): a single tick while the newest message is
 * still sending, a filled warn disc with a bar when it could not be sent. No artboard draws it (Main.dc.html has no
 * sending state), so these are the minimum a reviewer can judge and the ONE place to change them; colours come from the
 * theme (muted for the tick, warn for the failure). Kept out of MsgrDimens.kt, which is at the file-size cap.
 */
internal object ChatRowStatusDimens {
    /** The mark's square; the tick and the disc are drawn inside it. */
    val size = 14.dp

    /** The tick's stroke. */
    val tickStroke = 1.8.dp

    /** The failure disc's exclamation bar, as a fraction of [size]. */
    const val BAR_WIDTH_FRACTION = 0.14f
    const val BAR_TOP_FRACTION = 0.24f
    const val BAR_BOTTOM_FRACTION = 0.58f
    const val DOT_TOP_FRACTION = 0.70f
}
