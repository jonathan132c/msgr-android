package app.msgr.android.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * The light variant (MSGR-25.3-ANDROID). The canvas has no light artboard, so each token is the dark token's role
 * re-derived for a light surface: near-white backgrounds, near-black text, and the lime accent darkened to a green
 * that reads as text (white ink on it as the accent fill's ink). Every text/background and control-boundary pair the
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
        accent = Color(0xFF3F6B00),
        onAccent = Color(0xFFFFFFFF),
        warn = Color(0xFFB3261E),
        warnSurface = Color(0xFFFCE8E4),
        avatarTile = Color(0xFFE3EFD0),
        onAccentMuted = Color(0xFFD9E8C2),
        // onAccent (white) at 18 % over the accent fill.
        quoteOnAccent = Color(0x2EFFFFFF),
        // text at 8 % over surface2.
        quoteOnSurface = Color(0x14111618),
        waveformIdle = Color(0xFFB6C0BC),
        // The background: a photo viewer's letterbox follows the light theme like every other screen.
        viewerBackground = Color(0xFFF5F7F4),
        // text at 55 %: a light screen dims darker than it lightens.
        scrim = Color(0x8C111618),
        timerSelectedRow = Color(0xFFEAF3DB),
        radioRingOff = Color(0xFF7A8589),
        groupAvatarTile = Color(0xFFF6E3D3),
        memberAvatarTile = Color(0xFFDCEBF5),
        memberAvatarText = Color(0xFF1F5A80),
        destructiveSurface = Color(0xFFFADAD3),
        // A step off the background, as the dark call screen sits a step below its background.
        callBackground = Color(0xFFECF0ED),
        callRemoteTile = Color(0xFFDCEBF5),
        callRemoteInitials = Color(0xFF1F5A80),
        // The surface at 80 %, behind the tiles' text labels.
        callLabelChip = Color(0xCCFFFFFF),
        onWarn = Color(0xFFFFFFFF),
        sheetScrim = Color(0x8C050708),
        menuScrim = Color(0x66050708),
        // The light accent at 45 %.
        chipMenuRing = Color(0x733F6B00),
        bannerShadow = Color(0x29000000),
    )
