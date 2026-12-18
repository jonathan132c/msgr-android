package app.msgr.android.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.msgr.core.camera.PenColour
import app.msgr.core.camera.PenWidth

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

    // Edit tools (MSGR-31.22-ANDROID; L47-L48 + `onPill` L82-L83, L88): the toolbar's chips are
    // `width:44px;height:44px;border-radius:15px` (toolSize / toolRadius above), the glyphs "⌗" Crop and rotate and
    // "✎" Draw in `font:700 15px 'Bricolage Grotesque'` (synthesized bold); on / off use the toggle fills above.
    val toolStyle = MsgrTypography.title.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold)

    // Not drawn on the artboard, derived from the ticket (the panels, the frame and the pen): every target is at least
    // 44dp on the camera chip; the pen's colours are the artboard's ALWAYS-DARK values for the palette names (white,
    // --ink-blue #9BD3F5, --ink-purple #D8B4F5, --warn-1 #DE2D35, --tint-green #2B3A1C). MSGR-11.259: ink-blue and
    // ink-purple are read from the Stories tokens' dark values (the camera is always dark), so they cannot drift.
    val editPanelSize = 44.dp
    val editPanelRadius = 15.dp
    val editPanelGap = 6.dp
    val editPanelSide = 12.dp
    val editPanelRowGap = 8.dp

    /** Where the panels sit above the capture area's bottom edge: clear of the 44dp options row and its 12dp inset. */
    val editPanelBottom = optionsAboveSheet + fieldHeight + 8.dp
    val editRatioStyle = MsgrTypography.body.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    val swatchSize = 26.dp
    val swatchGap = 10.dp
    val swatchRing = 2.dp
    val swatchOutlineWidth = 1.dp

    /** A swatch's rim while unselected: the dark tint-green would otherwise vanish on a dark photo. */
    val swatchOutline = Color.White.copy(alpha = 0.45f)
    val penWhite = Color(0xFFFFFFFF)
    val penInkBlue = DarkPalette.storiesInkBlue
    val penInkPurple = DarkPalette.storiesInkPurple
    val penWarn1 = CameraDimens.warn1

    // MSGR-11.259 declined: NOT the design system's tint-green. That token has been accentSoft since MSGR-27.11, and
    // DarkPalette.accentSoft is #262E32 since MSGR-27.14, a neutral blue-grey. The swatch is announced "Green"
    // (camera_edit_colour_green), so resolving it to that grey would be near invisible on a dark photo and mislabelled.
    // The conflict is raised against the design (the artboard's pen green and the token disagree), not fixed here.
    val penTintGreen = Color(0xFF2B3A1C)

    /** The width chips draw their line this thick (the stroke itself is a fraction of the photo's short edge). */
    val penLineThin = 2.dp
    val penLineMedium = 4.dp
    val penLineThick = 7.dp
    val penLineLength = 22.dp

    /** A drawing finger must move this far from the stroke's last kept point to add another (thins long strokes). */
    val strokeMinStep = 2.dp

    /** The crop frame: a 2dp white line, 18dp handles (a 44dp touch slop), the outside dimmed to 55 % black. */
    val cropLine = 2.dp
    val cropLineColour = Color.White
    val cropHandle = 18.dp
    val cropHandleSlop = 44.dp
    const val CROP_MIN_FRACTION = 0.1f

    /** One accessibility "move edge" action shifts a Free crop edge by this fraction of the image (MSGR-11.259). */
    const val CROP_NUDGE_FRACTION = 0.05f
    val cropScrim = Color.Black.copy(alpha = 0.55f)

    // Add text (MSGR-31.23-ANDROID). The artboard draws only the "Aa" chip (toolStyle / toggle fills above); the text
    // item, its entry field and its limits are derived from the ticket: white ink in the display face (Bricolage 700,
    // the same family as MsgrTypography.display), a 44dp-high field in the panel's slot above the options row. The
    // item's own size is TextSizing's fraction of the photo's short edge, never a dp. MSGR-11.264: the entry field is
    // the message field's pill, so its height, radius, padding, ink and hint ARE those tokens (references, so the two
    // cannot drift apart); only textFieldStyle differs on purpose, the display face the item itself is drawn in.
    val textInk = fieldInk
    val textFieldHeight = fieldHeight
    val textFieldRadius = fieldRadius
    val textFieldPadding = fieldPadding
    val textHint = fieldHint
    val textFieldStyle = MsgrTypography.display.copy(fontSize = 20.sp, letterSpacing = 0.sp)

    /** A text item's accessibility node is padded to this per axis (MSGR-11.264); its glyphs stay as drawn. */
    val textItemMinTarget = MinTouchTarget

    /** A tap this close to an item's drawn box still selects it, so a thin line of text is not a pixel-hunt. */
    val textHitSlop = 12.dp

    /** The selected item's outline while the Text tool is on (preview only, never sent): the crop frame's line. */
    val textSelectedLine = cropLine
    val textSelectedColour = cropLineColour

    // Blur faces (MSGR-31.9-ANDROID). Artboard L42: the blurred area carries
    // `outline:1.5px dashed rgba(255,255,255,.7); outline-offset:4px` (its shape is a 120px circle there; here it is
    // the face's rectangle, see docs/evidence/msgr-31-9-android.md). The strength is :core's BlurRules.STRENGTH because
    // the flatten needs it too. The chip itself is an edit chip like the others (L83 `['blur','Blur faces','◐']`).
    val blurOutline = 1.5.dp
    val blurOutlineOffset = 4.dp
    val blurDash = 6.dp
    val blurGap = 4.dp
    val blurOutlineColour = Color.White.copy(alpha = 0.7f)

    /** A dragged area's live outline: the same dashed line while the finger is down. */
    val blurLiveColour = blurOutlineColour

    /** A blurred area's accessibility node is padded to this per axis, as a text item's (review round 1). */
    val blurAreaMinTarget = MinTouchTarget

    /** The line saying a detection failed (review round 1): the caption field's style on the camera's dark chip. */
    val blurFailedStyle = fieldStyle
    val blurFailedPadding = 12.dp

    /**
     * Below the top row's chips (review round 2): the review is edge to edge and the top row draws over the
     * 54-98dp band, so 12dp sat under the status bar and behind Retake and the tools.
     */
    val blurFailedTop = topRowTop + toolSize + 12.dp

    /** The line's inset from the screen edges, the top row's own side inset (review round 2). */
    val blurFailedSideMargin = topRowSide

    /** Stroke colour of [colour]; the one place a [PenColour] becomes a value. */
    fun pen(colour: PenColour): Color = when (colour) {
        PenColour.White -> penWhite
        PenColour.InkBlue -> penInkBlue
        PenColour.InkPurple -> penInkPurple
        PenColour.Warn1 -> penWarn1
        PenColour.TintGreen -> penTintGreen
    }

    /** The width chip's line for [width]. */
    fun penLine(width: PenWidth): Dp = when (width) {
        PenWidth.Thin -> penLineThin
        PenWidth.Medium -> penLineMedium
        PenWidth.Thick -> penLineThick
    }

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

    // Conversation mode (MSGR-31.21-ANDROID; NOT drawn on the artboard): the sheet's own section geometry with the
    // title, search and list taken away — its 14/16/30 padding and 26dp top corners around the 50dp Send. The panel
    // is as tall as that (94dp), so the capture area and the options row (12dp above it) sit lower by the difference.
    val directBarHeight = sheetTop + sendHeight + sheetBottom

    /** The sheet's error line above Send, and the progress ring on Send while it works (not on the artboard). */
    val progress = 20.dp
    val progressStroke = 2.dp

    /** A drag down on the capture area asks "Discard ...?" past this distance (the artboard has no Close button). */
    val dismissDrag = 72.dp
}
