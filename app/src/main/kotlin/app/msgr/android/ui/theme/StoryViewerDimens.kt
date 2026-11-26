package app.msgr.android.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.msgr.core.content.StoryFont

/**
 * StoryViewer.dc.html inline values. The viewer's content and chrome draw these explicit always-dark values; its
 * Material dialog and menu follow the app's MsgrTheme (MSGR-11.184-ANDROID).
 */
internal object StoryViewerDimens {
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
    val linkFill = Color.Black.copy(alpha = 0.12f)
    val linkOutline = Color.White.copy(alpha = 0.35f)

    /** The header's black scrim at its top edge, fading to transparent over the progress bars and controls. */
    val scrim = Color.Black.copy(alpha = 0.55f)

    /** MSGR-11.184-ANDROID: the indicator drawn while a photo or video downloads. */
    val loading = 32.dp
    val loadingStroke = 3.dp
    val loadingArc = Color.White.copy(alpha = 0.95f)
    val loadingTrack = Color.White.copy(alpha = 0.30f)
    val watched = Color.White.copy(alpha = 0.95f)
    val upcoming = Color.White.copy(alpha = 0.30f)
    val subtitle = Color.White.copy(alpha = 0.75f)
    val caption = Color.White.copy(alpha = 0.70f)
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
    val replyOutline = Color.White.copy(alpha = 0.35f)
    val replyPlaceholder = Color.White.copy(alpha = 0.70f)
    val reactButton = 44.dp
    val reactFill = Color.White.copy(alpha = 0.12f)
    val replyStyle = MsgrTypography.body.copy(fontSize = 15.sp, color = Color.White)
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
