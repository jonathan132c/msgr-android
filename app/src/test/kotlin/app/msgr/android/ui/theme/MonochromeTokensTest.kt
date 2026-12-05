package app.msgr.android.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * MSGR-27.14-ANDROID: the monochrome accent family and the grey received-bubble fade. Pure JVM, so the contrast matrix
 * is computed from the committed token values themselves (it cannot drift from what ships), the received-bubble style
 * is read from the conversation sources, and the sweep reads every file under app/src/main and core/src/main.
 */
class MonochromeTokensTest {
    private val palettes = listOf(DarkPalette, LightPalette)

    private fun name(palette: MsgrPalette) = if (palette.isDark) "dark" else "light"

    private fun argb(color: Color): Long = color.toArgb().toLong() and 0xFFFFFFFFL

    // The ticket's token values, byte for byte.

    @Test
    fun `the accent family and the received-bubble tokens equal the ticket's hexes in both themes`() {
        val spec =
            linkedMapOf(
                "dark accent" to (DarkPalette.accent to 0xFFF2F4F1L),
                "dark accent1" to (DarkPalette.accent1 to 0xFFFFFFFFL),
                "dark accent2" to (DarkPalette.accent2 to 0xFFCDD3CFL),
                "dark onAccent" to (DarkPalette.onAccent to 0xFF0F1315L),
                "dark onAccentMuted" to (DarkPalette.onAccentMuted to 0xFF4A5358L),
                "dark accentSoft" to (DarkPalette.accentSoft to 0xFF262E32L),
                "dark accentHover" to (DarkPalette.accentHover to 0xFFFFFFFFL),
                "dark recv1" to (DarkPalette.recv1 to 0xFF4A5358L),
                "dark recv2" to (DarkPalette.recv2 to 0xFF3E464BL),
                "dark recvMuted" to (DarkPalette.recvMuted to 0xFFC3CCCBL),
                "dark recvWaveformIdle" to (DarkPalette.recvWaveformIdle to 0xFF9BA7A6L),
                "light accent" to (LightPalette.accent to 0xFF141A16L),
                "light accent1" to (LightPalette.accent1 to 0xFF2E3539L),
                "light accent2" to (LightPalette.accent2 to 0xFF0B0F11L),
                "light onAccent" to (LightPalette.onAccent to 0xFFFFFFFFL),
                "light onAccentMuted" to (LightPalette.onAccentMuted to 0xFFC9CFCBL),
                "light accentSoft" to (LightPalette.accentSoft to 0xFFE2E6DFL),
                "light accentHover" to (LightPalette.accentHover to 0xFF000000L),
                "light recv1" to (LightPalette.recv1 to 0xFFE4E8E1L),
                "light recv2" to (LightPalette.recv2 to 0xFFD5DAD3L),
                "light recvMuted" to (LightPalette.recvMuted to 0xFF4A5451L),
                "light recvWaveformIdle" to (LightPalette.recvWaveformIdle to 0xFF6B7678L),
            )
        spec.forEach { (token, pair) ->
            val actual = argb(pair.first)
            assertEquals(pair.second, actual, "$token is 0x${actual.toString(16).uppercase()}")
        }
    }

    // AC3: the WCAG matrix, both themes, from the committed values.

    @Test
    fun `onAccent reaches 12 to 1 on both accent fade stops`() {
        palettes.forEach { p ->
            assertAtLeast("${name(p)} onAccent on accent1", p.onAccent, p.accent1, ON_ACCENT_CONTRAST)
            assertAtLeast("${name(p)} onAccent on accent2", p.onAccent, p.accent2, ON_ACCENT_CONTRAST)
        }
    }

    @Test
    fun `onAccentMuted reaches 4 point 5 to 1 on both accent fade stops`() {
        palettes.forEach { p ->
            assertAtLeast("${name(p)} onAccentMuted on accent1", p.onAccentMuted, p.accent1, TEXT_CONTRAST)
            assertAtLeast("${name(p)} onAccentMuted on accent2", p.onAccentMuted, p.accent2, TEXT_CONTRAST)
        }
    }

    @Test
    fun `recvMuted reaches 4 point 5 to 1 on both received-bubble stops`() {
        palettes.forEach { p ->
            assertAtLeast("${name(p)} recvMuted on recv1", p.recvMuted, p.recv1, TEXT_CONTRAST)
            assertAtLeast("${name(p)} recvMuted on recv2", p.recvMuted, p.recv2, TEXT_CONTRAST)
        }
    }

    @Test
    fun `a received voice note's unplayed waveform bars reach 3 to 1 on both received-bubble stops`() {
        palettes.forEach { p ->
            assertAtLeast("${name(p)} recvWaveformIdle on recv1", p.recvWaveformIdle, p.recv1, GRAPHIC_CONTRAST)
            assertAtLeast("${name(p)} recvWaveformIdle on recv2", p.recvWaveformIdle, p.recv2, GRAPHIC_CONTRAST)
        }
    }

    // MSGR-11.220-ANDROID: the dark played-vs-unplayed nit, declined in Colors.kt. Red the day it becomes addressable.

    @Test
    fun `no dark recvWaveformIdle can reach 3 to 1 from the played accent and on the recv stops at once`() {
        val p = DarkPalette
        // Darkest luminance still 3:1 below the accent, and the lightest one still 3:1 above the received stops.
        val ceiling = (luminance(p.accent) + LUMINANCE_FLARE) / GRAPHIC_CONTRAST - LUMINANCE_FLARE
        val floor =
            GRAPHIC_CONTRAST * (maxOf(luminance(p.recv1), luminance(p.recv2)) + LUMINANCE_FLARE) - LUMINANCE_FLARE
        assertTrue(
            ceiling < floor,
            "3:1-from-accent ceiling %.4f is not below the 3:1-on-recv floor %.4f: the nit is addressable".format(
                ceiling,
                floor,
            ),
        )
        val idle = luminance(p.recvWaveformIdle)
        assertTrue(idle >= floor, "dark recvWaveformIdle luminance %.4f is below the floor %.4f".format(idle, floor))
        val separation = contrast(p.accent, p.recvWaveformIdle)
        assertTrue(
            separation < GRAPHIC_CONTRAST,
            "dark played vs unplayed bars are %.2f:1; the declined nit no longer applies".format(separation),
        )
    }

    @Test
    fun `the flat accent reaches 4 point 5 to 1 on the theme background`() {
        palettes.forEach { p ->
            assertAtLeast("${name(p)} accent on background", p.accent, p.background, TEXT_CONTRAST)
        }
    }

    @Test
    fun `body text reaches 4 point 5 to 1 on both received-bubble stops`() {
        palettes.forEach { p ->
            assertAtLeast("${name(p)} text on recv1", p.text, p.recv1, TEXT_CONTRAST)
            assertAtLeast("${name(p)} text on recv2", p.text, p.recv2, TEXT_CONTRAST)
        }
    }

    // AC2: the received-bubble style references the recv tokens, never the neutral fade.

    @Test
    fun `the received-bubble fade is the recv stops and not the neutral fade's`() {
        palettes.forEach { p ->
            assertEquals(listOf(p.recv1, p.recv2), recvFillStops(p), "${name(p)} recv stops")
            assertTrue(recvFillStops(p) != neutralFillStops(p), "${name(p)} recv stops equal the neutral stops")
        }
    }

    @Test
    fun `the received bubble styles reference recv1, recv2 and recvMuted and none of the neutral fade tokens`() {
        val conversation = File(repoRoot(), CONVERSATION_DIR)
        RECEIVED_STYLE.forEach { (file, rules) ->
            val source = File(conversation, file).readText()
            NEUTRAL_TOKENS.forEach { token ->
                assertTrue(!Regex("\\b$token\\b").containsMatchIn(source), "$file references the neutral fade's $token")
            }
            rules.forEach { (rule, expected) ->
                val match = Regex(rule).find(source)
                assertTrue(match != null, "$file: no received-bubble site matches /$rule/")
                val actual = checkNotNull(match).groupValues[1]
                assertEquals(expected, actual, "$file: the received bubble's ${rule.take(RULE_PREVIEW)}… picks $actual")
            }
        }
        // recvFillBrush draws exactly recv1 → recv2 (checked above), so these call sites reference recv1 and recv2.
        val recvFill = File(repoRoot(), "$THEME_DIR/RecvFill.kt").readText()
        assertTrue(recvFill.contains("palette.recv1") && recvFill.contains("palette.recv2"), "RecvFill.kt stops")
    }

    // AC4: the sweep. Red against the pre-change sources (the blue family lived in Colors.kt and ColorsLight.kt).

    @Test
    fun `no file under app and core main carries a retired blue or green value in any hex form`() {
        val root = repoRoot()
        val files = SWEEP_DIRS.flatMap { dir -> File(root, dir).walkTopDown().filter { it.isFile }.toList() }
        assertTrue(files.size > MIN_SWEPT_FILES, "swept only ${files.size} files under $SWEEP_DIRS")
        assertTrue(files.any { it.name == "Colors.kt" }, "the sweep did not reach ui/theme/Colors.kt")
        val hits =
            files.flatMap { file ->
                val text = file.readText(Charsets.ISO_8859_1)
                RETIRED.filter { text.contains(it, ignoreCase = true) }.map { "${file.relativeTo(root)}: $it" }
            }
        assertTrue(hits.isEmpty(), "retired accent values found: $hits")
    }

    @Test
    fun `no Kotlin file under app main outside the theme package carries a raw colour hex`() {
        val root = repoRoot()
        val kotlin = File(root, "app/src/main").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue(kotlin.size > MIN_SWEPT_FILES, "swept only ${kotlin.size} Kotlin files")
        val hits =
            kotlin
                .filter { file -> packageOf(file) != THEME_PACKAGE }
                .flatMap { file ->
                    RAW_HEX.findAll(file.readText()).map { "${file.relativeTo(root)}: ${it.value}" }.toList()
                }
        assertTrue(hits.isEmpty(), "raw colour hex outside $THEME_PACKAGE: $hits")
    }

    private fun assertAtLeast(
        what: String,
        ink: Color,
        fill: Color,
        floor: Double,
    ) {
        val ratio = contrast(ink, fill)
        assertTrue(ratio >= floor, "$what is %.2f:1 (needs %.1f:1)".format(ratio, floor))
    }

    private fun packageOf(file: File): String? = file.useLines { it.firstOrNull { l -> l.startsWith("package ") } }

    /** The repo root: the first directory up from Gradle's test working dir (the module) with settings.gradle.kts. */
    private fun repoRoot(): File = generateSequence(File("").absoluteFile) { it.parentFile }
        .firstOrNull { File(it, "settings.gradle.kts").isFile }
        ?: error("no settings.gradle.kts above ${File("").absolutePath}")

    /** WCAG 2.x contrast ratio from sRGB relative luminance (MsgrColorsTest's formula). */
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
        const val LUMINANCE_FLARE = 0.05
        const val TEXT_CONTRAST = 4.5

        /** WCAG 1.4.11's floor for a graphical object, here the waveform's bars. */
        const val GRAPHIC_CONTRAST = 3.0
        const val ON_ACCENT_CONTRAST = 12.0
        const val MIN_SWEPT_FILES = 50
        const val RULE_PREVIEW = 40
        const val THEME_PACKAGE = "package app.msgr.android.ui.theme"
        const val THEME_DIR = "app/src/main/kotlin/app/msgr/android/ui/theme"
        const val CONVERSATION_DIR = "app/src/main/kotlin/app/msgr/android/ui/conversation"
        val SWEEP_DIRS = listOf("app/src/main", "core/src/main")

        /** The retired blue accent family and the canvas lime/green before it. */
        val RETIRED = listOf("7DBDF8", "A3D1FA", "509BE6", "185A98", "8CC4F7", "4C99E6", "C8F169", "4A6A00")

        /** 0xFFRRGGBB or #RRGGBB, not part of a longer hex run. */
        val RAW_HEX = Regex("(?<![0-9A-Za-z])(0[xX][fF]{2}[0-9a-fA-F]{6}|#[0-9a-fA-F]{6})(?![0-9a-fA-F])")

        /** The neutral secondary-control fade's tokens (MSGR-27.18-ANDROID), banned from the bubble files. */
        val NEUTRAL_TOKENS = listOf("neutralFillBrush", "neutralFillStops", "neutral1", "neutral2")

        /**
         * Per bubble file, the received side of each fill/meta choice (a regex whose group is the token it picks) and
         * the recv token it must pick.
         */
        val RECEIVED_STYLE =
            mapOf(
                "MessageBubble.kt" to
                    listOf(
                        "pressFill\\(if \\(outgoing\\) outgoingFill else (\\w+)\\(\\)" to "recvFillBrush",
                        "incomingMeta\\(message\\),\\s*style = MsgrTypography\\.meta,\\s*" +
                            "color = MsgrColors\\.(\\w+)" to "recvMuted",
                    ),
                "AttachmentBubbles.kt" to
                    listOf(
                        "pressFill\\(if \\(outgoing\\) accentFillBrush\\(\\) else (\\w+)\\(\\)" to "recvFillBrush",
                        "color = if \\(outgoing\\) MsgrColors\\.onAccentMuted else MsgrColors\\.(\\w+)" to "recvMuted",
                    ),
                "VoiceBubble.kt" to
                    listOf(
                        "\\} else \\{\\s*Modifier\\.background\\((\\w+)\\(\\)\\)" to "recvFillBrush",
                        "val metaInk = if \\(outgoing\\) MsgrColors\\.muted else MsgrColors\\.(\\w+)" to "recvMuted",
                        "val idle = if \\(outgoing\\) MsgrColors\\.waveformIdle else MsgrColors\\.(\\w+)" to
                            "recvWaveformIdle",
                    ),
                "PreviewCard.kt" to
                    listOf(
                        "val muted = if \\(outgoing\\) MsgrColors\\.onAccentMuted " +
                            "else MsgrColors\\.(\\w+)" to "recvMuted",
                    ),
            )
    }
}
