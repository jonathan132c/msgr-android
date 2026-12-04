package app.msgr.android.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * The light variant (MSGR-25.3-ANDROID). The canvas has no light artboard, so each token is the dark token's role
 * re-derived for a light surface: near-white backgrounds and near-black text. The accent family is
 * design/msgr/DesignSystem.dc.html's light `.theme-root` (MSGR-27.11-ANDROID): --accent #185A98, --accent-1
 * #8CC4F7, --accent-2 #4C99E6, --on-accent #04213D, --on-accent-muted #0E2A47, --accent-soft #E1EFFC,
 * --accent-hover #154F86. Every text/background and control-boundary pair the
 * dark palette relies on is re-checked on these surfaces by MsgrColorsTest (4.5:1 text, 3:1 boundaries). Nothing stays
 * dark in this variant (AC4): the call screen and the full-screen viewers have light counterparts too.
 */
val LightPalette =
    MsgrPalette(
        isDark = false,
        background = Color(0xFFF5F7F4),
        surface = Color(0xFFFFFFFF),
        surface2 = Color(0xFFE9EEEA),
        border = Color(0xFFD5DCD8),
        text = Color(0xFF111618),
        muted = Color(0xFF5A6567),
        accent = Color(0xFF185A98),
        accent1 = Color(0xFF8CC4F7),
        accent2 = Color(0xFF4C99E6),
        accentSoft = Color(0xFFE1EFFC),
        accentHover = Color(0xFF154F86),
        onAccent = Color(0xFF04213D),
        // The warn family of design/msgr/Main.dc.html's light theme (MSGR-27.9-ANDROID); warn1/warn2 match the dark.
        warn = Color(0xFFC81E28),
        warn1 = Color(0xFFDE2D35),
        warn2 = Color(0xFFB01820),
        warnSoft = Color(0xFFFDE3E4),
        warnTint = Color(0xFFFDECEC),
        onAccentMuted = Color(0xFF0E2A47),
        // text at 8 % over surface2.
        quoteOnSurface = Color(0x14111618),
        waveformIdle = Color(0xFFB6C0BC),
        // The background: a photo viewer's letterbox follows the light theme like every other screen.
        viewerBackground = Color(0xFFF5F7F4),
        // text at 55 %: a light screen dims darker than it lightens.
        scrim = Color(0x8C111618),
        radioRingOff = Color(0xFF7A8589),
        groupAvatarTile = Color(0xFFF6E3D3),
        memberAvatarTile = Color(0xFFDCEBF5),
        memberAvatarText = Color(0xFF1F5A80),
        // A step off the background, as the dark call screen sits a step below its background.
        callBackground = Color(0xFFECF0ED),
        callRemoteTile = Color(0xFFDCEBF5),
        callRemoteInitials = Color(0xFF1F5A80),
        // The surface at 80 %, behind the tiles' text labels.
        callLabelChip = Color(0xCCFFFFFF),
        onWarn = Color(0xFFFFFFFF),
        sheetScrim = Color(0x8C050708),
        menuScrim = Color(0x66050708),
        bannerShadow = Color(0x29000000),
        // DesignSystem.dc.html's light --raised (MSGR-27.2-ANDROID).
        raised = Color(0xFFE9ECE6),
        // DesignSystem.dc.html's light --neutral-1 / --neutral-2 (MSGR-27.18-ANDROID).
        neutral1 = Color(0xFFFBFCF9),
        neutral2 = Color(0xFFE3E7DF),
    )
