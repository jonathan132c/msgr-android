package app.msgr.android.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.msgr.core.content.StoryFont

/**
 * The New story screen's values (MSGR-23.8-ANDROID) — the ONE file they live in, quoted from the inline styles of
 * design/msgr/StoryCompose.dc.html so each can later be swapped for a design-system token. Colours come from the active
 * [MsgrColors] palette (the artboard's --bg / --surface / --raised / --line / --line-strong / --muted / --accent /
 * --on-accent); only the canvas, its white ink and its 28 % black buttons are literal, as on the artboard.
 *
 * The artboard's inline styles, verbatim where they set a value:
 *   header: padding:0 8px; height:48px; Cancel 44x44, svg 22 stroke 2
 *   tablist: padding:3px; border-radius:14px; background:var(--surface); font-size:14px; font-weight:600
 *     tab: padding:8px 16px; selected border-radius:11px; background:var(--raised); others color:var(--muted)
 *   canvas: margin:14px 16px 0 16px; height:440px; border-radius:24px; padding:28px; centred
 *     text: color:#fff; Bricolage 700 32px; line-height:1.15 (display; body = Hanken 600, mono = JetBrains Mono 500)
 *     buttons: top:12px; right:12px; gap:6px; 40x40; border-radius:13px; background:rgba(0,0,0,.28); "Aa" 17px 700
 *       link svg 18 stroke 2
 *   swatches: gap:12px; margin-top:16px; 32x32; border-radius:12px;
 *     selected box-shadow:0 0 0 3px var(--bg), 0 0 0 5px var(--accent)
 *   Send to card: margin:18px 16px 0 16px; border-radius:18px; background:var(--surface)
 *     header: padding:12px 16px 6px 16px; 13px 600; letter-spacing:.6px; uppercase; color:var(--muted)
 *     row: gap:12px; min-height:48px; padding:0 16px; border-top:1px solid var(--line)
 *     radio: 20x20 border-radius:10px border:2px solid (accent | line-strong); dot 10x10 radius 5
 *     title 600 15px; subtitle 12px var(--muted)
 *   footer: margin:auto 16px 34px 16px; gap:12px; text 12px var(--muted) line-height:1.4
 *     Post: height:48px; padding:0 22px; border-radius:16px; accent / on-accent; 600 16px; gap:8px;
 *       arrow svg 18 stroke 2.2
 */
object StoryComposeDimens {
    val headerHeight = 48.dp
    val headerSide = 8.dp
    val cancelSize = 44.dp
    val cancelGlyph = 22.dp

    val tabsPadding = 3.dp
    val tabsRadius = 14.dp
    val tabPaddingHorizontal = 16.dp
    val tabPaddingVertical = 8.dp
    val tabSelectedRadius = 11.dp
    val tabStyle: TextStyle = MsgrTypography.bodyStrong.copy(fontSize = 14.sp)

    val canvasTop = 14.dp
    val canvasMargin = 16.dp
    val canvasHeight = 440.dp
    val canvasRadius = 24.dp
    val canvasPadding = 28.dp
    val canvasInk = Color.White
    val canvasPlaceholderInk = Color(0xB3FFFFFF)

    val canvasButton = 40.dp
    val canvasButtonRadius = 13.dp
    val canvasButtonGap = 6.dp
    val canvasButtonInset = 12.dp
    val canvasButtonScrim = Color(0x47000000)
    val canvasButtonGlyph = 18.dp
    val fontButtonStyle: TextStyle = MsgrTypography.display.copy(fontSize = 17.sp, letterSpacing = 0.sp)

    val linkChipTop = 12.dp
    val linkChipRadius = 13.dp
    val linkChipPadding = 10.dp
    val linkChipStyle: TextStyle = MsgrTypography.bodyStrong.copy(fontSize = 13.sp)

    val captionRadius = 14.dp
    val captionPadding = 12.dp
    val captionBottom = 12.dp
    val captionStyle: TextStyle = MsgrTypography.body.copy(fontSize = 15.sp)

    val swatchTop = 16.dp
    val swatchSize = 32.dp
    val swatchRadius = 12.dp
    val swatchGap = 12.dp
    val swatchRingGap = 3.dp
    val swatchRingStroke = 2.dp

    val cardTop = 18.dp
    val cardMargin = 16.dp
    val cardRadius = 18.dp
    val cardHeaderTop = 12.dp
    val cardHeaderSide = 16.dp
    val cardHeaderBottom = 6.dp
    val cardHeaderStyle: TextStyle = MsgrTypography.sectionHeader
    val rowMinHeight = 48.dp
    val rowSide = 16.dp
    val rowGap = 12.dp
    val rowLine = 1.dp
    val radioSize = 20.dp
    val radioStroke = 2.dp
    val radioDot = 10.dp
    val rowTitleStyle: TextStyle = MsgrTypography.bodyStrong
    val rowSubtitleStyle: TextStyle = MsgrTypography.meta.copy(fontSize = 12.sp)

    val footerBottom = 34.dp
    val footerGap = 12.dp
    val footerStyle: TextStyle = MsgrTypography.meta.copy(fontSize = 12.sp, lineHeight = (12 * 1.4).sp)
    val postHeight = 48.dp
    val postRadius = 16.dp
    val postSide = 22.dp
    val postGap = 8.dp
    val postGlyph = 18.dp
    val postStyle: TextStyle = MsgrTypography.bodyStrong.copy(fontSize = 16.sp)

    /** The dialogs' and the picker's text: the same Hanken styles the artboard's rows use. */
    val dialogFieldStyle: TextStyle = MsgrTypography.body

    /** The face of [font] on the canvas: 32 sp at 1.15 line height (Bricolage 700, Hanken 600 or Mono 500). */
    fun canvasStyle(font: StoryFont): TextStyle {
        val base =
            when (font) {
                StoryFont.Display -> MsgrTypography.display
                StoryFont.Body -> MsgrTypography.bodyStrong
                StoryFont.Mono -> MsgrTypography.mono
            }
        return base.copy(fontSize = 32.sp, lineHeight = (32 * 1.15).sp, letterSpacing = 0.sp)
    }
}
