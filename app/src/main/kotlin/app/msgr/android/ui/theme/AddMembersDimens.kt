package app.msgr.android.ui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Add members (MSGR-6.4-ANDROID; header settingsHeader*, search search*, chips chip*, sheet folderSheet*), split out of
// MsgrDimens.kt for the 700-line cap: this block lives beside it as extension properties of the same MsgrDimens object
// (StoriesDimens.kt's pattern), so callers read MsgrDimens.<name> and this file is the only place the values live.

/** Group info's pill: 15dp corners, 10dp start / 14dp end inset, 6dp glyph gap, 18dp glyph. */
val MsgrDimens.addMembersPillCorner: Dp get() = PILL_CORNER
val MsgrDimens.addMembersPillStart: Dp get() = PILL_START
val MsgrDimens.addMembersPillEnd: Dp get() = PILL_END
val MsgrDimens.addMembersPillGap: Dp get() = PILL_GAP
val MsgrDimens.addMembersGlyph: Dp get() = GLYPH

/** 10dp above the search field and 12dp above the chips; a chip's 4dp/10dp inset and 28dp tile, 10dp corners. */
val MsgrDimens.addMembersSearchTop: Dp get() = SEARCH_TOP
val MsgrDimens.addMembersChipsTop: Dp get() = CHIPS_TOP
val MsgrDimens.addMembersChipStart: Dp get() = CHIP_START
val MsgrDimens.addMembersChipEnd: Dp get() = CHIP_END
val MsgrDimens.addMembersChipTile: Dp get() = CHIP_TILE
val MsgrDimens.addMembersChipTileCorner: Dp get() = CHIP_TILE_CORNER
val MsgrDimens.addMembersChipGlyph: Dp get() = CHIP_GLYPH

/** The tab row: 14dp above, 6dp below, 4dp inset and gap, 16dp corners; tabs 12dp corners (44dp, the floor). */
val MsgrDimens.addMembersTabsTop: Dp get() = TABS_TOP
val MsgrDimens.addMembersTabsBottom: Dp get() = TABS_BOTTOM
val MsgrDimens.addMembersTabsInset: Dp get() = TABS_INSET
val MsgrDimens.addMembersTabsCorner: Dp get() = TABS_CORNER
val MsgrDimens.addMembersTabCorner: Dp get() = TAB_CORNER

/** A checkbox row: 64dp, 12dp gaps, a 44dp tile with 14dp corners, 2dp between lines; a 24dp box, 8dp corners. */
val MsgrDimens.addMembersRowHeight: Dp get() = ROW_HEIGHT
val MsgrDimens.addMembersRowGap: Dp get() = ROW_GAP
val MsgrDimens.addMembersTile: Dp get() = TILE
val MsgrDimens.addMembersTileCorner: Dp get() = TILE_CORNER
val MsgrDimens.addMembersLineGap: Dp get() = LINE_GAP
val MsgrDimens.addMembersBox: Dp get() = BOX
val MsgrDimens.addMembersBoxCorner: Dp get() = BOX_CORNER
val MsgrDimens.addMembersBoxBorder: Dp get() = BOX_BORDER
val MsgrDimens.addMembersTick: Dp get() = TICK

/** The empty state's 24dp margin; the footnote 8dp above / 16dp below; the bottom bar 12dp/28dp, 8dp gap. */
val MsgrDimens.addMembersEmptyMargin: Dp get() = EMPTY_MARGIN
val MsgrDimens.addMembersNoteTop: Dp get() = NOTE_TOP
val MsgrDimens.addMembersNoteBottom: Dp get() = NOTE_BOTTOM
val MsgrDimens.addMembersBarTop: Dp get() = BAR_TOP
val MsgrDimens.addMembersBarBottom: Dp get() = BAR_BOTTOM
val MsgrDimens.addMembersBarGap: Dp get() = BAR_GAP

/** The done state: 56dp top inset, 16dp / 14dp gaps, a 64dp tile (22dp corners, 30dp tick), text ≤ 280dp. */
val MsgrDimens.addMembersDoneTop: Dp get() = DONE_TOP
val MsgrDimens.addMembersDoneGap: Dp get() = DONE_GAP
val MsgrDimens.addMembersDoneInnerGap: Dp get() = DONE_INNER_GAP
val MsgrDimens.addMembersDoneTile: Dp get() = DONE_TILE
val MsgrDimens.addMembersDoneTileCorner: Dp get() = DONE_TILE_CORNER
val MsgrDimens.addMembersDoneTick: Dp get() = DONE_TICK
val MsgrDimens.addMembersDoneTextWidth: Dp get() = DONE_TEXT_WIDTH
val MsgrDimens.addMembersMoreHeight: Dp get() = MORE_HEIGHT

private val PILL_CORNER = 15.dp
private val PILL_START = 10.dp
private val PILL_END = 14.dp
private val PILL_GAP = 6.dp
private val GLYPH = 18.dp

private val SEARCH_TOP = 10.dp
private val CHIPS_TOP = 12.dp
private val CHIP_START = 4.dp
private val CHIP_END = 10.dp
private val CHIP_TILE = 28.dp
private val CHIP_TILE_CORNER = 10.dp
private val CHIP_GLYPH = 14.dp

private val TABS_TOP = 14.dp
private val TABS_BOTTOM = 6.dp
private val TABS_INSET = 4.dp
private val TABS_CORNER = 16.dp
private val TAB_CORNER = 12.dp

private val ROW_HEIGHT = 64.dp
private val ROW_GAP = 12.dp
private val TILE = 44.dp
private val TILE_CORNER = 14.dp
private val LINE_GAP = 2.dp
private val BOX = 24.dp
private val BOX_CORNER = 8.dp
private val BOX_BORDER = 2.dp
private val TICK = 16.dp

private val EMPTY_MARGIN = 24.dp
private val NOTE_TOP = 8.dp
private val NOTE_BOTTOM = 16.dp
private val BAR_TOP = 12.dp
private val BAR_BOTTOM = 28.dp
private val BAR_GAP = 8.dp

private val DONE_TOP = 56.dp
private val DONE_GAP = 16.dp
private val DONE_INNER_GAP = 14.dp
private val DONE_TILE = 64.dp
private val DONE_TILE_CORNER = 22.dp
private val DONE_TICK = 30.dp
private val DONE_TEXT_WIDTH = 280.dp
private val MORE_HEIGHT = 48.dp
