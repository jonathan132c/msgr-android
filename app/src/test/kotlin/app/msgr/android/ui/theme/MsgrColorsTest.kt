package app.msgr.android.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import app.msgr.android.ui.username.qrShareColors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MsgrColorsTest {
    // The canvas palette, verbatim from the ticket. A token drifting from the design must turn this red. Since
    // MSGR-25.3-ANDROID it is the dark variant, which must not shift by a byte.
    private val expected =
        linkedMapOf(
            "background" to (DarkPalette.background to 0xFF0F1315),
            "surface" to (DarkPalette.surface to 0xFF171C1F),
            "surface2" to (DarkPalette.surface2 to 0xFF1F262A),
            "border" to (DarkPalette.border to 0xFF2A3338),
            "text" to (DarkPalette.text to 0xFFEEF1EC),
            "muted" to (DarkPalette.muted to 0xFF9BA7A6),
            // MSGR-27.14-ANDROID: the monochrome accent replaced MSGR-27.11's blue (which replaced the canvas lime).
            "accent" to (DarkPalette.accent to 0xFFF2F4F1),
            "onAccent" to (DarkPalette.onAccent to 0xFF0F1315),
            // MSGR-27.9-ANDROID: the brighter red of Main.dc.html replaced the canvas coral #FFB199.
            "warn" to (DarkPalette.warn to 0xFFFF6B6B),
            // The Username artboard's warning card (MSGR-3.9-ANDROID); --warn-tint since MSGR-27.9 (was #2A1A14).
            "warnSurface" to (DarkPalette.warnSurface to 0xFF2A1517),
        )

    @Test
    fun `the Conversation artboard's colors are tokens, byte for byte`() {
        // The tile is the accent-soft tint, the meta on the fade onAccentMuted, the quote block onAccent at 0.12
        // (MSGR-27.11-ANDROID); #4A565B idle waveform.
        val conversation =
            mapOf(
                "avatarTile" to (DarkPalette.avatarTile to 0xFF262E32L),
                "onAccentMuted" to (DarkPalette.onAccentMuted to 0xFF4A5358L),
                "quoteOnAccent" to (DarkPalette.quoteOnAccent to 0x1F0F1315L),
                "waveformIdle" to (DarkPalette.waveformIdle to 0xFF4A565BL),
                // MSGR-5.4-ANDROID: the view-once viewer's full black backdrop.
                "viewerBackground" to (DarkPalette.viewerBackground to 0xFF000000L),
            )
        conversation.forEach { (name, pair) ->
            val actual = pair.first.toArgb().toLong() and 0xFFFFFFFFL
            assertEquals(pair.second, actual, "DarkPalette.$name is 0x${actual.toString(16).uppercase()}")
        }
    }

    /**
     * MSGR-11.26-ANDROID: the unselected radio ring is the only boundary of an unselected timer option, so it must
     * reach WCAG 1.4.11's 3:1 non-text contrast against the option card it is drawn on.
     */
    @Test
    fun `the unselected radio ring has at least 3 to 1 contrast against the option card`() {
        val ratio = contrast(DarkPalette.radioRingOff, DarkPalette.surface)

        assertTrue(ratio >= 3.0, "radioRingOff on surface is $ratio:1")
    }

    @Test
    fun `the contrast formula matches WCAG's own reference pairs`() {
        assertEquals(21.0, contrast(Color.White, Color.Black), 0.01, "white on black")
        assertEquals(2.27, contrast(Color(0xFF4A565B), DarkPalette.surface), 0.01, "the artboard ring on surface")
    }

    @Test
    fun `all ten canvas colors are tokens`() {
        assertEquals(10, expected.size, "palette entries: ${expected.keys}")
    }

    @Test
    fun `every dark palette value equals its canvas hex byte for byte`() {
        expected.forEach { (name, pair) ->
            val (color, hex) = pair
            val actual = color.toArgb().toLong() and 0xFFFFFFFFL
            assertEquals(hex, actual, "DarkPalette.$name is 0x${actual.toString(16).uppercase()}")
        }
    }

    @Test
    fun `every dark palette value equals the Color built from its canvas hex`() {
        expected.forEach { (name, pair) ->
            val color: Color = pair.first
            assertEquals(Color(pair.second), color, "DarkPalette.$name is $color")
        }
    }

    // MSGR-25.3-ANDROID: the light variant.

    @Test
    fun `the variants say which they are and only the light one differs`() {
        assertTrue(DarkPalette.isDark, "DarkPalette.isDark")
        assertFalse(LightPalette.isDark, "LightPalette.isDark")
        assertTrue(
            luminance(LightPalette.background) > luminance(DarkPalette.text),
            "light background ${LightPalette.background} is not lighter than the dark text",
        )
    }

    @Test
    fun `the light palette's text reaches 4 point 5 to 1 on every light surface`() {
        // WCAG 1.4.3: body text (text, muted, accent links/labels, warn) on the backgrounds it is drawn over.
        val surfaces = mapOf("background" to LightPalette.background, "surface" to LightPalette.surface)
        val inks =
            mapOf(
                "text" to LightPalette.text,
                "muted" to LightPalette.muted,
                "accent" to LightPalette.accent,
                "warn" to LightPalette.warn,
                "memberAvatarText" to LightPalette.memberAvatarText,
            )
        surfaces.forEach { (surfaceName, surface) ->
            inks.forEach { (inkName, ink) ->
                val ratio = contrast(ink, surface)
                assertTrue(ratio >= TEXT_CONTRAST, "light $inkName on $surfaceName is $ratio:1")
            }
        }
        // An incoming bubble: text and muted meta on surface2.
        listOf("text" to LightPalette.text, "muted" to LightPalette.muted).forEach { (name, ink) ->
            val ratio = contrast(ink, LightPalette.surface2)
            assertTrue(ratio >= TEXT_CONTRAST, "light $name on surface2 is $ratio:1")
        }
    }

    @Test
    fun `the light palette's filled pairs reach 4 point 5 to 1`() {
        val pairs =
            mapOf(
                "onWarn on warn" to (LightPalette.onWarn to LightPalette.warn),
                "warn on warnSurface" to (LightPalette.warn to LightPalette.warnSurface),
                "warn on destructiveSurface" to (LightPalette.warn to LightPalette.destructiveSurface),
                "accent on avatarTile" to (LightPalette.accent to LightPalette.avatarTile),
                "warn on groupAvatarTile" to (LightPalette.warn to LightPalette.groupAvatarTile),
                "memberAvatarText on its tile" to (LightPalette.memberAvatarText to LightPalette.memberAvatarTile),
                "accent on timerSelectedRow" to (LightPalette.accent to LightPalette.timerSelectedRow),
            )
        pairs.forEach { (name, pair) ->
            val ratio = contrast(pair.first, pair.second)
            assertTrue(ratio >= TEXT_CONTRAST, "light $name is $ratio:1")
        }
    }

    /**
     * MSGR-11.26-ANDROID's 3:1 was reasoned on the dark surface; a control boundary must keep it on the light ones
     * (radioRingOff, and checkboxOff, its alias).
     */
    @Test
    fun `the light radio ring and checkbox reach 3 to 1 on the light surfaces`() {
        listOf("surface" to LightPalette.surface, "surface2" to LightPalette.surface2).forEach { (name, surface) ->
            assertTrue(
                contrast(LightPalette.radioRingOff, surface) >= CONTROL_CONTRAST,
                "light radioRingOff on $name is ${contrast(LightPalette.radioRingOff, surface)}:1",
            )
            assertTrue(
                contrast(LightPalette.checkboxOff, surface) >= CONTROL_CONTRAST,
                "light checkboxOff on $name is ${contrast(LightPalette.checkboxOff, surface)}:1",
            )
        }
    }

    /** The pre-fix half: the dark tokens dropped onto a light surface fail the same checks the light ones pass. */
    @Test
    fun `the dark tokens on a light surface fail the light checks`() {
        assertTrue(
            contrast(DarkPalette.text, LightPalette.surface) < TEXT_CONTRAST,
            "dark text on the light surface is ${contrast(DarkPalette.text, LightPalette.surface)}:1",
        )
        assertTrue(
            contrast(DarkPalette.accent, LightPalette.surface) < TEXT_CONTRAST,
            "dark accent on the light surface is ${contrast(DarkPalette.accent, LightPalette.surface)}:1",
        )
        assertTrue(
            contrast(DarkPalette.muted, LightPalette.surface) < TEXT_CONTRAST,
            "dark muted on the light surface is ${contrast(DarkPalette.muted, LightPalette.surface)}:1",
        )
    }

    @Test
    fun `the light quote blocks stay visible on their bubbles`() {
        // A translucent block must actually change the bubble it sits on, or the quote has no edge.
        val onSurface = LightPalette.quoteOnSurface.compositeOver(LightPalette.surface2)
        // A sent bubble is the fade (MSGR-27.11-ANDROID): the block must mark both of its stops.
        val onAccent1 = LightPalette.quoteOnAccent.compositeOver(LightPalette.accent1)
        val onAccent2 = LightPalette.quoteOnAccent.compositeOver(LightPalette.accent2)
        assertTrue(onSurface != LightPalette.surface2, "quoteOnSurface leaves surface2 unchanged")
        assertTrue(onAccent1 != LightPalette.accent1, "quoteOnAccent leaves accent1 unchanged")
        assertTrue(onAccent2 != LightPalette.accent2, "quoteOnAccent leaves accent2 unchanged")
    }

    // MSGR-27.11-ANDROID: the accent family and its fade (monochrome values since MSGR-27.14-ANDROID).

    /** AC6: every accent-family token equals the design's hex (MSGR-27.14-ANDROID's monochrome set), in both themes. */
    @Test
    fun `every accent family token equals its design system hex in both themes`() {
        val spec =
            linkedMapOf(
                "dark accent" to (DarkPalette.accent to 0xFFF2F4F1L),
                "dark accent1" to (DarkPalette.accent1 to 0xFFFFFFFFL),
                "dark accent2" to (DarkPalette.accent2 to 0xFFCDD3CFL),
                "dark onAccent" to (DarkPalette.onAccent to 0xFF0F1315L),
                "dark onAccentMuted" to (DarkPalette.onAccentMuted to 0xFF4A5358L),
                "dark accentSoft" to (DarkPalette.accentSoft to 0xFF262E32L),
                "dark accentHover" to (DarkPalette.accentHover to 0xFFFFFFFFL),
                "light accent" to (LightPalette.accent to 0xFF141A16L),
                "light accent1" to (LightPalette.accent1 to 0xFF2E3539L),
                "light accent2" to (LightPalette.accent2 to 0xFF0B0F11L),
                "light onAccent" to (LightPalette.onAccent to 0xFFFFFFFFL),
                "light onAccentMuted" to (LightPalette.onAccentMuted to 0xFFC9CFCBL),
                "light accentSoft" to (LightPalette.accentSoft to 0xFFE2E6DFL),
                "light accentHover" to (LightPalette.accentHover to 0xFF000000L),
            )
        spec.forEach { (name, pair) ->
            val actual = pair.first.toArgb().toLong() and 0xFFFFFFFFL
            assertEquals(pair.second, actual, "$name is 0x${actual.toString(16).uppercase()}")
        }
    }

    /**
     * MSGR-27.2-ANDROID: the raised token an unfilled control shows while pressed equals DesignSystem.dc.html's
     * --raised in both themes (its own token: light surface2 is a different grey), and text and muted ink stay legible
     * on it (the design's "muted on raised" 6.2 / 5.0).
     */
    @Test
    fun `the raised token equals its design system hex and keeps text legible in both themes`() {
        assertEquals(0xFF1F262AL, DarkPalette.raised.toArgb().toLong() and 0xFFFFFFFFL, "dark raised")
        assertEquals(0xFFE9ECE6L, LightPalette.raised.toArgb().toLong() and 0xFFFFFFFFL, "light raised")
        listOf(DarkPalette, LightPalette).forEach { palette ->
            val name = if (palette.isDark) "dark" else "light"
            val muted = contrast(palette.muted, palette.raised)
            val text = contrast(palette.text, palette.raised)
            assertTrue(muted >= TEXT_CONTRAST, "$name muted on raised is $muted:1")
            assertTrue(text >= TEXT_CONTRAST, "$name text on raised is $text:1")
        }
    }

    /**
     * MSGR-27.18-ANDROID AC2: the neutral fade's stops equal DesignSystem.dc.html's --neutral-1/--neutral-2 in both
     * themes, and primary and muted text reach 4.5:1 on each stop, so text anywhere on the fade is legible.
     */
    @Test
    fun `the neutral fade stops equal their design hexes and text and muted reach 4 point 5 to 1 on both`() {
        assertEquals(0xFF283036L, DarkPalette.neutral1.toArgb().toLong() and 0xFFFFFFFFL, "dark neutral1")
        assertEquals(0xFF191F22L, DarkPalette.neutral2.toArgb().toLong() and 0xFFFFFFFFL, "dark neutral2")
        assertEquals(0xFFFBFCF9L, LightPalette.neutral1.toArgb().toLong() and 0xFFFFFFFFL, "light neutral1")
        assertEquals(0xFFE3E7DFL, LightPalette.neutral2.toArgb().toLong() and 0xFFFFFFFFL, "light neutral2")
        listOf(DarkPalette, LightPalette).forEach { palette ->
            val name = if (palette.isDark) "dark" else "light"
            val stops = mapOf("neutral1" to palette.neutral1, "neutral2" to palette.neutral2)
            val inks = mapOf("text" to palette.text, "muted" to palette.muted)
            stops.forEach { (stop, fill) ->
                inks.forEach { (ink, color) ->
                    val ratio = contrast(color, fill)
                    assertTrue(ratio >= TEXT_CONTRAST, "$name $ink on $stop is $ratio:1")
                }
            }
        }
    }

    /** AC3: the old soft tints and alpha variants now derive from the blue family, so no green value survives. */
    @Test
    fun `the derived accent tints follow the blue family in both themes`() {
        listOf(DarkPalette, LightPalette).forEach { palette ->
            val name = if (palette.isDark) "dark" else "light"
            assertEquals(palette.accentSoft, palette.avatarTile, "$name avatarTile")
            assertEquals(palette.accentSoft, palette.timerSelectedRow, "$name timerSelectedRow")
            assertEquals(palette.accentSoft, palette.tierSelected, "$name tierSelected")
            assertEquals(palette.accent.copy(alpha = 0x73 / 255f), palette.chipMenuRing, "$name chipMenuRing")
            assertEquals(palette.onAccent.copy(alpha = 0x1F / 255f), palette.quoteOnAccent, "$name quoteOnAccent")
        }
    }

    /** AC2: ink on both fade stops, and the flat accent on the background, reach 4.5:1 in both themes. */
    @Test
    fun `onAccent and onAccentMuted on both fade stops and accent on the background reach 4 point 5 to 1`() {
        listOf(DarkPalette, LightPalette).forEach { palette ->
            val name = if (palette.isDark) "dark" else "light"
            val pairs =
                mapOf(
                    "onAccent on accent1" to (palette.onAccent to palette.accent1),
                    "onAccent on accent2" to (palette.onAccent to palette.accent2),
                    "onAccentMuted on accent1" to (palette.onAccentMuted to palette.accent1),
                    "onAccentMuted on accent2" to (palette.onAccentMuted to palette.accent2),
                    "accent on background" to (palette.accent to palette.background),
                )
            pairs.forEach { (pairName, pair) ->
                val ratio = contrast(pair.first, pair.second)
                assertTrue(ratio >= TEXT_CONTRAST, "$name $pairName is $ratio:1")
            }
        }
    }

    /**
     * The QR card's "Share link" button draws its own pair over the fade; the deleted onAccent/accent light pair was
     * its only check, so the pair the button actually renders is checked here in both themes.
     */
    @Test
    fun `the QR card's Share label reaches 4 point 5 to 1 on its button in both themes`() {
        listOf(DarkPalette, LightPalette).forEach { palette ->
            val name = if (palette.isDark) "dark" else "light"
            val share = qrShareColors(palette)
            val ratio = contrast(share.label, share.container)
            assertTrue(ratio >= TEXT_CONTRAST, "$name Share label ${share.label} on ${share.container} is $ratio:1")
        }
    }

    /**
     * AC2's failure boundary: an ink of the wrong polarity fails on the fade, so the matrix is live. Since
     * MSGR-27.14-ANDROID the light fade is dark (white ink), so MSGR-27.11's navy light ink #04213D fails.
     */
    @Test
    fun `the retired navy light ink fails on the light fade`() {
        val ratio = contrast(Color(0xFF04213D), LightPalette.accent1)
        assertTrue(ratio < TEXT_CONTRAST, "navy #04213D on light accent1 is $ratio:1")
    }

    /** AC6: Material's scheme maps primary to the flat accent and onPrimary to onAccent in both themes. */
    @Test
    fun `the Material scheme's primary is accent and onPrimary is onAccent in both themes`() {
        listOf(DarkPalette, LightPalette).forEach { palette ->
            val name = if (palette.isDark) "dark" else "light"
            val scheme = materialColorScheme(palette)
            assertEquals(palette.accent, scheme.primary, "$name primary is ${scheme.primary}")
            assertEquals(palette.onAccent, scheme.onPrimary, "$name onPrimary is ${scheme.onPrimary}")
        }
    }

    /**
     * AC4: no surface stays dark in light mode — the call screen, the photo viewers and the story viewer, once
     * always dark, take light backgrounds from the light variant. Red against the always-dark values (each is the
     * dark token, luminance well under 0.5).
     */
    @Test
    fun `the call, viewer and story viewer backgrounds are light in the light variant`() {
        mapOf(
            "viewerBackground" to LightPalette.viewerBackground,
            "callBackground" to LightPalette.callBackground,
            "callRemoteTile" to LightPalette.callRemoteTile,
            "callLabelChip" to LightPalette.callLabelChip.compositeOver(LightPalette.callBackground),
            "storyViewerBackground" to LightPalette.storyViewerBackground,
            "qrTile" to LightPalette.qrTile,
        ).forEach { (name, color) ->
            val luminance = luminance(color)
            assertTrue(luminance > LIGHT_LUMINANCE, "LightPalette.$name $color has luminance $luminance")
        }
        mapOf(
            "viewerBackground" to DarkPalette.viewerBackground,
            "callBackground" to DarkPalette.callBackground,
            "storyViewerBackground" to DarkPalette.storyViewerBackground,
        ).forEach { (name, color) ->
            assertTrue(luminance(color) < LIGHT_LUMINANCE, "DarkPalette.$name $color is not dark")
        }
    }

    @Test
    fun `the light call and viewer inks reach 4 point 5 to 1 on their light backgrounds`() {
        val pairs =
            mapOf(
                "text on callBackground" to (LightPalette.text to LightPalette.callBackground),
                "accent on callBackground" to (LightPalette.accent to LightPalette.callBackground),
                "callRemoteInitials on callRemoteTile" to
                    (LightPalette.callRemoteInitials to LightPalette.callRemoteTile),
                "text on callLabelChip" to
                    (LightPalette.text to LightPalette.callLabelChip.compositeOver(LightPalette.callBackground)),
                "text on viewerBackground" to (LightPalette.text to LightPalette.viewerBackground),
                "storyViewerInk on storyViewerBackground" to
                    (LightPalette.storyViewerInk to LightPalette.storyViewerBackground),
            )
        pairs.forEach { (name, pair) ->
            val ratio = contrast(pair.first, pair.second)
            assertTrue(ratio >= TEXT_CONTRAST, "light $name is $ratio:1")
        }
    }

    @Test
    fun `the QR tile is light with dark modules in both variants, and the dark pair is unchanged`() {
        listOf(DarkPalette, LightPalette).forEach { palette ->
            assertTrue(
                luminance(palette.qrTile) > luminance(palette.qrModule),
                "isDark=${palette.isDark}: tile ${palette.qrTile} is not lighter than modules ${palette.qrModule}",
            )
            val ratio = contrast(palette.qrTile, palette.qrModule)
            assertTrue(ratio >= TEXT_CONTRAST, "isDark=${palette.isDark}: QR tile/modules are $ratio:1")
        }
        assertEquals(DarkPalette.text, DarkPalette.qrTile, "dark QR tile")
        assertEquals(DarkPalette.onAccent, DarkPalette.qrModule, "dark QR modules")
    }

    @Test
    fun `the story viewer draws the artboard in dark and legible theme colours in light`() {
        val dark = StoryViewerColors(DarkPalette)
        assertEquals(Color.Black, dark.background, "dark viewer background")
        assertEquals(Color.White, dark.ink, "dark viewer ink")
        assertEquals(Color.Black.copy(alpha = 0.55f), dark.scrim, "dark header scrim")
        assertEquals(Color.White.copy(alpha = 0.70f), dark.caption, "dark caption")

        val light = StoryViewerColors(LightPalette)
        assertEquals(LightPalette.background, light.background, "light viewer background")
        assertEquals(LightPalette.text, light.ink, "light viewer ink")
        mapOf(
            "subtitle" to light.subtitle,
            "caption" to light.caption,
            "replyPlaceholder" to light.replyPlaceholder,
        ).forEach { (name, ink) ->
            val ratio = contrast(ink.compositeOver(light.background), light.background)
            assertTrue(ratio >= TEXT_CONTRAST, "light viewer $name is $ratio:1")
        }
        // The header over a black photo: the light scrim lifts it enough for the dark ink.
        val overBlackPhoto = light.scrim.compositeOver(Color.Black)
        val ratio = contrast(light.ink, overBlackPhoto)
        assertTrue(ratio >= TEXT_CONTRAST, "light header ink over a black photo is $ratio:1")
    }

    @Test
    fun `the story viewer header stays legible over every text story colour in both themes`() {
        // A photo/video story's header keeps the theme's chrome (its scrim lifts a dark photo, checked above).
        assertEquals(LightPalette.text, StoryViewerDimens.headerColors(dark = false, overTextStory = false).ink)
        listOf(DarkPalette, LightPalette).forEach { palette ->
            val header = StoryViewerDimens.headerColors(palette.isDark, overTextStory = true)
            TEXT_STORY_BACKGROUNDS.forEach { argb ->
                // The bare story colour: where the header row sits, the scrim has nearly faded out.
                val ratio = contrast(header.ink, Color(argb))
                val hex = Integer.toHexString(argb.toInt())
                assertTrue(ratio >= TEXT_CONTRAST, "isDark=${palette.isDark}: header ink over #$hex is $ratio:1")
            }
        }
    }

    @Test
    fun `the story viewer's status-bar icons are light exactly when its header chrome is the dark variant`() {
        // MSGR-11.188-ANDROID: the icon rule cannot drift from the header rule beside it.
        val darkVariant = StoryViewerDimens.headerColors(dark = true, overTextStory = false)
        listOf(false, true).forEach { dark ->
            listOf(false, true).forEach { overTextStory ->
                val light = StoryViewerDimens.lightStatusBarIcons(dark, overTextStory)
                val darkHeader = StoryViewerDimens.headerColors(dark, overTextStory) === darkVariant
                assertEquals(darkHeader, light, "dark=$dark overTextStory=$overTextStory: light icons $light")
            }
        }
        assertFalse(StoryViewerDimens.lightStatusBarIcons(dark = false, overTextStory = false), "light theme photo")
        assertTrue(StoryViewerDimens.lightStatusBarIcons(dark = false, overTextStory = true), "light theme text story")
    }

    @Test
    fun `paletteFor picks the variant for a resolved appearance`() {
        assertTrue(paletteFor(dark = true) === DarkPalette, "paletteFor(true)")
        assertTrue(paletteFor(dark = false) === LightPalette, "paletteFor(false)")
    }

    /** WCAG 2.x contrast ratio from sRGB relative luminance. */
    private fun contrast(
        a: Color,
        b: Color,
    ): Double {
        val (dark, light) = listOf(luminance(a), luminance(b)).sorted()
        return (light + LUMINANCE_FLARE) / (dark + LUMINANCE_FLARE)
    }

    private fun luminance(color: Color): Double {
        fun channel(c: Float): Double = if (c <= 0.04045f) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
        return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
    }

    private companion object {
        /** WCAG's 0.05 added to both luminances (ambient flare). */
        const val LUMINANCE_FLARE = 0.05

        /** WCAG 1.4.3 (body text) and 1.4.11 (control boundaries). */
        const val TEXT_CONTRAST = 4.5
        const val CONTROL_CONTRAST = 3.0

        /** A relative luminance above this reads as a light surface (DarkPalette.text, the dark ink, is ~0.86). */
        const val LIGHT_LUMINANCE = 0.5

        /** core Content.kt's six text-story colours (StoryJson accepts only these). */
        val TEXT_STORY_BACKGROUNDS =
            listOf(0xFF3E6B14, 0xFF1F5F8B, 0xFF6B3FA0, 0xFFB4532A, 0xFF1C2226, 0xFFA8325E)
    }
}
