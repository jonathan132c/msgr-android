package app.msgr.android.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Camera.dc.html's inline values (MSGR-31.3-ANDROID), the ONE place the camera's look is set so it can move to
 * design-system tokens later. The camera chrome is ALWAYS dark (`.cam{background:#000;color:#fff}`) in both themes, so
 * every colour here is a fixed value, never a MsgrColors token (the LightModeFormerlyDarkSurfacesTest precedent for
 * deliberately fixed surfaces). Kept apart from MsgrDimens.kt, which is at the file-size cap.
 */
internal object CameraDimens {
    // `.cam{background:#000;color:#fff}`; `.cam .chip{background:rgba(0,0,0,.42)}`.
    val background = Color.Black
    val ink = Color.White
    val chip = Color.Black.copy(alpha = 0.42f)
    val chipRadius = 15.dp

    // `.scene{position:absolute;inset:0 0 188px 0;border-radius:0 0 28px 28px}`.
    val controlArea = 188.dp
    val viewfinderBottomRadius = 28.dp

    // The grid: `linear-gradient(rgba(255,255,255,.18) 1px, transparent 1px)` at thirds.
    val gridLine = Color.White.copy(alpha = 0.18f)
    val gridStroke = 1.dp

    // Top row: `left:12px;right:12px;top:54px;gap:8px`; Close and Grid 44px, Flash 44px high, `padding:0 14px 0 11px`.
    val topRowSide = 12.dp
    val topRowTop = 54.dp
    val topRowGap = 8.dp
    val topButton = 44.dp
    val flashStart = 11.dp
    val flashEnd = 14.dp
    val flashGap = 6.dp
    val flashWordMinWidth = 26.dp
    val closeGlyph = 22.dp
    val topGlyph = 20.dp

    // Status chip: `top:110px;height:30px;padding:0 12px;border-radius:15px;gap:7px;font-size:12px;font-weight:600`.
    val statusTop = 110.dp
    val statusHeight = 30.dp

    /** Above and below the text once a large font wraps it past the 30dp line (not on the artboard). */
    val statusVertical = 4.dp
    val statusSide = 12.dp
    val statusGap = 7.dp
    val statusGlyph = 13.dp
    val statusStyle = MsgrTypography.bodyStrong.copy(fontSize = 12.sp)

    // Zoom pills: `bottom:206px;padding:4px;border-radius:20px;gap:4px`; each `min-width:36px;height:32px;
    // padding:0 8px;border-radius:16px;font:600 12px`. The touch box around each pill is 44dp (AC9), so the chip is
    // 44dp high around the 32dp pills instead of the artboard's 40. The artboard's 206px bottom lives on only through
    // zoomChipBottom, and a pill's 16px radius is its height / 2, so neither is a token of its own (MSGR-11.221).

    /** The 44dp-high chip's bottom, so its centre stays where the artboard's 40dp chip's is: 206 - (44 - 40) / 2. */
    val zoomChipBottom = 204.dp
    val zoomPadding = 4.dp
    val zoomRadius = 20.dp
    val zoomGap = 4.dp
    val zoomPillMinWidth = 36.dp
    val zoomPillHeight = 32.dp
    val zoomPillSide = 8.dp
    val zoomStyle = MsgrTypography.bodyStrong.copy(fontSize = 12.sp)

    // A selected zoom or mode pill: `bg rgba(255,255,255,.95); ink #0F1315`, else transparent with white ink.
    val pillSelected = Color.White.copy(alpha = 0.95f)
    val pillSelectedInk = Color(0xFF0F1315)

    // Mode switch: `margin-top:14px;gap:6px`; each `height:32px;padding:0 14px;border-radius:16px;font:600 13px;
    // letter-spacing:.4px;text-transform:uppercase`.
    val modeTop = 14.dp
    val modeGap = 6.dp
    val modePillHeight = 32.dp
    val modePillSide = 14.dp
    val modeStyle = MsgrTypography.bodyStrong.copy(fontSize = 13.sp, letterSpacing = 0.4.sp)

    // The capture row: `padding:0 28px;margin-top:16px;justify-content:space-between`.
    val captureRowTop = 16.dp
    val captureRowSide = 28.dp

    // Picker: `52px;border:2px solid rgba(255,255,255,.7);border-radius:16px;background:linear-gradient(135deg,#6b7a73,
    // #2e3a3f)`.
    val picker = 52.dp
    val pickerRadius = 16.dp
    val pickerBorder = 2.dp
    val pickerBorderColor = Color.White.copy(alpha = 0.7f)
    val pickerFadeStart = Color(0xFF6B7A73)
    val pickerFadeEnd = Color(0xFF2E3A3F)

    // Shutter: `84px;border-radius:42px;border:4px solid #fff`, the inner `66px` white disc (Photo). Pressed, the disc
    // shrinks to [shutterPressedFill] over `.2s cubic-bezier(.2,.9,.3,1.25)` — none with Remove animations on.
    val shutter = 84.dp
    val shutterRing = 4.dp
    val shutterFill = 66.dp
    val shutterPressedFill = 58.dp
    const val SHUTTER_ANIMATION_MS = 200

    // Flip: `52px;border-radius:26px` on the chip; its glyph 24px.
    val flip = 52.dp
    val flipGlyph = 24.dp

    // Hint: `margin:14px 0 0;font-size:12px;color:rgba(255,255,255,.62)`.
    val hintTop = 14.dp
    val hintInk = Color.White.copy(alpha = 0.62f)
    val hintStyle = MsgrTypography.body.copy(fontSize = 12.sp)

    // Focus square: `78px;border:1.5px solid rgba(255,255,255,.85);border-radius:18px`.
    val focusSquare = 78.dp
    val focusBorder = 1.5.dp
    val focusRadius = 18.dp
    val focusInk = Color.White.copy(alpha = 0.85f)

    /** The front lens's screen flash: the whole screen white while the photo is taken. */
    val screenFlash = Color.White

    /** How far down a drag on the viewfinder must travel before it dismisses the camera. */
    val dismissDrag = 120.dp

    // Tablet (the ticket's landscape sheet): a large centred sheet, the 188dp control area moved to the end edge.
    val tabletMinWidth = 600.dp
    val sheetMargin = 32.dp
    val sheetRadius = 28.dp

    // Review placeholder (until MSGR-31.7): the capture over black, Back and Close in the top row's chips.
    val reviewButton = 44.dp

    // Recording (MSGR-31.5-ANDROID). Video mode's shutter fill is the warn fade, `--warn-fade: linear-gradient(135deg,
    // var(--warn-1) 0%, var(--warn-2) 100%)` with warn-1 #DE2D35 and warn-2 #B01820 (the same in both themes, so fixed
    // here like every camera colour). Idle `innerSize:66;innerRadius:33`, recording `innerSize:30;innerRadius:8`.
    val warn1 = Color(0xFFDE2D35)
    val warn2 = Color(0xFFB01820)
    val shutterRecording = 30.dp
    val shutterRecordingRadius = 8.dp

    // Status chip while recording: `.recdot{width:8px;height:8px;border-radius:4px;background:var(--warn-1)}` and the
    // timer `font-family:'JetBrains Mono';font-size:13px` (weight 500, the one bundled JetBrains Mono).
    val recordingDot = 8.dp
    val recordingTimerStyle = MsgrTypography.mono.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium)

    // `@keyframes rec{0%,100%{opacity:1}50%{opacity:.35}}`, `.recdot{animation:rec 1.2s ease-in-out infinite}`; none
    // under prefers-reduced-motion (Remove animations): the dot stays at full opacity.
    const val RECORDING_PULSE_MS = 1_200
    const val RECORDING_DOT_DIM = 0.35f

    /** Dragging up this far while holding the shutter in Photo mode doubles the zoom (not on the artboard). */
    val holdZoomDoubling = 120.dp

    /** The review's still loading arc with Remove animations on (MSGR-11.221; not on the artboard). */
    const val REVIEW_LOADING_STILL_ARC = 0.25f

    // MSGR-31.13-ANDROID QR chip. Camera.dc.html does not draw it, so the ticket's written values are the spec: the
    // camera's translucent dark chip ([chip], radius [chipRadius]), 44dp tall, white 13sp weight-600 text, centred
    // above the zoom pills. Its gap above the pills' 44dp chip and its side padding are not given; the top row's 8dp
    // gap and the Flash chip's 14dp end padding are reused.
    val qrChipHeight = 44.dp
    val qrChipStyle = MsgrTypography.bodyStrong.copy(fontSize = 13.sp)
    val qrChipSide = 14.dp
    val qrChipGap = 8.dp

    /** How far the QR chip sits above the zoom pills' bottom: their 44dp chip ([zoomChipBottom]'s) plus [qrChipGap]. */
    val qrChipAbovePills = 44.dp + qrChipGap

    /** The side margin the chip keeps from the viewfinder's edges, so long text is cut, never drawn edge to edge. */
    val qrChipMargin = 16.dp

    /** The chip's Copy button for any other code: the zoom pill's selected fill and ink, so it reads as a button. */
    val qrCopyHeight = 32.dp
    val qrCopySide = 12.dp
    val qrCopyRadius = 16.dp
}
