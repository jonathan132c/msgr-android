package app.msgr.android.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// The Stories tab (MSGR-23.2-ANDROID — design/msgr/Stories.dc.html, the "Stories tab" artboard). MsgrDimens.kt sits at
// the 800-line cap, so this block lives beside it as extension properties of the same MsgrDimens / MsgrColors /
// MsgrTypography objects (ChatListTypingDimens.kt's pattern): callers read MsgrDimens.<name>, and this file is the only
// place the values live, ready to be swapped for design-system tokens.
//
// The artboard's inline styles, verbatim where they set a value:
//   header: display:flex; justify-content:space-between; padding:0 20px; height:48px
//   h1: Bricolage 700 32px, letter-spacing:-0.5px                       (MsgrTypography.display)
//   buttons: gap:4px; width:44px; height:44px; border-radius:14px; background:var(--surface); svg 22px stroke 1.8
//   My story card: gap:14px; margin:14px 12px 6px 12px; padding:10px 8px; border-radius:18px; background:var(--surface)
//     avatar 56px: ring inset:0 radius:20px border:2px dashed var(--line-strong);
//                  tile inset:5px radius:15px background:var(--tint-green) color:var(--accent) weight 600
//     badge: right:-4px bottom:-4px 24px radius:9px background:var(--accent) color:var(--on-accent)
//            border:3px solid var(--surface); plus glyph 12px stroke 3
//     text column gap:2px; title 600 16px; subtitle 13px var(--muted)
//   section h2: padding:14px 20px 6px 20px; 13px 600 letter-spacing:0.6px uppercase var(--muted)
//   row: gap:14px; height:72px; padding:0 20px (Viewed rows opacity:0.8)
//     New ring: inset:0 radius:20px border:2.5px solid var(--accent); Viewed ring: border:2px solid var(--line-strong)
//     name 600 16px; meta 13px var(--muted)
//   footer p: margin:12px 20px 0 20px; gap:8px; 13px var(--muted) line-height:1.45; lock svg 16px stroke var(--accent)
//   (the tab bar is the shell's; "No stories yet" under the card is the ticket's, drawn in the meta style, muted)

/** The header row: 48 dp tall, 20 dp side padding, the two buttons 4 dp apart. */
val MsgrDimens.storiesHeaderHeight: Dp get() = HEADER_HEIGHT
val MsgrDimens.storiesHorizontalPadding: Dp get() = HORIZONTAL_PADDING
val MsgrDimens.storiesButtonGap: Dp get() = BUTTON_GAP

/** The two compose buttons: 44 dp square on surface, radius 14 dp, a 22 dp glyph. */
val MsgrDimens.storiesButtonSize: Dp get() = BUTTON_SIZE
val MsgrDimens.storiesButtonRadius: Dp get() = BUTTON_RADIUS
val MsgrDimens.storiesButtonGlyph: Dp get() = BUTTON_GLYPH

/** The My story card: margin 14/12/6/12, padding 10 vertical 8 horizontal, radius 18 dp, 14 dp gap, 2 dp text gap. */
val MsgrDimens.storiesCardMarginTop: Dp get() = CARD_MARGIN_TOP
val MsgrDimens.storiesCardMarginHorizontal: Dp get() = CARD_MARGIN_HORIZONTAL
val MsgrDimens.storiesCardMarginBottom: Dp get() = CARD_MARGIN_BOTTOM
val MsgrDimens.storiesCardPaddingVertical: Dp get() = CARD_PADDING_VERTICAL
val MsgrDimens.storiesCardPaddingHorizontal: Dp get() = CARD_PADDING_HORIZONTAL
val MsgrDimens.storiesCardRadius: Dp get() = CARD_RADIUS
val MsgrDimens.storiesRowGap: Dp get() = ROW_GAP
val MsgrDimens.storiesTextGap: Dp get() = TEXT_GAP

/** Every avatar: 56 dp, its ring at radius 20 dp, the tile inset 5 dp at radius 15 dp. */
val MsgrDimens.storiesAvatarSize: Dp get() = AVATAR_SIZE
val MsgrDimens.storiesRingRadius: Dp get() = RING_RADIUS
val MsgrDimens.storiesTileInset: Dp get() = TILE_INSET
val MsgrDimens.storiesTileRadius: Dp get() = TILE_RADIUS

/** The rings: My story 2 dp dashed, a New row 2.5 dp, a Viewed row 2 dp (its row drawn at [STORIES_VIEWED_ALPHA]). */
val MsgrDimens.storiesMyRing: Dp get() = MY_RING
val MsgrDimens.storiesNewRing: Dp get() = NEW_RING
val MsgrDimens.storiesViewedRing: Dp get() = VIEWED_RING
const val STORIES_VIEWED_ALPHA = 0.8f

/** The dashed ring's dash and gap (CSS `dashed` at 2 dp draws dashes about three widths long). */
val MsgrDimens.storiesDash: Dp get() = DASH
val MsgrDimens.storiesDashGap: Dp get() = DASH_GAP

/**
 * The active own-story ring (MSGR-23.18-ANDROID): the same solid 2.5 dp accent as the artboard's New-row ring
 * ("border:2.5px solid var(--accent)"), drawn as a circle, with the preview inset by the tile's 5 dp, so it sits as a
 * 46 dp circle inside the 56 dp ring box. The ring stays flat accent (MSGR-27.11). It reads the New-row ring's token
 * (MSGR-11.248-ANDROID), so the two widths cannot drift apart.
 */
val MsgrDimens.storiesActiveRing: Dp get() = NEW_RING
val MsgrDimens.storiesActivePreviewInset: Dp get() = TILE_INSET

/** The plus badge: 24 dp, radius 9 dp, a 3 dp surface border, offset 4 dp out, a 12 dp glyph. */
val MsgrDimens.storiesBadgeSize: Dp get() = BADGE_SIZE
val MsgrDimens.storiesBadgeRadius: Dp get() = BADGE_RADIUS
val MsgrDimens.storiesBadgeBorder: Dp get() = BADGE_BORDER
val MsgrDimens.storiesBadgeOffset: Dp get() = BADGE_OFFSET
val MsgrDimens.storiesBadgeGlyph: Dp get() = BADGE_GLYPH

/** A section header's padding: 14 top, 20 sides, 6 bottom. */
val MsgrDimens.storiesSectionTop: Dp get() = SECTION_TOP
val MsgrDimens.storiesSectionBottom: Dp get() = SECTION_BOTTOM

/** A story row: 72 dp tall. */
val MsgrDimens.storiesRowHeight: Dp get() = ROW_HEIGHT

/** The footer: 12 dp above, 8 dp between the 16 dp lock and the text, the text at 1.45 line height. */
val MsgrDimens.storiesFooterTop: Dp get() = FOOTER_TOP
val MsgrDimens.storiesFooterGap: Dp get() = FOOTER_GAP
val MsgrDimens.storiesLockSize: Dp get() = LOCK_SIZE
const val STORIES_FOOTER_LINE_HEIGHT = 1.45f

/** --line-strong: the My story and Viewed rings, per palette variant. */
val MsgrPalette.storiesLineStrong: Color get() = if (isDark) LINE_STRONG else LIGHT_LINE_STRONG

/** The avatar tints and inks the artboard pairs (tint-green/accent, tint-orange/warn, tint-purple/ink-purple, ...). */
// The artboard's tint-green paired the old lime accent; since MSGR-27.11-ANDROID it is the accent's soft tint.
val MsgrPalette.storiesTintGreen: Color get() = accentSoft
val MsgrPalette.storiesTintOrange: Color get() = if (isDark) TINT_ORANGE else LIGHT_TINT_ORANGE
val MsgrPalette.storiesTintPurple: Color get() = if (isDark) TINT_PURPLE else LIGHT_TINT_PURPLE
val MsgrPalette.storiesInkPurple: Color get() = if (isDark) INK_PURPLE else LIGHT_INK_PURPLE
val MsgrPalette.storiesTintBlue: Color get() = if (isDark) TINT_BLUE else LIGHT_TINT_BLUE
val MsgrPalette.storiesInkBlue: Color get() = if (isDark) INK_BLUE else LIGHT_INK_BLUE
val MsgrPalette.storiesRaised: Color get() = if (isDark) RAISED else LIGHT_RAISED

/** The same tokens read from the active palette in composition. */
val MsgrColors.storiesLineStrong: Color
    @Composable @ReadOnlyComposable
    get() = current.storiesLineStrong
val MsgrColors.storiesTintGreen: Color
    @Composable @ReadOnlyComposable
    get() = current.storiesTintGreen

/** Row and card names: Hanken 600 16 sp (the chat row's title style). */
val MsgrTypography.storiesName: TextStyle get() = rowTitle

/** Meta lines, the subtitle, the footer and "No stories yet": Hanken 13 sp, muted. */
val MsgrTypography.storiesMeta: TextStyle get() = caption

/** Section headers: Hanken 600 13 sp, 0.6 sp tracking, drawn uppercase. */
val MsgrTypography.storiesSection: TextStyle get() = sectionHeader

private val HEADER_HEIGHT = 48.dp
private val HORIZONTAL_PADDING = 20.dp
private val BUTTON_GAP = 4.dp
private val BUTTON_SIZE = 44.dp
private val BUTTON_RADIUS = 14.dp
private val BUTTON_GLYPH = 22.dp
private val CARD_MARGIN_TOP = 14.dp
private val CARD_MARGIN_HORIZONTAL = 12.dp
private val CARD_MARGIN_BOTTOM = 6.dp
private val CARD_PADDING_VERTICAL = 10.dp
private val CARD_PADDING_HORIZONTAL = 8.dp
private val CARD_RADIUS = 18.dp
private val ROW_GAP = 14.dp
private val TEXT_GAP = 2.dp
private val AVATAR_SIZE = 56.dp
private val RING_RADIUS = 20.dp
private val TILE_INSET = 5.dp
private val TILE_RADIUS = 15.dp
private val MY_RING = 2.dp
private val NEW_RING = 2.5.dp
private val VIEWED_RING = 2.dp
private val DASH = 6.dp
private val DASH_GAP = 4.dp
private val BADGE_SIZE = 24.dp
private val BADGE_RADIUS = 9.dp
private val BADGE_BORDER = 3.dp
private val BADGE_OFFSET = 4.dp
private val BADGE_GLYPH = 12.dp
private val SECTION_TOP = 14.dp
private val SECTION_BOTTOM = 6.dp
private val ROW_HEIGHT = 72.dp
private val FOOTER_TOP = 12.dp
private val FOOTER_GAP = 8.dp
private val LOCK_SIZE = 16.dp
private val LINE_STRONG = Color(0xFF4A565B)
private val TINT_ORANGE = Color(0xFF3A2A1C)
private val TINT_PURPLE = Color(0xFF2E1F3A)
private val INK_PURPLE = Color(0xFFD8B4F5)
private val TINT_BLUE = Color(0xFF1C2F3A)
private val INK_BLUE = Color(0xFF9BD3F5)
private val RAISED = Color(0xFF1F262A)

// The light variant (MSGR-25.3-ANDROID): the same roles re-derived for a light surface, as ColorsLight.kt does.
private val LIGHT_LINE_STRONG = Color(0xFF9AA5A1)
private val LIGHT_TINT_ORANGE = Color(0xFFF6E3D3)
private val LIGHT_TINT_PURPLE = Color(0xFFEDE1F7)
private val LIGHT_INK_PURPLE = Color(0xFF5E2D85)
private val LIGHT_TINT_BLUE = Color(0xFFDCEBF5)
private val LIGHT_INK_BLUE = Color(0xFF1F5A80)
private val LIGHT_RAISED = Color(0xFFE9EEEA)

/** The visible media preview in the audience confirmation. */
val MsgrDimens.storyMediaPreviewHeight: Dp get() = 176.dp
