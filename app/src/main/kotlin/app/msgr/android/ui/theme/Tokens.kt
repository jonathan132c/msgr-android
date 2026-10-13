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

    /** The dashed "New folder" chip's plus glyph and its dash pattern. */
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
