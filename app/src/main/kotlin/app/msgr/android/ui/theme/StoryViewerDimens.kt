package app.msgr.android.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.msgr.core.content.StoryFont

/**
 * The viewer's colours from the active palette (MSGR-25.3-ANDROID): the artboard's white-on-black alphas over
 * [MsgrPalette.storyViewerInk] / [MsgrPalette.storyViewerBackground], so the dark variant draws the artboard byte for
 * byte and the light variant draws text-coloured chrome on the light background. Over a photo the light header scrim
 * is stronger, so dark ink stays legible on a dark picture.
 */
@Immutable
internal class StoryViewerColors(palette: MsgrPalette) {
    val background = palette.storyViewerBackground
    val ink = palette.storyViewerInk
    val linkFill = background.copy(alpha = if (palette.isDark) 0.12f else 0.85f)
    val linkOutline = ink.copy(alpha = 0.35f)

    /** The header's scrim at its top edge, fading to transparent over the progress bars and controls. */
    val scrim = background.copy(alpha = if (palette.isDark) 0.55f else 0.75f)
    val loadingArc = ink.copy(alpha = 0.95f)
    val loadingTrack = ink.copy(alpha = 0.30f)
    val watched = ink.copy(alpha = 0.95f)
    val upcoming = ink.copy(alpha = 0.30f)
    val subtitle = ink.copy(alpha = 0.75f)
    val caption = ink.copy(alpha = 0.70f)
    val replyOutline = ink.copy(alpha = 0.35f)
    val replyPlaceholder = ink.copy(alpha = 0.70f)
    val reactFill = ink.copy(alpha = 0.12f)
}

/**
 * StoryViewer.dc.html inline values. Its colours come from the active palette ([colors]); its Material dialog and
 * menu follow the app's MsgrTheme (MSGR-11.184-ANDROID).
 */
internal object StoryViewerDimens {
    val colors: StoryViewerColors
        @Composable @ReadOnlyComposable
        get() = if (MsgrColors.current.isDark) DarkColors else LightColors

    private val DarkColors = StoryViewerColors(DarkPalette)
    private val LightColors = StoryViewerColors(LightPalette)

    /**
     * The header's colours (scrim, progress bars, name, position, controls). Over a text story the stage is the
     * author's own saturated colour, which the scrim has nearly faded out of at the header row, so the header keeps
     * the artboard's white chrome there in either theme, as [storyTextInk] does for the body; otherwise the theme's.
     */
    fun headerColors(
        dark: Boolean,
        overTextStory: Boolean,
    ): StoryViewerColors = if (dark || overTextStory) DarkColors else LightColors

    /**
     * Whether the status-bar icons over the viewer are light (MSGR-11.188-ANDROID): exactly when [headerColors] picks
     * the dark variant, so in light mode a text story's white chrome over the black scrim gets light icons beside it
     * instead of the app-wide dark ones.
     */
    fun lightStatusBarIcons(
        dark: Boolean,
        overTextStory: Boolean,
    ): Boolean = dark || overTextStory

    /**
     * A text story's body and caption ink: the author's own background colour (one of six saturated story colours)
     * is the content, not the theme, and white is what those six were chosen to carry.
     */
    val storyTextInk = Color.White
    val storyCaptionInk = storyTextInk.copy(alpha = 0.70f)

    val replyReservation = 96.dp
    val stageRadius = 24.dp
    val side = 12.dp
    val barHeight = 3.dp
    val barGap = 4.dp
    val barRadius = 2.dp
    val progressTop = 12.dp
    val headerTop = 11.dp
    val headerHeight = 48.dp
    val headerEnd = 8.dp
    val avatar = 36.dp
    val avatarRadius = 13.dp
    val headerGap = 10.dp
    val control = 44.dp
    val contentSide = 32.dp
    val captionGap = 18.dp
    val linkRadius = 24.dp
    val linkSide = 18.dp
    val linkBorder = 1.dp

    /** MSGR-11.184-ANDROID: the indicator drawn while a photo or video downloads. */
    val loading = 32.dp
    val loadingStroke = 3.dp
    val nameStyle = MsgrTypography.bodyStrong.copy(fontSize = 15.sp)
    val subtitleStyle = MsgrTypography.meta.copy(fontSize = 12.sp)
    val captionStyle = MsgrTypography.body.copy(fontSize = 14.sp)

    // MSGR-23.5-ANDROID: the reply bar in the 96 dp reservation — `left: 12px; right: 12px; bottom: 30px; gap: 8px`,
    // the field `height: 48px; border-radius: 24px; border: 1px solid rgba(255,255,255,.35); padding: 0 18px;
    // font-size: 15px; color: rgba(255,255,255,.7)`, each React button `44px; border-radius: 22px;
    // background: rgba(255,255,255,.12); font-size: 20px`.
    val replyBottom = 30.dp
    val replyGap = 8.dp
    val replyField = 48.dp
    val replyFieldRadius = 24.dp
    val replyFieldBorder = 1.dp
    val replyFieldSide = 18.dp
    val reactButton = 44.dp

    /** The field's text style; its colour is [StoryViewerColors.ink], applied where it is drawn. */
    val replyStyle = MsgrTypography.body.copy(fontSize = 15.sp)
    val reactStyle = MsgrTypography.body.copy(fontSize = 20.sp)
    private val displaySize = 34.sp
    private val displayLineHeight = (34 * 1.12).sp
    private val tracking = (-0.4).sp

    fun textStyle(font: StoryFont): TextStyle {
        val base = when (font) {
            StoryFont.Display -> MsgrTypography.display
            StoryFont.Body -> MsgrTypography.bodyStrong
            StoryFont.Mono -> MsgrTypography.mono
        }
        return base.copy(fontSize = displaySize, lineHeight = displayLineHeight, letterSpacing = tracking)
    }
}
