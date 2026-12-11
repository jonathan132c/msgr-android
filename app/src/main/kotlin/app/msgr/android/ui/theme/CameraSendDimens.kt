package app.msgr.android.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * CameraSend.dc.html's inline values (MSGR-31.19-ANDROID, "Camera: review and send"), the ONE place the review and
 * send screen's look is set so it can move to design-system tokens later. Two halves, as on the artboard: the capture
 * side (the area above the sheet, the top row and the options row) is ALWAYS dark like the camera (`.cam`), so those
 * colours are fixed values like [CameraDimens]; the Send to sheet reads the theme (`var(--bg)`, `var(--text)`, ...),
 * so its colours are [MsgrColors] tokens. Kept apart from MsgrDimens.kt, which is at the file-size cap.
 */
internal object CameraSendDimens {
    // Capture area: `inset:0 0 330px 0; border-radius:0 0 24px 24px`.
    val sheetHeight = 330.dp
    val captureBottomRadius = 24.dp

    // Top row: `left:12px;right:12px;top:54px;gap:8px`. Retake 44px, radius 15, rgba(0,0,0,.42), a 22px chevron;
    // the edit toolbar: `gap:6px`, tools 44px, radius 15 (MSGR-31.9-ANDROID fills it).
    val topRowSide = CameraDimens.topRowSide
    val topRowTop = CameraDimens.topRowTop
    val topRowGap = 8.dp
    val retakeSize = 44.dp
    val retakeRadius = 15.dp
    val retakeGlyph = 22.dp
    val toolGap = 6.dp
    val toolSize = 44.dp
    val toolRadius = 15.dp

    // Options row: `left:12px;right:12px;bottom:342px;gap:8px` (12px above the sheet); the message field is
    // `height:44px;border-radius:22px;background:rgba(0,0,0,.45);padding:0 16px;font-size:15px;`
    // `color:rgba(255,255,255,.7)`.
    val optionsSide = 12.dp
    val optionsAboveSheet = 12.dp
    val optionsGap = 8.dp
    val fieldHeight = 44.dp
    val fieldRadius = 22.dp
    val fieldPadding = 16.dp
    val fieldBackground = Color.Black.copy(alpha = 0.45f)
    val fieldInk = Color.White
    val fieldHint = Color.White.copy(alpha = 0.7f)
    val fieldStyle = MsgrTypography.body.copy(fontSize = 15.sp)

    // View once toggle (MSGR-31.20-ANDROID; L54 + `onPill` L82): `width:44px;height:44px;border-radius:22px;`
    // `font:700 14px 'JetBrains Mono'`, label "1"; on `rgba(255,255,255,.95)` with `#0F1315` ink, off
    // `rgba(0,0,0,.42)` with white ink (the bundled mono has weight 500 only, so Bold is synthesized).
    val viewOnceSize = 44.dp
    val viewOnceRadius = 22.dp
    val toggleOn = CameraDimens.pillSelected
    val toggleOnInk = CameraDimens.pillSelectedInk
    val toggleOff = CameraDimens.chip
    val toggleOffInk = CameraDimens.ink
    val viewOnceStyle = MsgrTypography.mono.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold)

    // HD toggle (MSGR-31.7-ANDROID; L55 + `onPill`): `height:44px;padding:0 12px;border-radius:22px;`
    // `font:700 12px 'Hanken Grotesk'`, label "HD", the same on/off colours as View once. The artboard's width is its
    // content (about 41dp); [hdMinWidth] holds it to the 44dp touch target. The bundled Hanken stops at 600, so the
    // artboard's 700 is synthesized.
    val hdHeight = 44.dp
    val hdPadding = 12.dp
    val hdRadius = 22.dp
    val hdMinWidth = 44.dp
    val hdStyle = MsgrTypography.body.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold)

    // Sheet: `height:330px;padding:14px 16px 30px 16px;background:var(--bg);color:var(--text);`
    // `border-radius:26px 26px 0 0`.
    val sheetTop = 14.dp
    val sheetSide = 16.dp
    val sheetBottom = 30.dp
    val sheetRadius = 26.dp
    val titleStyle = MsgrTypography.title.copy(fontSize = 20.sp)
    val noteStyle = MsgrTypography.meta.copy(fontSize = 12.sp)

    // Search: `margin-top:10px;height:40px;border-radius:13px;background:var(--surface);gap:8px;padding:0 12px;
    // font-size:14px`, a 16px icon.
    val searchTop = 10.dp
    val searchHeight = 40.dp
    val searchRadius = 13.dp
    val searchPadding = 12.dp
    val searchGap = 8.dp
    val searchIcon = 16.dp
    val searchStyle = MsgrTypography.body.copy(fontSize = 14.sp)

    // List: `margin-top:6px`; a row `gap:12px;height:52px;padding:0 4px`; avatar 38px radius 13, initials 600 13px;
    // name 600 15px; subtitle 12px muted. A disabled row is 45 % opaque (View once, MSGR-31.20-ANDROID).
    val listTop = 6.dp
    val rowHeight = 52.dp
    val rowGap = 12.dp
    val rowPadding = 4.dp
    val avatarSize = 38.dp
    val avatarRadius = 13.dp
    val initialsStyle = MsgrTypography.initials.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    val nameStyle: TextStyle = MsgrTypography.bodyStrong.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    val subtitleStyle = MsgrTypography.meta.copy(fontSize = 12.sp)
    const val DISABLED_ALPHA = 0.45f

    // Checkbox: `22px;border-radius:11px;border:2px solid var(--line-strong)` (none once checked); checked fill is the
    // accent fade, with a 12px tick in onAccent at stroke 3.4 (of a 24px box).
    val checkSize = 22.dp
    val checkRadius = 11.dp
    val checkRing = 2.dp
    val checkTick = 12.dp
    const val TICK_STROKE_OF_24 = 3.4f
    const val TICK_BOX = 24f

    // Send: `height:50px;border-radius:17px;font-weight:600;font-size:16px;gap:8px`, an 18px arrow at stroke 2.2.
    val sendHeight = 50.dp
    val sendRadius = 17.dp
    val sendGap = 8.dp
    val sendArrow = 18.dp
    val sendStyle = MsgrTypography.bodyStrong.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    const val ARROW_STROKE_OF_24 = 2.2f

    /** The sheet's error line above Send, and the progress ring on Send while it works (not on the artboard). */
    val progress = 20.dp
    val progressStroke = 2.dp

    /** A drag down on the capture area asks "Discard ...?" past this distance (the artboard has no Close button). */
    val dismissDrag = 72.dp
}
