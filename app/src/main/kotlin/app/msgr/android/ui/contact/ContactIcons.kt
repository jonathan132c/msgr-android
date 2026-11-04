package app.msgr.android.ui.contact

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import app.msgr.android.ui.conversation.ConversationIcons
import app.msgr.android.ui.privacy.PrivacyIcons
import app.msgr.android.ui.theme.MsgrDimens

/**
 * The contact profile's glyphs (MSGR-18.1-ANDROID): the conversation header's back, handset, camera and verified tick
 * and the settings rows' chevron, reused so both screens draw one set; only the speech bubble is new, in the same
 * 24-unit, round-stroked style.
 */
internal object ContactIcons {
    val back: ImageVector = ConversationIcons.back
    val phone: ImageVector = ConversationIcons.phone
    val video: ImageVector = ConversationIcons.video
    val verified: ImageVector = ConversationIcons.verified
    val chevron: ImageVector = PrivacyIcons.chevron

    /** "Message": a rounded speech bubble. */
    val message: ImageVector =
        ImageVector
            .Builder("message", MsgrDimens.conversationGlyphSize, MsgrDimens.conversationGlyphSize, UNITS, UNITS)
            .addPath(
                pathData = addPathNodes(BUBBLE),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = STROKE,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ).build()

    private const val BUBBLE = "M5 5h14a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H10l-5 4v-4a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z"
    private const val UNITS = 24f
    private const val STROKE = 1.8f
}
