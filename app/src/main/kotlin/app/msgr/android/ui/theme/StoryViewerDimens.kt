package app.msgr.android.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

// The story viewer (MSGR-23.11-ANDROID — design/msgr/StoryViewer.dc.html, the "Story viewer" artboard). MsgrDimens.kt
// sits at the 800-line cap, so this block lives beside it as extension properties of the same MsgrDimens / MsgrColors /
// MsgrTypography objects (StoriesDimens.kt's pattern): this file is the only place the values live, ready to be swapped
// for design-system tokens. The viewer is ALWAYS dark (black canvas, white chrome) whatever the theme.
//
// The artboard's inline styles, verbatim where they set a value:
//   root: background:#000; color:#fff; Hanken Grotesk
//   stage: inset:0 0 96px 0; border-radius:0 0 24px 24px; overflow:hidden
//   bars: left:12px right:12px top:54px; gap:4px; each height:3px radius:2px; watched rgba(255,255,255,.95),
//         upcoming rgba(255,255,255,.3), current fill #fff (scaleX 0 -> 1 over 5s linear; reduced motion scaleX(.5))
//   header: left:12px right:8px top:68px; gap:10px; height:48px
//     avatar 36px radius:13px background:#2B3A1C color:#C8F169 600 14px
//     name 600 15px; subtitle 12px opacity:.75
//     buttons 44x44 (Pause, More options, Close); glyphs 20px / 22px
//   text: left:32px right:32px top:270px; centred; Bricolage 700 34px line-height:1.12 letter-spacing:-0.4px
//   caption: margin-top:18px; 14px opacity:.7
//   tap regions: top:120px; Previous width:33% left, Next width:67% right
//   reply bar band: the 96px below the stage (left/right 12px, bottom 30px) — the reply/react ticket's, inert here

/** The stage: 96 dp of black left below it for the reply bar, its bottom corners 24 dp. */
val MsgrDimens.storyViewerStageBottom: Dp get() = STAGE_BOTTOM
val MsgrDimens.storyViewerStageRadius: Dp get() = STAGE_RADIUS

/** The progress bars: 12 dp side margins, 54 dp from the top, 3 dp tall, 4 dp apart, radius 2 dp. */
val MsgrDimens.storyViewerBarMargin: Dp get() = BAR_MARGIN
val MsgrDimens.storyViewerBarTop: Dp get() = BAR_TOP
val MsgrDimens.storyViewerBarHeight: Dp get() = BAR_HEIGHT
val MsgrDimens.storyViewerBarGap: Dp get() = BAR_GAP
val MsgrDimens.storyViewerBarRadius: Dp get() = BAR_RADIUS

/** The header: 68 dp from the top, 12 dp start / 8 dp end, 48 dp tall, 10 dp gaps. */
val MsgrDimens.storyViewerHeaderTop: Dp get() = HEADER_TOP
val MsgrDimens.storyViewerHeaderStart: Dp get() = HEADER_START
val MsgrDimens.storyViewerHeaderEnd: Dp get() = HEADER_END
val MsgrDimens.storyViewerHeaderHeight: Dp get() = HEADER_HEIGHT
val MsgrDimens.storyViewerHeaderGap: Dp get() = HEADER_GAP

/** The 36 dp avatar at radius 13 dp. */
val MsgrDimens.storyViewerAvatarSize: Dp get() = AVATAR_SIZE
val MsgrDimens.storyViewerAvatarRadius: Dp get() = AVATAR_RADIUS

/** The 44 dp header buttons and their glyphs (20 dp; Close 22 dp). */
val MsgrDimens.storyViewerButtonSize: Dp get() = BUTTON_SIZE
val MsgrDimens.storyViewerGlyph: Dp get() = GLYPH
val MsgrDimens.storyViewerCloseGlyph: Dp get() = CLOSE_GLYPH

/** The text block: 32 dp side margins; the caption 18 dp below it. */
val MsgrDimens.storyViewerTextMargin: Dp get() = TEXT_MARGIN
val MsgrDimens.storyViewerCaptionGap: Dp get() = CAPTION_GAP

/** The tap regions start 120 dp from the top (below the header); the left third goes back. */
val MsgrDimens.storyViewerTapTop: Dp get() = TAP_TOP
const val STORY_VIEWER_PREVIOUS_FRACTION = 1f / 3f

/** A downward drag past this closes the viewer. */
val MsgrDimens.storyViewerSwipeClose: Dp get() = SWIPE_CLOSE

/** The link chip: 16 dp padding, radius 18 dp, 24 dp above the stage's bottom. */
val MsgrDimens.storyViewerChipPadding: Dp get() = CHIP_PADDING
val MsgrDimens.storyViewerChipRadius: Dp get() = CHIP_RADIUS
val MsgrDimens.storyViewerChipBottom: Dp get() = CHIP_BOTTOM

/** The canvas and chrome: black, white; bars 95 % / 30 % white; subtitle 75 %, caption 70 %. */
val MsgrColors.storyViewerCanvas: Color get() = CANVAS
val MsgrColors.storyViewerInk: Color get() = INK
val MsgrColors.storyViewerBarWatched: Color get() = BAR_WATCHED
val MsgrColors.storyViewerBarUpcoming: Color get() = BAR_UPCOMING
val MsgrColors.storyViewerChip: Color get() = CHIP
const val STORY_VIEWER_SUBTITLE_ALPHA = 0.75f
const val STORY_VIEWER_CAPTION_ALPHA = 0.7f

/** The stage behind a photo or video, and behind a story that failed: the artboard's darkest gradient stop. */
val MsgrColors.storyViewerStage: Color get() = STAGE

/** The avatar tile: tint-green with accent ink (the artboard's "MO"). */
val MsgrColors.storyViewerAvatarTint: Color get() = AVATAR_TINT
val MsgrColors.storyViewerAvatarInk: Color get() = AVATAR_INK

/** The header name: Hanken 600 15 sp; the subtitle Hanken 12 sp; the avatar's initials Hanken 600 14 sp. */
val MsgrTypography.storyViewerName: TextStyle get() = bodyStrong
val MsgrTypography.storyViewerSubtitle: TextStyle get() = meta
val MsgrTypography.storyViewerInitials: TextStyle get() = initials

/** The caption and the failure note: Hanken 14 sp. */
val MsgrTypography.storyViewerCaption: TextStyle get() = note

/** A text story in its font: display Bricolage 700, body Hanken 600, mono JetBrains Mono 500 — all 34 sp / 1.12. */
val MsgrTypography.storyViewerDisplay: TextStyle get() = display.merge(STORY_TEXT)
val MsgrTypography.storyViewerBody: TextStyle get() = bodyStrong.merge(STORY_TEXT)
val MsgrTypography.storyViewerMono: TextStyle get() = mono.merge(STORY_TEXT)

private val STORY_TEXT = TextStyle(fontSize = 34.sp, lineHeight = 1.12.em, letterSpacing = (-0.4).sp)

private val STAGE_BOTTOM = 96.dp
private val STAGE_RADIUS = 24.dp
private val BAR_MARGIN = 12.dp
private val BAR_TOP = 54.dp
private val BAR_HEIGHT = 3.dp
private val BAR_GAP = 4.dp
private val BAR_RADIUS = 2.dp
private val HEADER_TOP = 68.dp
private val HEADER_START = 12.dp
private val HEADER_END = 8.dp
private val HEADER_HEIGHT = 48.dp
private val HEADER_GAP = 10.dp
private val AVATAR_SIZE = 36.dp
private val AVATAR_RADIUS = 13.dp
private val BUTTON_SIZE = 44.dp
private val GLYPH = 20.dp
private val CLOSE_GLYPH = 22.dp
private val TEXT_MARGIN = 32.dp
private val CAPTION_GAP = 18.dp
private val TAP_TOP = 120.dp
private val SWIPE_CLOSE = 96.dp
private val CHIP_PADDING = 16.dp
private val CHIP_RADIUS = 18.dp
private val CHIP_BOTTOM = 24.dp
private val CANVAS = Color(0xFF000000)
private val INK = Color(0xFFFFFFFF)
private val BAR_WATCHED = Color(0xF2FFFFFF)
private val BAR_UPCOMING = Color(0x4DFFFFFF)
private val CHIP = Color(0x33FFFFFF)
private val STAGE = Color(0xFF0B1512)
private val AVATAR_TINT = Color(0xFF2B3A1C)
private val AVATAR_INK = Color(0xFFC8F169)
