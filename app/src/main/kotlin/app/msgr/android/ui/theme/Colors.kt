package app.msgr.android.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * The single source of visual values, copied from the msgr design canvas (Main artboard) so every screen is
 * built from named tokens and the set can later be swapped for design-system tokens in one place.
 * The colors live here (the dark variant) and in ColorsLight.kt (the light variant, MSGR-25.3-ANDROID), the
 * measurements in MsgrDimens.kt and the theme in Tokens.kt, split only to keep each file under the 800-line source cap.
 *
 * One palette holds every color token. [MsgrTheme] provides the palette the resolved appearance picks through
 * [LocalMsgrColors]; screens read it as `MsgrColors.<token>` (composable getters) or, where a draw lambda needs
 * the values, as one `MsgrColors.current` read hoisted into composition.
 */
// detekt LongParameterList: each parameter is one named color token; a palette is exactly that list, written out once
// per variant (DarkPalette, LightPalette), so grouping them would only nest it.
@Suppress("LongParameterList")
@Immutable
class MsgrPalette(
    /** True for the dark variant: the system bars' icon style and the few dark-only literals key off it. */
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surface2: Color,
    val border: Color,
    val text: Color,
    val muted: Color,
    /** The flat accent: text, icons, links, rings, the active tab, focus outlines and thin progress bars. */
    val accent: Color,
    /** The accent fade's top-start stop (DesignSystem.dc.html --accent-1), drawn by AccentFill.kt's brush. */
    val accent1: Color,
    /** The accent fade's bottom-end stop (--accent-2). */
    val accent2: Color,
    /** The accent's soft tint (--accent-soft): selected rows, initials tiles, the Add members pill. */
    val accentSoft: Color,
    /** The accent's pressed/hover step (--accent-hover). */
    val accentHover: Color,
    /** Text and icons on the fade (--on-accent): near-black on the dark theme's light fade, white on the light's. */
    val onAccent: Color,
    /**
     * The flat warn (--warn): destructive text and icons on normal backgrounds, e.g. the folder menu's "Delete folder"
     * (MSGR-27.9-ANDROID). Material's error colour.
     */
    val warn: Color,
    /** The warn fade's top-start stop (--warn-1, MSGR-27.9-ANDROID), drawn by WarnFill.kt's brush; both themes. */
    val warn1: Color,
    /** The warn fade's bottom-end stop (--warn-2); both themes. */
    val warn2: Color,
    /** The warn's soft tint (--warn-soft, MSGR-27.9-ANDROID): [destructiveSurface]. */
    val warnSoft: Color,
    /** The warn's faintest tint (--warn-tint, MSGR-27.9-ANDROID): [warnSurface]. */
    val warnTint: Color,
    // Conversation (MSGR-3.6-ANDROID, Conversation artboard).
    /** The meta line ("Edited · 14:02 · Read") inside an accent bubble (--on-accent-muted). */
    val onAccentMuted: Color,
    /** A quote block inside an incoming (surface2) bubble: text at 12%, the artboard's on-accent recipe inverted. */
    val quoteOnSurface: Color,
    /** The not-yet-played part of a voice-note waveform. */
    val waveformIdle: Color,
    /** Behind a full-screen photo (MSGR-5.4-ANDROID): black in the dark variant, the background in the light one. */
    val viewerBackground: Color,
    /** The dim behind the long-press message menu (MSGR-5.6-ANDROID). */
    val scrim: Color,
    /**
     * An unselected timer option's radio ring. Meets WCAG 1.4.11's 3:1 for a control's boundary on [surface]
     * (MSGR-11.26-ANDROID; re-verified on the light surfaces by MsgrColorsTest).
     */
    val radioRingOff: Color,
    // Groups (MSGR-6.2-ANDROID, Group artboard).
    /** The group's 68dp initials avatar: warm brown behind [warn] initials. */
    val groupAvatarTile: Color,
    /** Another member's 40dp initials tile, and its blue initials ("IV" on the artboard). */
    val memberAvatarTile: Color,
    val memberAvatarText: Color,
    // Calls (MSGR-8.2-ANDROID, Call artboard); the light variant re-derives them (MSGR-25.3-ANDROID).
    /** The call screen's background, darker than every other screen's. */
    val callBackground: Color,
    /** The remote participant's tile and its initials (the artboard's blue tile). */
    val callRemoteTile: Color,
    val callRemoteInitials: Color,
    /** A tile label's chip: the call background at 70 %. */
    val callLabelChip: Color,
    /** Text and icons on the warn fade (--on-warn): white in both themes (MSGR-27.9-ANDROID). */
    val onWarn: Color,
    /** The dim behind the delete sheet (dark: rgba(5,7,8,0.7)). */
    val sheetScrim: Color,
    /** The dim behind the chip's folder menu, lighter than [sheetScrim]. */
    val menuScrim: Color,
    /** The in-app banner's drop shadow colour (MSGR-19.1-ANDROID). */
    val bannerShadow: Color,
    /**
     * DesignSystem.dc.html's --raised ("Incoming bubbles, secondary buttons"): the fill an unfilled control (icon,
     * ghost and text buttons) shows while pressed (MSGR-27.2-ANDROID). Its own token, since light surface2 differs.
     */
    val raised: Color,
    /**
     * The neutral fade's top-start stop (DesignSystem.dc.html --neutral-1, MSGR-27.18-ANDROID), drawn by
     * NeutralFill.kt's brush on secondary controls, received bubbles and tappable cards.
     */
    val neutral1: Color,
    /** The neutral fade's bottom-end stop (--neutral-2). */
    val neutral2: Color,
    /**
     * The received-bubble fade's top-start stop (--recv-1, MSGR-27.14-ANDROID), drawn by RecvFill.kt's brush on
     * received text, attachment and voice-note bubbles only; its own family, apart from the neutral control fade.
     */
    val recv1: Color,
    /** The received-bubble fade's bottom-end stop (--recv-2). */
    val recv2: Color,
    /** The meta line (time, "Edited") and other secondary text on the received-bubble fade (--recv-muted). */
    val recvMuted: Color,
    /**
     * A received voice note's unplayed waveform bars on the received-bubble fade (MSGR-27.14-ANDROID): [waveformIdle]
     * nearly matches recv1/recv2, so these reach WCAG 1.4.11's 3:1 on both stops (MonochromeTokensTest).
     *
     * Dark played vs unplayed bars sit about 2.2:1 apart (the MSGR-27.14 review nit, declined in MSGR-11.220-ANDROID):
     * 3:1 from the played [accent] needs a luminance at most (L(accent) + 0.05) / 3 - 0.05, about 0.27, while 3:1 on
     * recv1 needs at least 3 * (L(recv1) + 0.05) - 0.05, about 0.35. The ceiling lies below the floor, so no value
     * meets both; the floor wins (the bars must read on the bubble) and the best reachable gap, about 2.4:1, is no
     * real gain. MonochromeTokensTest re-derives this from the committed values and goes red once it stops holding.
     */
    val recvWaveformIdle: Color,
) {
    /**
     * The warning card's background (Username artboard, MSGR-3.9-ANDROID), behind [warn] text: the warn's faintest
     * tint, the role the design system's --warn-tint names (MSGR-27.9-ANDROID).
     */
    val warnSurface: Color get() = warnTint

    /** "Leave group": the destructive button's surface, behind [warn] text: the warn's soft tint (--warn-soft). */
    val destructiveSurface: Color get() = warnSoft

    /** The header's initials tile behind accent initials: the accent's soft tint (MSGR-27.11-ANDROID). */
    val avatarTile: Color get() = accentSoft

    /** A quote block inside an accent bubble: onAccent at 12 % over the fade. */
    val quoteOnAccent: Color get() = onAccent.copy(alpha = QUOTE_ON_ACCENT_ALPHA)

    /** The selected timer row's background (MSGR-5.2-ANDROID, Timer artboard): the accent's soft tint. */
    val timerSelectedRow: Color get() = accentSoft

    /** The ring around the chip whose menu is open (MSGR-3.15-ANDROID): the flat accent at 45 %. */
    val chipMenuRing: Color get() = accent.copy(alpha = CHIP_MENU_RING_ALPHA)

    /** The selected tier card's background (Backups, MSGR-9.2-ANDROID): the selected timer row's tint. */
    val tierSelected: Color get() = timerSelectedRow

    /** A folder row's reorder handle (MSGR-3.14-ANDROID). */
    val reorderHandle: Color get() = waveformIdle

    /** Group info's "Add members" pill, a selected person's chip and the done tick's tile (MSGR-6.4-ANDROID). */
    val addMembersPill: Color get() = timerSelectedRow

    /** An unchecked row's checkbox border: [radioRingOff], for WCAG 1.4.11's 3:1. */
    val checkboxOff: Color get() = radioRingOff

    /** The typing row's shimmer (MSGR-3.16-ANDROID): muted, with a band of text sweeping across it. */
    val typingShimmerBase: Color get() = muted
    val typingShimmerHighlight: Color get() = text

    /** The in-app banner's grab handle (--line-strong). */
    val bannerHandle: Color get() = waveformIdle

    /** A direct chat's initials tile and ink — the conversation header's tile. */
    val bannerTileDirect: Color get() = avatarTile
    val bannerInkDirect: Color get() = accent

    /** A group's initials tile and ink — Group info's avatar. */
    val bannerTileGroup: Color get() = groupAvatarTile
    val bannerInkGroup: Color get() = warn

    /**
     * The username / safety-number QR tile and its modules (MSGR-25.3-ANDROID): always a light tile with dark modules
     * (a scanner needs that polarity), taken from the active variant — dark: text tile, onAccent modules as the app
     * shipped; light: surface tile, text modules.
     */
    val qrTile: Color get() = if (isDark) text else surface
    val qrModule: Color get() = if (isDark) onAccent else text

    /**
     * The story viewer's backdrop and chrome ink (MSGR-25.3-ANDROID). Dark: the StoryViewer artboard's black and
     * white; light: the background and text, so the viewer follows the light theme like every other screen.
     */
    val storyViewerBackground: Color get() = if (isDark) Color.Black else background
    val storyViewerInk: Color get() = if (isDark) Color.White else text
}

/** A quote block's onAccent alpha inside a sent bubble (the artboard's 0.12). */
private const val QUOTE_ON_ACCENT_ALPHA = 0x1F / 255f

/** The open chip menu's ring alpha (the artboard's 0.45). */
private const val CHIP_MENU_RING_ALPHA = 0x73 / 255f

/**
 * The dark variant: the canvas palette, with the monochrome accent family (MSGR-27.14-ANDROID, replacing
 * MSGR-27.11's blue): --accent #F2F4F1, --accent-1 #FFFFFF, --accent-2 #CDD3CF, --on-accent #0F1315, --on-accent-muted
 * #4A5358, --accent-soft #262E32, --accent-hover #FFFFFF; the received-bubble fade --recv-1 #4A5358, --recv-2 #3E464B,
 * --recv-muted #C3CCCB; and the warn family of
 * design/msgr/Main.dc.html (MSGR-27.9-ANDROID): --warn #FF6B6B, --on-warn #FFFFFF, --warn-soft #3A1A1C, --warn-tint
 * #2A1517, --warn-1 #DE2D35, --warn-2 #B01820.
 */
val DarkPalette =
    MsgrPalette(
        isDark = true,
        background = Color(0xFF0F1315),
        surface = Color(0xFF171C1F),
        surface2 = Color(0xFF1F262A),
        border = Color(0xFF2A3338),
        text = Color(0xFFEEF1EC),
        muted = Color(0xFF9BA7A6),
        accent = Color(0xFFF2F4F1),
        accent1 = Color(0xFFFFFFFF),
        accent2 = Color(0xFFCDD3CF),
        accentSoft = Color(0xFF262E32),
        accentHover = Color(0xFFFFFFFF),
        onAccent = Color(0xFF0F1315),
        warn = Color(0xFFFF6B6B),
        warn1 = Color(0xFFDE2D35),
        warn2 = Color(0xFFB01820),
        warnSoft = Color(0xFF3A1A1C),
        warnTint = Color(0xFF2A1517),
        onAccentMuted = Color(0xFF4A5358),
        quoteOnSurface = Color(0x1FEEF1EC),
        waveformIdle = Color(0xFF4A565B),
        viewerBackground = Color(0xFF000000),
        scrim = Color(0xB30F1315),
        // Lighter than the artboard's #4A565B (about 2.3:1 on surface): 3.5:1 on surface (MSGR-11.26-ANDROID).
        radioRingOff = Color(0xFF66737A),
        groupAvatarTile = Color(0xFF3A2A1C),
        memberAvatarTile = Color(0xFF1C2F3A),
        memberAvatarText = Color(0xFF9BD3F5),
        callBackground = Color(0xFF0A0D0E),
        callRemoteTile = Color(0xFF1C2F3A),
        callRemoteInitials = Color(0xFF9BD3F5),
        callLabelChip = Color(0xB30A0D0E),
        onWarn = Color(0xFFFFFFFF),
        sheetScrim = Color(0xB3050708),
        menuScrim = Color(0x99050708),
        bannerShadow = Color(0x73000000),
        raised = Color(0xFF1F262A),
        neutral1 = Color(0xFF283036),
        neutral2 = Color(0xFF191F22),
        recv1 = Color(0xFF4A5358),
        recv2 = Color(0xFF3E464B),
        recvMuted = Color(0xFFC3CCCB),
        // About 2.2:1 from the played accent #F2F4F1, kept (MSGR-11.220-ANDROID declined the nit):
        // 3:1 from it needs luminance <= 0.27, 3:1 on recv1 #4A5358 needs >= 0.35 (MsgrPalette.recvWaveformIdle).
        recvWaveformIdle = Color(0xFF9BA7A6),
    )

/** The palette [MsgrTheme] provides; dark outside a theme, as the app was before MSGR-25.3-ANDROID. */
val LocalMsgrColors = staticCompositionLocalOf { DarkPalette }

/**
 * The active palette's tokens, read in composition. Each getter is the provided [MsgrPalette]'s value, so a screen
 * written as `MsgrColors.surface` follows the resolved appearance without knowing about it.
 */
object MsgrColors {
    /** The whole active palette, for a draw lambda or remember block that cannot call a composable getter. */
    val current: MsgrPalette
        @Composable @ReadOnlyComposable
        get() = LocalMsgrColors.current

    val background: Color
        @Composable @ReadOnlyComposable
        get() = current.background
    val surface: Color
        @Composable @ReadOnlyComposable
        get() = current.surface
    val surface2: Color
        @Composable @ReadOnlyComposable
        get() = current.surface2
    val border: Color
        @Composable @ReadOnlyComposable
        get() = current.border
    val raised: Color
        @Composable @ReadOnlyComposable
        get() = current.raised
    val neutral1: Color
        @Composable @ReadOnlyComposable
        get() = current.neutral1
    val neutral2: Color
        @Composable @ReadOnlyComposable
        get() = current.neutral2
    val recv1: Color
        @Composable @ReadOnlyComposable
        get() = current.recv1
    val recv2: Color
        @Composable @ReadOnlyComposable
        get() = current.recv2
    val recvMuted: Color
        @Composable @ReadOnlyComposable
        get() = current.recvMuted
    val recvWaveformIdle: Color
        @Composable @ReadOnlyComposable
        get() = current.recvWaveformIdle
    val text: Color
        @Composable @ReadOnlyComposable
        get() = current.text
    val muted: Color
        @Composable @ReadOnlyComposable
        get() = current.muted
    val accent: Color
        @Composable @ReadOnlyComposable
        get() = current.accent
    val accent1: Color
        @Composable @ReadOnlyComposable
        get() = current.accent1
    val accent2: Color
        @Composable @ReadOnlyComposable
        get() = current.accent2
    val accentSoft: Color
        @Composable @ReadOnlyComposable
        get() = current.accentSoft
    val accentHover: Color
        @Composable @ReadOnlyComposable
        get() = current.accentHover
    val onAccent: Color
        @Composable @ReadOnlyComposable
        get() = current.onAccent
    val warn: Color
        @Composable @ReadOnlyComposable
        get() = current.warn
    val warn1: Color
        @Composable @ReadOnlyComposable
        get() = current.warn1
    val warn2: Color
        @Composable @ReadOnlyComposable
        get() = current.warn2
    val warnSoft: Color
        @Composable @ReadOnlyComposable
        get() = current.warnSoft
    val warnTint: Color
        @Composable @ReadOnlyComposable
        get() = current.warnTint
    val warnSurface: Color
        @Composable @ReadOnlyComposable
        get() = current.warnSurface
    val avatarTile: Color
        @Composable @ReadOnlyComposable
        get() = current.avatarTile
    val onAccentMuted: Color
        @Composable @ReadOnlyComposable
        get() = current.onAccentMuted
    val quoteOnAccent: Color
        @Composable @ReadOnlyComposable
        get() = current.quoteOnAccent
    val quoteOnSurface: Color
        @Composable @ReadOnlyComposable
        get() = current.quoteOnSurface
    val waveformIdle: Color
        @Composable @ReadOnlyComposable
        get() = current.waveformIdle
    val viewerBackground: Color
        @Composable @ReadOnlyComposable
        get() = current.viewerBackground
    val scrim: Color
        @Composable @ReadOnlyComposable
        get() = current.scrim
    val timerSelectedRow: Color
        @Composable @ReadOnlyComposable
        get() = current.timerSelectedRow
    val radioRingOff: Color
        @Composable @ReadOnlyComposable
        get() = current.radioRingOff
    val groupAvatarTile: Color
        @Composable @ReadOnlyComposable
        get() = current.groupAvatarTile
    val memberAvatarTile: Color
        @Composable @ReadOnlyComposable
        get() = current.memberAvatarTile
    val memberAvatarText: Color
        @Composable @ReadOnlyComposable
        get() = current.memberAvatarText
    val destructiveSurface: Color
        @Composable @ReadOnlyComposable
        get() = current.destructiveSurface
    val callBackground: Color
        @Composable @ReadOnlyComposable
        get() = current.callBackground
    val callRemoteTile: Color
        @Composable @ReadOnlyComposable
        get() = current.callRemoteTile
    val callRemoteInitials: Color
        @Composable @ReadOnlyComposable
        get() = current.callRemoteInitials
    val callLabelChip: Color
        @Composable @ReadOnlyComposable
        get() = current.callLabelChip
    val onWarn: Color
        @Composable @ReadOnlyComposable
        get() = current.onWarn
    val tierSelected: Color
        @Composable @ReadOnlyComposable
        get() = current.tierSelected
    val reorderHandle: Color
        @Composable @ReadOnlyComposable
        get() = current.reorderHandle
    val sheetScrim: Color
        @Composable @ReadOnlyComposable
        get() = current.sheetScrim
    val menuScrim: Color
        @Composable @ReadOnlyComposable
        get() = current.menuScrim
    val chipMenuRing: Color
        @Composable @ReadOnlyComposable
        get() = current.chipMenuRing
    val addMembersPill: Color
        @Composable @ReadOnlyComposable
        get() = current.addMembersPill
    val checkboxOff: Color
        @Composable @ReadOnlyComposable
        get() = current.checkboxOff
    val typingShimmerBase: Color
        @Composable @ReadOnlyComposable
        get() = current.typingShimmerBase
    val typingShimmerHighlight: Color
        @Composable @ReadOnlyComposable
        get() = current.typingShimmerHighlight
    val bannerHandle: Color
        @Composable @ReadOnlyComposable
        get() = current.bannerHandle
    val bannerShadow: Color
        @Composable @ReadOnlyComposable
        get() = current.bannerShadow
    val bannerTileDirect: Color
        @Composable @ReadOnlyComposable
        get() = current.bannerTileDirect
    val bannerInkDirect: Color
        @Composable @ReadOnlyComposable
        get() = current.bannerInkDirect
    val bannerTileGroup: Color
        @Composable @ReadOnlyComposable
        get() = current.bannerTileGroup
    val bannerInkGroup: Color
        @Composable @ReadOnlyComposable
        get() = current.bannerInkGroup
    val qrTile: Color
        @Composable @ReadOnlyComposable
        get() = current.qrTile
    val qrModule: Color
        @Composable @ReadOnlyComposable
        get() = current.qrModule
}

/**
 * The privacy switch's colors (MSGR-3.8-ANDROID, Privacy artboard), all from the active palette: the accent fade
 * track (AccentFill.kt's brush, MSGR-27.11-ANDROID) with an onAccent knob when on, a border track with a muted knob
 * when off.
 */
object MsgrSwitchColors {
    val trackOff: Color
        @Composable @ReadOnlyComposable
        get() = MsgrColors.border
    val knobOn: Color
        @Composable @ReadOnlyComposable
        get() = MsgrColors.onAccent
    val knobOff: Color
        @Composable @ReadOnlyComposable
        get() = MsgrColors.muted
}
