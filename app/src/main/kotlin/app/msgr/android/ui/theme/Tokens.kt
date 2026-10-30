package app.msgr.android.ui.theme

import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * The single source of visual values, copied from the msgr design canvas (Main artboard) so every screen is
 * built from named tokens and the set can later be swapped for design-system tokens in one place.
 */
object MsgrColors {
    val background = Color(0xFF0F1315)
    val surface = Color(0xFF171C1F)
    val surface2 = Color(0xFF1F262A)
    val border = Color(0xFF2A3338)
    val text = Color(0xFFEEF1EC)
    val muted = Color(0xFF9BA7A6)
    val accent = Color(0xFFC8F169)
    val onAccent = Color(0xFF111A00)
    val warn = Color(0xFFFFB199)

    /** The warning card's background (Username artboard, MSGR-3.9-ANDROID), behind [warn] text. */
    val warnSurface = Color(0xFF2A1A14)

    // Conversation (MSGR-3.6-ANDROID, Conversation artboard).

    /** The header's initials tile behind accent initials. */
    val avatarTile = Color(0xFF2B3A1C)

    /** The meta line ("Edited · 14:02 · Read") inside an accent bubble. */
    val onAccentMuted = Color(0xFF2E3D0A)

    /** A quote block inside an accent bubble: onAccent at 12% (rgba(17,26,0,0.12)). */
    val quoteOnAccent = Color(0x1F111A00)

    /** A quote block inside an incoming (surface2) bubble: text at 12%, the artboard's on-accent recipe inverted. */
    val quoteOnSurface = Color(0x1FEEF1EC)

    /** The not-yet-played part of a voice-note waveform. */
    val waveformIdle = Color(0xFF4A565B)

    /** Behind a full-screen view-once photo (MSGR-5.4-ANDROID). */
    val viewerBackground = Color(0xFF000000)

    /** The dim behind the long-press message menu (MSGR-5.6-ANDROID): the background at 70 %. */
    val scrim = Color(0xB30F1315)

    // Disappearing messages (MSGR-5.2-ANDROID, Timer artboard).

    /** The selected timer row's background, a dark accent tint. */
    val timerSelectedRow = Color(0xFF1F2A14)

    /**
     * An unselected timer option's radio ring. Lighter than the artboard's #4A565B (about 2.3:1 on [surface]) so the
     * ring meets WCAG 1.4.11's 3:1 for a control's boundary (MSGR-11.26-ANDROID): 3.5:1 on [surface].
     */
    val radioRingOff = Color(0xFF66737A)

    // Groups (MSGR-6.2-ANDROID, Group artboard). Its other colors are the shared ones: background #0F1315 (also the
    // card row rules), surface #171C1F (chips, cards), muted #9BA7A6, accent #C8F169 and warn #FFB199.

    /** The group's 68dp initials avatar: warm brown behind [warn] initials. */
    val groupAvatarTile = Color(0xFF3A2A1C)

    /** Another member's 40dp initials tile, and its light-blue initials ("IV" on the artboard). */
    val memberAvatarTile = Color(0xFF1C2F3A)
    val memberAvatarText = Color(0xFF9BD3F5)

    /** "Leave group": the destructive button's dark red, behind [warn] text. */
    val destructiveSurface = Color(0xFF3A1F18)

    // Calls (MSGR-8.2-ANDROID, Call artboard — its 1:1 in-call layout).

    /** The call screen's background, darker than every other screen's. */
    val callBackground = Color(0xFF0A0D0E)

    /** The remote participant's tile and its initials (the artboard's blue tile). */
    val callRemoteTile = Color(0xFF1C2F3A)
    val callRemoteInitials = Color(0xFF9BD3F5)

    /** A tile label's chip: the call background at 70 %. */
    val callLabelChip = Color(0xB30A0D0E)

    /** Text on the warn-colored Leave button. */
    val onWarn = Color(0xFF2A120A)

    // Secure backups (MSGR-9.2-ANDROID, Backups artboard): every other value it draws is an existing token above.

    /** The selected tier card's background (#1F2A14), the same dark accent tint as a selected timer row. */
    val tierSelected = timerSelectedRow

    // Chat folders (MSGR-3.14-ANDROID, Folders artboard): rows on [surface], the undo bar and Cancel on [surface2],
    // the destructive Delete glyph and button in [warn] with [onWarn] text.

    /** A folder row's reorder handle (#4A565B). */
    val reorderHandle = waveformIdle

    /** The dim behind the delete sheet: rgba(5,7,8,0.7). */
    val sheetScrim = Color(0xB3050708)

    // Folder options menu (MSGR-3.15-ANDROID, FolderMenu artboard): the card on [surface2] with [border] rules, the
    // header's count in [muted], and the destructive "Delete folder" in [warn].

    /** The dim behind the chip's folder menu: rgba(5,7,8,0.6), lighter than [sheetScrim]'s 0.7. */
    val menuScrim = Color(0x99050708)

    /** The ring around the chip whose menu is open: the accent at 45 % (rgba(200,241,105,0.45)). */
    val chipMenuRing = Color(0x73C8F169)

    // Add members (MSGR-6.4-ANDROID): tabs on [surface]/[surface2], dim [sheetScrim], tiles as member tiles.

    /** Group info's "Add members" pill, a selected person's chip and the done tick's tile (#1F2A14). */
    val addMembersPill = timerSelectedRow

    /** An unchecked row's checkbox border: [radioRingOff], not the artboard's #4A565B, for WCAG 1.4.11's 3:1. */
    val checkboxOff = radioRingOff

    /** The typing row's shimmer (MSGR-3.16-ANDROID, `.typing-text`): muted, with a band of text sweeping across it. */
    val typingShimmerBase = muted
    val typingShimmerHighlight = text
}

/** Layout measurements from the design canvas (390-wide artboard); dp values, named for where they apply. */
object MsgrDimens {
    /** Horizontal inset of screen headers and list rows. */
    val screenHorizontalPadding = 20.dp

    /** Height of a screen's title row. */
    val headerHeight = 48.dp

    /** Bottom tab bar height, including its 1dp top border. */
    val tabBarHeight = 80.dp

    /** Tab bar top border thickness. */
    val tabBarBorder = 1.dp

    /** Tab icon size (24-unit viewport drawn at 22dp). */
    val tabIconSize = 22.dp

    /** Vertical gap between the stacked elements of a form screen (registration). */
    val formSpacing = 16.dp

    /** One box of the six-box verification-code field. */
    val codeBoxWidth = 44.dp
    val codeBoxHeight = 52.dp

    /** Gap between code boxes, and their corner radius / border. */
    val codeBoxGap = 8.dp
    val codeBoxCorner = 10.dp
    val codeBoxBorder = 1.dp

    // Chat list (MSGR-3.5-ANDROID, Main artboard).

    /** Header icon buttons (Camera, More options): 44dp squares with 14dp corners, 22dp glyphs, 4dp apart. */
    val headerButtonSize = 44.dp
    val headerButtonCorner = 14.dp
    val headerButtonGap = 4.dp
    val headerGlyphSize = 22.dp

    /** Gap above the search field and above the chip row. */
    val sectionTopPadding = 14.dp

    /** The search field: 44dp tall, 14dp corners and inner inset, 20dp magnifier, 10dp icon-to-text gap. */
    val searchHeight = 44.dp
    val searchCorner = 14.dp
    val searchInnerPadding = 14.dp
    val searchIconSize = 20.dp
    val searchIconGap = 10.dp

    /** Folder chips: 36dp pills, 16dp side padding, 8dp apart, 1dp outline; 10dp below the row. */
    val chipHeight = 36.dp
    val chipCorner = 18.dp
    val chipHorizontalPadding = 16.dp
    val chipGap = 8.dp
    val chipBorder = 1.dp
    val chipRowBottomPadding = 10.dp

    /** The dashed round chip at the end of the chip row ("Edit folders" since MSGR-3.14-ANDROID): glyph and dashes. */
    val newFolderGlyphSize = 18.dp
    val newFolderDash = 4.dp

    /**
     * The message-request banner: at least 56dp tall card (grows with font scale), 16dp corners, 12dp outer / 8dp
     * inner inset, 4dp below.
     */
    val requestRowHeight = 56.dp
    val requestRowCorner = 16.dp
    val requestRowOuterPadding = 12.dp
    val requestRowInnerPadding = 8.dp
    val requestRowBottomGap = 4.dp

    /** The banner's 40dp icon tile (13dp corners, 20dp person glyph) and its 18dp chevron. */
    val requestIconTile = 40.dp
    val requestIconCorner = 13.dp
    val requestIconSize = 20.dp
    val chevronSize = 18.dp

    /** A conversation row: 68dp tall, 12dp avatar-to-text gap, 3dp between the two lines, 8dp between columns. */
    val chatRowHeight = 68.dp
    val chatRowGap = 12.dp
    val chatRowLineGap = 3.dp
    val chatRowColumnGap = 8.dp

    /** Avatar tile: 48dp with 16dp corners; the self conversation's note glyph is 22dp. */
    val avatarSize = 48.dp
    val avatarCorner = 16.dp
    val avatarGlyphSize = 22.dp

    /** Unread / mention badge: 22dp tall pill (min 22dp wide), 6dp side padding. */
    val badgeSize = 22.dp
    val badgeCorner = 11.dp
    val badgeHorizontalPadding = 6.dp

    /** "New message" FAB: 56dp, 20dp corners, 24dp pen glyph. */
    val fabSize = 56.dp
    val fabCorner = 20.dp
    val fabGlyphSize = 24.dp

    /** Room below the chat list's last row so it scrolls clear of the FAB (56dp FAB + its 16dp Scaffold margin). */
    val fabClearance = 72.dp

    /** Vertical gap between the empty state / sheet elements. */
    val emptyStateTopPadding = 48.dp

    // Conversation (MSGR-3.6-ANDROID, Conversation artboard).

    /** Header: 56dp tall, 8dp side inset and gaps; 44dp buttons with 22dp glyphs; 40dp initials tile, 13dp corners. */
    val conversationHeaderHeight = 56.dp
    val conversationHeaderPadding = 8.dp
    val conversationHeaderGap = 8.dp
    val conversationAvatarSize = 40.dp
    val conversationAvatarCorner = 13.dp
    val conversationGlyphSize = 22.dp

    /** Header title row: 6dp to the 16dp verified tick; 1dp to the subtitle, 4dp to its 14dp timer glyph. */
    val conversationTitleGap = 6.dp
    val verifiedSize = 16.dp
    val conversationSubtitleGap = 1.dp
    val timerGlyphSize = 14.dp
    val timerGlyphGap = 4.dp

    /** Pinned banner: 44dp, 12dp outer margin and inner inset, 14dp corners, 10dp gaps, 18dp pin glyph. */
    val pinnedBannerHeight = 44.dp
    val pinnedBannerMargin = 12.dp
    val pinnedBannerPadding = 12.dp
    val pinnedBannerCorner = 14.dp
    val pinnedBannerGap = 10.dp
    val pinGlyphSize = 18.dp

    /** Message list: 16dp inset (12dp at the bottom), 10dp between rows; system rows 6dp glyph-to-text. */
    val messageListPadding = 16.dp
    val messageListBottomPadding = 12.dp
    val messageGap = 10.dp
    val systemRowGap = 6.dp

    /** Bubbles: at most 280dp wide, 20dp corners with a 6dp tail corner. */
    val bubbleMaxWidth = 280.dp
    val bubbleCorner = 20.dp
    val bubbleTailCorner = 6.dp

    /** Incoming bubble inset (10dp × 14dp) and its 4dp body-to-time gap. */
    val incomingBubbleVertical = 10.dp
    val incomingBubbleHorizontal = 14.dp
    val incomingBubbleGap = 4.dp

    /** Outgoing bubble inset (8dp, 10dp at the bottom), 6dp gaps, 6dp extra inset for the body and meta lines. */
    val outgoingBubblePadding = 8.dp
    val outgoingBubbleBottomPadding = 10.dp
    val outgoingBubbleGap = 6.dp
    val outgoingTextInset = 6.dp

    /** Quote block inside a bubble: 8dp × 10dp inset, 14dp corners, 2dp gap, 2dp left rule. */
    val quoteVertical = 8.dp
    val quoteHorizontal = 10.dp
    val quoteCorner = 14.dp
    val quoteGap = 2.dp
    val quoteRule = 2.dp

    /** Voice-note bubble: 268dp bubble, 8dp/14dp inset, 10dp gaps, 28dp waveform of 3dp bars 3dp apart. */
    val voiceBubbleWidth = 268.dp
    val voiceBubblePadding = 8.dp
    val voiceBubbleEndPadding = 14.dp
    val voiceGap = 10.dp
    val waveformHeight = 28.dp
    val waveformBarWidth = 3.dp
    val waveformBarGap = 3.dp
    val waveformBarCorner = 2.dp
    val playGlyphSize = 18.dp

    /** The artboard's 24 waveform bar heights, and how many of them are drawn as already played. */
    val waveformBars =
        listOf(
            8, 14, 22, 12, 18, 26, 16, 10, 20, 24, 14, 8,
            18, 22, 12, 26, 16, 10, 14, 20, 8, 12, 18, 10,
        ).map { it.dp }
    const val WAVEFORM_PLAYED_BARS = 9

    /** View-once row: 48dp dashed pill, 12dp/16dp inset, 8dp gap, 20dp glyph, 1dp dashes of 4dp. */
    val viewOnceHeight = 48.dp
    val viewOnceStartPadding = 12.dp
    val viewOnceEndPadding = 16.dp
    val viewOnceGap = 8.dp
    val viewOnceGlyphSize = 20.dp
    val viewOnceBorder = 1.dp
    val viewOnceDash = 4.dp

    /**
     * Attachments (MSGR-5.4-ANDROID): photo thumbnails up to 240dp with the bubble's corners, a 56dp file row with a
     * 12dp inset, the speed label's 44dp touch target, the view-once viewer's close button 16dp from the corner, and
     * the picker sheet's 16dp inset around a 240dp preview.
     */
    val photoMaxSize = 240.dp
    val fileRowHeight = 56.dp
    val fileRowPadding = 12.dp
    val speedLabelMinWidth = 44.dp
    val viewerCloseInset = 16.dp

    /** Image viewer (MSGR-5.8-ANDROID): its state message's 24dp inset and the 12dp gap above "Try again". */
    val viewerStatePadding = 24.dp
    val viewerStateGap = 12.dp
    val pickerSheetPadding = 16.dp
    val pickerPreviewSize = 240.dp
    val pickerGap = 12.dp

    /** Composer: 8/12/24/12 inset, 8dp gaps, 44dp controls with 15dp corners, 14dp field inset, 22dp glyphs. */
    val composerTopPadding = 8.dp
    val composerHorizontalPadding = 12.dp
    val composerBottomPadding = 24.dp
    val composerGap = 8.dp
    val composerControlSize = 44.dp
    val composerControlCorner = 15.dp
    val composerFieldPadding = 14.dp

    /** Above/below a multi-line draft (MSGR-3.12-ANDROID); one line still measures the 44dp control height. */
    val composerFieldVerticalPadding = composerTopPadding

    /** The reply chip above the composer while quoting. */
    val replyChipPadding = 10.dp

    /** How far a bubble must be dragged right before letting go sets it as the reply target. */
    val swipeToReplyThreshold = 64.dp

    /**
     * Link previews (MSGR-5.12-ANDROID): the card inside a bubble — the quote block's 14dp corners and 8dp × 10dp
     * inset, 2dp between its lines, a thumbnail up to 120dp tall — and the composer's preview chip, the reply chip's
     * 10dp inset with its 44dp controls.
     */
    val previewCardCorner = quoteCorner
    val previewCardVertical = quoteVertical
    val previewCardHorizontal = quoteHorizontal
    val previewCardGap = quoteGap
    val previewImageMaxHeight = 120.dp
    val previewChipPadding = replyChipPadding

    // Privacy settings (MSGR-3.8-ANDROID, Privacy artboard).

    /** The settings header: 52dp tall, 8dp side inset, 4dp between the back button and the title. */
    val settingsHeaderHeight = 52.dp
    val settingsHeaderHorizontalPadding = 8.dp
    val settingsHeaderGap = 4.dp

    /** The header's back button: a 44dp target around a 22dp chevron. */
    val backButtonSize = 44.dp
    val backGlyphSize = 22.dp

    /** A section header ("HOW PEOPLE REACH YOU"): 32dp tall. */
    val sectionHeaderHeight = 32.dp

    /** A settings row: 52dp tall, 12dp between label and value, 6dp between value and its 16dp chevron. */
    val settingsRowHeight = 52.dp
    val settingsRowGap = 12.dp
    val rowValueGap = 6.dp
    val rowChevronSize = 16.dp

    /** A settings row's second line (the find-by-number caption): 2dp below the label, 8dp of vertical inset. */
    val rowCaptionGap = 2.dp
    val rowCaptionVerticalPadding = 8.dp

    /** The switch: a 48x44 target around a 48x28 track (3dp inset, fully rounded) and a 22dp knob. */
    val switchTouchWidth = 48.dp
    val switchTouchHeight = 44.dp
    val switchTrackWidth = 48.dp
    val switchTrackHeight = 28.dp
    val switchTrackPadding = 3.dp
    val switchKnobSize = 22.dp

    /** The app-lock view's stacked elements and its Unlock button's corners. */
    val lockViewSpacing = 16.dp
    val lockButtonCorner = 14.dp

    // Username (MSGR-3.9-ANDROID, Username artboard).

    /** The username field: 56dp tall, 16dp corners and side inset, a 1dp accent border; 6dp below its label. */
    val usernameFieldHeight = 56.dp
    val usernameFieldCorner = 16.dp
    val usernameFieldPadding = 16.dp
    val usernameFieldBorder = 1.dp
    val fieldLabelGap = 6.dp

    /** The QR card: 24dp corners, 20dp inset, 14dp between its tile, link and buttons. */
    val qrCardCorner = 24.dp
    val qrCardPadding = 20.dp
    val qrCardGap = 14.dp

    /** The QR tile: 168dp square with 16dp corners; the code's quiet zone sits inside it. */
    val qrTileSize = 168.dp
    val qrTileCorner = 16.dp
    val qrTilePadding = 12.dp

    /** The QR card's Share link / Copy buttons: 44dp tall, 14dp corners, 8dp apart, the outline 1dp. */
    val qrButtonHeight = 44.dp
    val qrButtonCorner = 14.dp
    val qrButtonGap = 8.dp
    val qrButtonBorder = 1.dp

    /** The warning card: 14dp inset, 16dp corners, a 20dp triangle 12dp from the text. */
    val warnCardPadding = 14.dp
    val warnCardCorner = 16.dp
    val warnIconGap = 12.dp
    val warnIconSize = 20.dp

    /** The bottom actions (Reset link and QR code, Delete username): 48dp tall, 16dp corners, 4dp apart. */
    val actionButtonHeight = 48.dp
    val actionButtonCorner = 16.dp
    val actionButtonGap = 4.dp

    // Reactions, edits, pins and message requests (MSGR-5.6-ANDROID).

    /** A reaction chip under a bubble: 24dp tall, fully rounded, 8dp side inset, 4dp apart, 4dp below the bubble. */
    val reactionChipHeight = 24.dp
    val reactionChipCorner = 12.dp
    val reactionChipPadding = 8.dp
    val reactionChipGap = 4.dp
    val reactionChipTop = 4.dp

    /** The long-press menu sheet: 16dp inset, 20dp top corners, its quick-emoji bar 4dp apart. */
    val messageMenuPadding = 16.dp
    val messageMenuCorner = 20.dp
    val messageMenuGap = 4.dp

    /** The request bar's three buttons: 8dp apart. */
    val requestBarGap = 8.dp

    // Disappearing messages (MSGR-5.2-ANDROID, Timer artboard).

    /** The Timer screen: 20dp side inset, 14dp between the intro, the option card and the explanation card. */
    val timerScreenGap = 14.dp

    /** The option card: 20dp corners; each option row 50dp tall with a 16dp inset, 1dp background-colored rule. */
    val timerCardCorner = 20.dp
    val timerRowHeight = 50.dp
    val timerRowPadding = 16.dp
    val timerRowDivider = 1.dp

    /** An option's radio: a 22dp circle with a 2dp ring, filled with the accent when selected. */
    val radioSize = 22.dp
    val radioRing = 2.dp

    /** The explanation card: 16dp corners, 1dp border, 14dp × 16dp inset, 10dp gaps, 64dp label column. */
    val timerNoteCorner = 16.dp
    val timerNoteBorder = 1.dp
    val timerNoteVerticalPadding = 14.dp
    val timerNoteHorizontalPadding = 16.dp
    val timerNoteGap = 10.dp
    val timerNoteLabelWidth = 64.dp

    // Groups (MSGR-6.2-ANDROID, Group artboard).

    /** The Group info screen: 10dp between its blocks; the header row is 44dp with 8dp side inset, Edit 12dp inset. */
    val groupScreenGap = 10.dp
    val groupHeaderHeight = 44.dp
    val groupHeaderPadding = 8.dp
    val groupEditPadding = 12.dp

    /** The identity block: a 68dp avatar with 22dp corners, 14dp to the name, 2dp between name and member line. */
    val groupAvatarSize = 68.dp
    val groupAvatarCorner = 22.dp
    val groupIdentityGap = 14.dp
    val groupTitleGap = 2.dp

    /** The action chips: 60dp tall, 16dp corners, 8dp apart, 4dp glyph-to-label, 4dp above the row; 20dp glyphs. */
    val groupChipHeight = 60.dp
    val groupChipCorner = 16.dp
    val groupChipGap = 8.dp
    val groupChipInnerGap = 4.dp
    val groupChipTopPadding = 4.dp
    val groupGlyphSize = 20.dp

    /** A section header ("PERMISSIONS", "MEMBERS"): 28dp tall. */
    val groupSectionHeaderHeight = 28.dp

    /** Cards: 16dp corners; rows 14dp inset with a 1dp background-colored rule between them, 12dp glyph-to-label. */
    val groupCardCorner = 16.dp
    val groupRowPadding = 14.dp
    val groupRowDivider = 1.dp
    val groupRowGap = 12.dp

    /** A Permissions row is 48dp; the invite-link and disappearing rows 52dp; a member row 56dp. */
    val groupPermissionRowHeight = 48.dp
    val groupLinkRowHeight = 52.dp
    val groupMemberRowHeight = 56.dp

    /**
     * The conversation's "@" picker shows at most four 48dp rows and scrolls past them, so a large roster
     * never squeezes the composer below it.
     */
    val mentionPickerMaxHeight = groupPermissionRowHeight * 4

    /** A member's initials tile: 40dp with 13dp corners; 1dp between name and role line. */
    val memberAvatarSize = 40.dp
    val memberAvatarCorner = 13.dp
    val memberLineGap = 1.dp

    /** The outlined "Admin" badge: 24dp tall pill, 10dp side padding, 1dp accent outline. */
    val adminBadgeHeight = 24.dp
    val adminBadgeCorner = 12.dp
    val adminBadgePadding = 10.dp
    val adminBadgeBorder = 1.dp

    /** "Leave group": 48dp tall, 16dp corners, 24dp above the bottom. */
    val leaveButtonHeight = 48.dp
    val leaveButtonCorner = 16.dp
    val leaveButtonBottom = 24.dp

    // Calls (MSGR-8.2-ANDROID, Call artboard).

    /** The call screen: 56dp top, 12dp sides, 24dp bottom inset (inside the system bars); 12dp between its rows. */
    val callTopPadding = 56.dp
    val callHorizontalPadding = 12.dp
    val callBottomPadding = 24.dp
    val callGap = 12.dp

    /** The call header: 52dp tall, 8dp gaps; the status line's 13dp lock 5dp from its text, 1dp under the name. */
    val callHeaderHeight = 52.dp
    val callHeaderGap = 8.dp
    val callStatusGlyphSize = 13.dp
    val callStatusGap = 5.dp
    val callTitleGap = 1.dp

    /** Tiles: 22dp corners, a 2dp accent border while speaking; the self tile, 120 × 160dp, sits 12dp inside. */
    val callTileCorner = 22.dp
    val callSpeakingBorder = 2.dp
    val callSelfTileWidth = 120.dp
    val callSelfTileHeight = 160.dp
    val callSelfTileInset = 12.dp

    /** A tile's label chip: 24dp tall, 8dp side inset, 8dp corners, 10dp from the tile's corner. */
    val callLabelHeight = 24.dp
    val callLabelPadding = 8.dp
    val callLabelCorner = 8.dp
    val callLabelInset = 10.dp

    /** The control bar: 8dp inset, 26dp corners, 8dp gaps; 52dp buttons with 18dp corners and 22dp glyphs. */
    val callControlBarPadding = 8.dp
    val callControlBarCorner = 26.dp
    val callControlGap = 8.dp
    val callControlSize = 52.dp
    val callControlCorner = 18.dp
    val callGlyphSize = 22.dp

    /** The Leave (and Answer / Decline) pill: 52dp tall with 20dp side padding. */
    val callLeavePadding = 20.dp

    // Secure backups (MSGR-9.2-ANDROID, Backups artboard).

    /** The screen: 20dp side inset (screenHorizontalPadding), 14dp between its blocks, 24dp below the footer. */
    val backupsGap = 14.dp
    val backupsBottomPadding = 24.dp

    /** The key card: 20dp corners, 16dp inset, 12dp between its caption row and the key grid. */
    val keyCardCorner = 20.dp
    val keyCardPadding = 16.dp
    val keyCardGap = 12.dp

    /** The key grid: four 4-character groups per row, 10dp between rows and 8dp between groups. */
    val keyGridRowGap = 10.dp
    val keyGridColumnGap = 8.dp

    /** The key card's copy button: a 44dp target around a 20dp glyph. */
    val keyCopyGlyphSize = 20.dp

    /** The two action buttons (Password manager, Print): 48dp tall, 16dp corners, 8dp apart. */
    val backupsActionGap = 8.dp

    /** A tier card: 18dp corners, a 2dp border, 14dp inset, 4dp between its three lines. */
    val tierCardCorner = 18.dp
    val tierCardBorder = 2.dp
    val tierCardPadding = 14.dp
    val tierCardGap = 4.dp

    /** The acknowledgement card: 16dp corners, 14dp inset, a 22dp checkbox 12dp from the text. */
    val acknowledgeCorner = 16.dp
    val acknowledgePadding = 14.dp
    val acknowledgeGap = 12.dp
    val checkboxSize = 22.dp
    val checkboxCorner = 6.dp
    val checkboxBorder = 2.dp

    /** "Turn on backups": 52dp tall, 18dp corners, 8dp above the footer. */
    val primaryButtonHeight = 52.dp
    val primaryButtonCorner = 18.dp
    val footerGap = 8.dp

    // Chat folders (MSGR-3.14-ANDROID, Folders artboard).

    /** The screen: 20dp side inset, 14dp between header, intro, card, Create folder and the undo bar. */
    val foldersGap = 14.dp

    /** The card: 20dp corners; 56dp rows split by a 1dp background-colored rule, 1dp between a row's two lines. */
    val foldersCardCorner = 20.dp
    val folderRowHeight = 56.dp
    val folderRowDivider = 1.dp
    val folderLineGap = 1.dp

    /** A fixed row (All chats, Unread): 16dp start / 8dp end inset. A folder row: 6dp / 4dp, 4dp between controls. */
    val fixedRowStartPadding = 16.dp
    val fixedRowEndPadding = 8.dp
    val folderRowStartPadding = 6.dp
    val folderRowEndPadding = 4.dp
    val folderRowGap = 4.dp

    /** The reorder / edit / delete glyphs: 18dp inside 44dp targets (the artboard's 36dp-wide handle is widened). */
    val folderGlyphSize = 18.dp

    /** "Create folder": 52dp tall, 18dp corners, a 1dp dashed border (4dp dashes), 8dp glyph-to-label. */
    val createFolderHeight = 52.dp
    val createFolderCorner = 18.dp
    val createFolderBorder = 1.dp
    val createFolderDash = 4.dp
    val createFolderGap = 8.dp

    /** The undo bar: 52dp, 16dp corners, 16dp start / 6dp end inset, 12dp gap; Undo pads its label 14dp. */
    val undoBarHeight = 52.dp
    val undoBarCorner = 16.dp
    val undoBarStartPadding = 16.dp
    val undoBarEndPadding = 6.dp
    val undoBarGap = 12.dp
    val undoButtonPadding = 14.dp

    /**
     * MSGR-11.49-ANDROID: the bar floats 16dp above the screen's bottom edge (the shell already pads the system bars),
     * and while it shows the scrolling column ends with its height, that inset and one gap, so Create folder is never
     * under it.
     */
    val undoBarBottomInset = 16.dp
    val undoBarReserved = undoBarHeight + undoBarBottomInset + foldersGap

    /** The delete / name sheet: 28dp top corners, 24dp top / 20dp sides / 32dp bottom inset, 14dp between items. */
    val folderSheetCorner = 28.dp
    val folderSheetTopPadding = 24.dp
    val folderSheetBottomPadding = 32.dp
    val folderSheetGap = 14.dp

    // Folder options menu (MSGR-3.15-ANDROID, FolderMenu artboard).

    /** The chip's ring while its menu is open (a 4dp spread), and its pressed scale (0.94 over 160ms). */
    val chipMenuRing = 4.dp
    const val CHIP_PRESSED_SCALE = 0.94f
    const val CHIP_PRESS_ANIMATION_MS = 160

    /** The menu card: 232dp wide, 20dp corners, 6dp below the pressed chip, kept 20dp inside the screen's sides. */
    val folderMenuWidth = 232.dp
    val folderMenuCorner = 20.dp
    val folderMenuOffset = 6.dp
    val folderMenuEdgeInset = screenHorizontalPadding

    /** The card's lift (the artboard's `0 16px 40px rgba(0,0,0,0.6)` shadow, as a Material elevation). */
    val folderMenuElevation = 16.dp

    /** Its header: 12dp top / 16dp sides / 8dp bottom, 2dp between name and count; a 1dp [MsgrColors.border] rule. */
    val folderMenuHeaderTop = 12.dp
    val folderMenuHeaderHorizontal = 16.dp
    val folderMenuHeaderBottom = 8.dp
    val folderMenuHeaderGap = 2.dp
    val folderMenuRule = 1.dp

    /** An item: 48dp tall, 16dp side inset, 12dp glyph-to-label, an 18dp glyph. */
    val folderMenuItemHeight = 48.dp
    val folderMenuItemPadding = 16.dp
    val folderMenuItemGap = 12.dp
    val folderMenuGlyphSize = 18.dp

    /**
     * The chat list's undo bar ('Deleted "Work". Chats kept in All.'): the Folders bar's 52dp shape, 12dp in from the
     * sides and 12dp above what is below it. The artboard has no FAB and puts it 12dp above the tab bar; the shell's
     * "New message" FAB sits there, so the bar is lifted above it ([fabClearance]) rather than drawn under it.
     */
    val chatListUndoInset = 12.dp
    val chatListUndoBottom = fabClearance + chatListUndoInset

    /** Its lift (the artboard's `0 8px 24px rgba(0,0,0,0.5)` shadow, as a Material elevation). */
    val chatListUndoElevation = 8.dp

    // Add members (MSGR-6.4-ANDROID; header settingsHeader*, search search*, chips chip*, sheet folderSheet*).

    /** Group info's pill: 15dp corners, 10dp start / 14dp end inset, 6dp glyph gap, 18dp glyph. */
    val addMembersPillCorner = 15.dp
    val addMembersPillStart = 10.dp
    val addMembersPillEnd = 14.dp
    val addMembersPillGap = 6.dp
    val addMembersGlyph = 18.dp

    /** 10dp above the search field and 12dp above the chips; a chip's 4dp/10dp inset and 28dp tile, 10dp corners. */
    val addMembersSearchTop = 10.dp
    val addMembersChipsTop = 12.dp
    val addMembersChipStart = 4.dp
    val addMembersChipEnd = 10.dp
    val addMembersChipTile = 28.dp
    val addMembersChipTileCorner = 10.dp
    val addMembersChipGlyph = 14.dp

    /** The tab row: 14dp above, 6dp below, 4dp inset and gap, 16dp corners; tabs 12dp corners (44dp, the floor). */
    val addMembersTabsTop = 14.dp
    val addMembersTabsBottom = 6.dp
    val addMembersTabsInset = 4.dp
    val addMembersTabsCorner = 16.dp
    val addMembersTabCorner = 12.dp

    /** A checkbox row: 64dp, 12dp gaps, a 44dp tile with 14dp corners, 2dp between lines; a 24dp box, 8dp corners. */
    val addMembersRowHeight = 64.dp
    val addMembersRowGap = 12.dp
    val addMembersTile = 44.dp
    val addMembersTileCorner = 14.dp
    val addMembersLineGap = 2.dp
    val addMembersBox = 24.dp
    val addMembersBoxCorner = 8.dp
    val addMembersBoxBorder = 2.dp
    val addMembersTick = 16.dp

    /** The empty state's 24dp margin; the footnote 8dp above / 16dp below; the bottom bar 12dp/28dp, 8dp gap. */
    val addMembersEmptyMargin = 24.dp
    val addMembersNoteTop = 8.dp
    val addMembersNoteBottom = 16.dp
    val addMembersBarTop = 12.dp
    val addMembersBarBottom = 28.dp
    val addMembersBarGap = 8.dp

    /** The done state: 56dp top inset, 16dp / 14dp gaps, a 64dp tile (22dp corners, 30dp tick), text ≤ 280dp. */
    val addMembersDoneTop = 56.dp
    val addMembersDoneGap = 16.dp
    val addMembersDoneInnerGap = 14.dp
    val addMembersDoneTile = 64.dp
    val addMembersDoneTileCorner = 22.dp
    val addMembersDoneTick = 30.dp
    val addMembersDoneTextWidth = 280.dp
    val addMembersMoreHeight = 48.dp

    // Typing indicator (MSGR-3.16-ANDROID, the Conversation artboard's typing row and its CSS keyframes).

    /** The row: at least 18dp tall, 3dp text-to-dots; 4dp dots 3dp apart, 1dp start inset, rising 4dp at the peak. */
    val typingRowHeight = 18.dp
    val typingGap = 3.dp
    val typingDotSize = 4.dp
    val typingDotGap = 3.dp
    val typingDotsStartPadding = 1.dp
    val typingBounce = 4.dp

    /** typing-shimmer: 1.8s linear; a 250%-wide gradient whose position runs 100% -> -50%, stops 35/50/65 %. */
    const val TYPING_SHIMMER_MS = 1800
    const val TYPING_SHIMMER_SIZE = 2.5f
    const val TYPING_SHIMMER_FROM = 1f
    const val TYPING_SHIMMER_TO = -0.5f
    const val TYPING_SHIMMER_BAND_START = 0.35f
    const val TYPING_SHIMMER_BAND_MID = 0.5f
    const val TYPING_SHIMMER_BAND_END = 0.65f

    /** typing-bounce: 1.2s ease-in-out, up at 30 %, rested from 60 %; dots .15s apart; opacity .5 -> 1, static .8. */
    const val TYPING_BOUNCE_MS = 1200
    const val TYPING_BOUNCE_PEAK = 0.3f
    const val TYPING_BOUNCE_REST = 0.6f
    const val TYPING_DOT_STAGGER_MS = 150
    const val TYPING_DOT_MIN_ALPHA = 0.5f
    const val TYPING_STATIC_DOT_ALPHA = 0.8f
}

/**
 * The privacy switch's colors (MSGR-3.8-ANDROID, Privacy artboard), all from [MsgrColors]: an accent track with an
 * onAccent knob when on, a border track with a muted knob when off.
 */
object MsgrSwitchColors {
    val trackOn = MsgrColors.accent
    val trackOff = MsgrColors.border
    val knobOn = MsgrColors.onAccent
    val knobOff = MsgrColors.muted
}

/** Smallest touch target any interactive element may have (the canvas' 44pt floor). */
val MinTouchTarget = 44.dp

/** Opacity of a disabled control's content (Material's 38%), so it reads as disabled (MSGR-11.15-ANDROID). */
const val DISABLED_CONTENT_ALPHA = 0.38f

/** A person already in the group, on Add members' list (MSGR-6.4-ANDROID, the artboard's opacity 0.55). */
const val ALREADY_MEMBER_ALPHA = 0.55f

private val MsgrColorScheme =
    darkColorScheme(
        background = MsgrColors.background,
        surface = MsgrColors.surface,
        surfaceVariant = MsgrColors.surface2,
        outline = MsgrColors.border,
        onBackground = MsgrColors.text,
        onSurface = MsgrColors.text,
        onSurfaceVariant = MsgrColors.muted,
        primary = MsgrColors.accent,
        onPrimary = MsgrColors.onAccent,
        error = MsgrColors.warn,
    )

/** msgr's Material 3 theme: dark only (the canvas has no light palette), with the 44dp touch-target floor. */
@Composable
fun MsgrTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MsgrColorScheme,
        typography = MsgrMaterialTypography,
    ) {
        CompositionLocalProvider(
            LocalMinimumInteractiveComponentSize provides MinTouchTarget,
            content = content,
        )
    }
}
