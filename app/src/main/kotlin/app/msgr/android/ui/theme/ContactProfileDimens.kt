package app.msgr.android.ui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Contact profile (MSGR-18.1-ANDROID, the Contact info artboard) and its Nickname row and sheet (MSGR-18.4-ANDROID).
// MsgrDimens.kt sits at the file-size cap, so these blocks live beside it as extension properties of the same
// MsgrDimens object (MessageMotionDimens.kt's pattern): callers read MsgrDimens.<name>, and this file is the only place
// the values live, so a design-system token can replace each one. The profile has its own row floor: the ticket asks
// 48dp for every row and button, above the house MinTouchTarget (44dp), which stays as it is for every other screen.

/** Every row and button on the contact profile is at least this tall. */
val MsgrDimens.contactProfileRowMinHeight: Dp get() = PROFILE_ROW_MIN_HEIGHT

/** The header: the 48dp back control's height, 8dp side inset like Group info's. */
val MsgrDimens.contactHeaderHeight: Dp get() = PROFILE_ROW_MIN_HEIGHT
val MsgrDimens.contactHeaderPadding: Dp get() = HEADER_PADDING

/** The large rounded-square avatar: 96dp, 30dp corners; 12dp to the title, 20dp above the action buttons. */
val MsgrDimens.contactAvatarSize: Dp get() = AVATAR_SIZE
val MsgrDimens.contactAvatarCorner: Dp get() = AVATAR_CORNER
val MsgrDimens.contactIdentityGap: Dp get() = IDENTITY_GAP
val MsgrDimens.contactTitleGap: Dp get() = TITLE_GAP
val MsgrDimens.contactActionsTop: Dp get() = ACTIONS_TOP

/** Message / Voice / Video: three equal 64dp buttons, 8dp apart, 16dp corners, 4dp glyph-to-label. */
val MsgrDimens.contactActionHeight: Dp get() = ACTION_HEIGHT
val MsgrDimens.contactActionGap: Dp get() = ACTION_GAP
val MsgrDimens.contactActionCorner: Dp get() = ACTION_CORNER
val MsgrDimens.contactActionInnerGap: Dp get() = ACTION_INNER_GAP

/** The two cards: 16dp corners, 14dp row inset, 12dp label-to-value, 1dp rules; 12dp between blocks. */
val MsgrDimens.contactCardCorner: Dp get() = CARD_CORNER
val MsgrDimens.contactRowPadding: Dp get() = ROW_PADDING
val MsgrDimens.contactRowGap: Dp get() = ROW_GAP
val MsgrDimens.contactRowDivider: Dp get() = ROW_DIVIDER
val MsgrDimens.contactSectionGap: Dp get() = SECTION_GAP

/** The full-width destructive Block button: 52dp, 16dp corners; 24dp under the screen's end. */
val MsgrDimens.contactBlockHeight: Dp get() = BLOCK_HEIGHT
val MsgrDimens.contactBlockCorner: Dp get() = BLOCK_CORNER
val MsgrDimens.contactBottomPadding: Dp get() = BOTTOM_PADDING

/** The Nickname row: 2dp between its line and "Only you see this". */
val MsgrDimens.nicknameRowLineGap: Dp get() = NICKNAME_ROW_LINE_GAP

/** The sheet: 20dp inset, 16dp between blocks, 24dp under the last button, 24dp corners on top. */
val MsgrDimens.nicknameSheetPadding: Dp get() = NICKNAME_SHEET_PADDING
val MsgrDimens.nicknameSheetGap: Dp get() = NICKNAME_SHEET_GAP
val MsgrDimens.nicknameSheetBottomPadding: Dp get() = NICKNAME_SHEET_BOTTOM_PADDING
val MsgrDimens.nicknameSheetCorner: Dp get() = NICKNAME_SHEET_CORNER

/** The field: 52dp tall, 14dp corners, 1dp border (2dp in the accent while focused), 14dp text inset. */
val MsgrDimens.nicknameFieldHeight: Dp get() = NICKNAME_FIELD_HEIGHT
val MsgrDimens.nicknameFieldCorner: Dp get() = NICKNAME_FIELD_CORNER
val MsgrDimens.nicknameFieldBorder: Dp get() = NICKNAME_FIELD_BORDER
val MsgrDimens.nicknameFieldFocusedBorder: Dp get() = NICKNAME_FIELD_FOCUSED_BORDER
val MsgrDimens.nicknameFieldPadding: Dp get() = NICKNAME_FIELD_PADDING

/** The NICKNAME label and the n/32 counter: 6dp from the field. */
val MsgrDimens.nicknameLabelGap: Dp get() = NICKNAME_LABEL_GAP

/** The "Preview in your chat list" card: 14dp corners and inset, a 40dp initials tile, 12dp tile-to-name. */
val MsgrDimens.nicknamePreviewCorner: Dp get() = NICKNAME_PREVIEW_CORNER
val MsgrDimens.nicknamePreviewPadding: Dp get() = NICKNAME_PREVIEW_PADDING
val MsgrDimens.nicknamePreviewTile: Dp get() = NICKNAME_PREVIEW_TILE
val MsgrDimens.nicknamePreviewGap: Dp get() = NICKNAME_PREVIEW_GAP

/** The sheet's buttons: at least the contact profile's 48dp row floor, the house 52dp primary height. */
val MsgrDimens.nicknameButtonHeight: Dp get() = NICKNAME_BUTTON_HEIGHT
val MsgrDimens.nicknameButtonCorner: Dp get() = NICKNAME_BUTTON_CORNER
val MsgrDimens.nicknameButtonGap: Dp get() = NICKNAME_BUTTON_GAP

private val PROFILE_ROW_MIN_HEIGHT = 48.dp
private val HEADER_PADDING = 8.dp
private val AVATAR_SIZE = 96.dp
private val AVATAR_CORNER = 30.dp
private val IDENTITY_GAP = 12.dp
private val TITLE_GAP = 6.dp
private val ACTIONS_TOP = 20.dp
private val ACTION_HEIGHT = 64.dp
private val ACTION_GAP = 8.dp
private val ACTION_CORNER = 16.dp
private val ACTION_INNER_GAP = 4.dp
private val CARD_CORNER = 16.dp
private val ROW_PADDING = 14.dp
private val ROW_GAP = 12.dp
private val ROW_DIVIDER = 1.dp
private val SECTION_GAP = 12.dp
private val BLOCK_HEIGHT = 52.dp
private val BLOCK_CORNER = 16.dp
private val BOTTOM_PADDING = 24.dp
private val NICKNAME_ROW_LINE_GAP = 2.dp
private val NICKNAME_SHEET_PADDING = 20.dp
private val NICKNAME_SHEET_GAP = 16.dp
private val NICKNAME_SHEET_BOTTOM_PADDING = 24.dp
private val NICKNAME_SHEET_CORNER = 24.dp
private val NICKNAME_FIELD_HEIGHT = 52.dp
private val NICKNAME_FIELD_CORNER = 14.dp
private val NICKNAME_FIELD_BORDER = 1.dp
private val NICKNAME_FIELD_FOCUSED_BORDER = 2.dp
private val NICKNAME_FIELD_PADDING = 14.dp
private val NICKNAME_LABEL_GAP = 6.dp
private val NICKNAME_PREVIEW_CORNER = 14.dp
private val NICKNAME_PREVIEW_PADDING = 14.dp
private val NICKNAME_PREVIEW_TILE = 40.dp
private val NICKNAME_PREVIEW_GAP = 12.dp
private val NICKNAME_BUTTON_HEIGHT = 52.dp
private val NICKNAME_BUTTON_CORNER = 16.dp
private val NICKNAME_BUTTON_GAP = 8.dp
