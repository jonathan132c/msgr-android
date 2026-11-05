package app.msgr.android.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * The single source of visual values, copied from the msgr design canvas (Main artboard) so every screen is
 * built from named tokens and the set can later be swapped for design-system tokens in one place.
 * The colors live here, the measurements in MsgrDimens.kt and the theme in Tokens.kt, split only to keep each
 * file under the 800-line source cap.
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

    // In-app banner (MSGR-19.1-ANDROID): the card on [surface] with a [border] (--line) edge, name in [text], "now"
    // and the body in [muted], Dismiss in [muted], the timer line in [accent].

    /** The grab handle (--line-strong, #4A565B). */
    val bannerHandle = waveformIdle

    /** The drop shadow's colour: rgba(0,0,0,0.45). */
    val bannerShadow = Color(0x73000000)

    /** A direct chat's initials tile and ink — the conversation header's tile (--tint-green behind --accent). */
    val bannerTileDirect = avatarTile
    val bannerInkDirect = accent

    /** A group's initials tile and ink — Group info's avatar (--tint-orange behind --warn). */
    val bannerTileGroup = groupAvatarTile
    val bannerInkGroup = warn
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
