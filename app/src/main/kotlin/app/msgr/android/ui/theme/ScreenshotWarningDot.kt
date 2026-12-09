package app.msgr.android.ui.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import app.msgr.android.R

/**
 * The screenshot warning dot (MSGR-33.6-ANDROID): a flat [MsgrColors.warn] circle — [avatarSize] / 4, at least 8 dp
 * ([screenshotDotSizeOn]) — with a 2 dp ring in the background colour painted UNDER it (VerifiedBadge's paint
 * order), so it separates from the picture it sits on. Drawn rather than an Icon, like the verified badge. It carries
 * the one description "Allows screenshots" as an image, so TalkBack names it and tests find it. The ring makes its
 * box [screenshotDotRing] larger than the fill on every side; [PersonAvatarFrame] places that box so the FILL sits
 * flush with the tile's top-left corner.
 */
@Composable
fun ScreenshotWarningDot(
    avatarSize: Dp,
    modifier: Modifier = Modifier,
) {
    val fill = MsgrDimens.screenshotDotSizeOn(avatarSize)
    val ring = MsgrDimens.screenshotDotRing
    val warn = MsgrColors.warn
    val ringColor = MsgrColors.background
    val description = stringResource(R.string.screenshot_warning_dot)
    Spacer(
        modifier
            .semantics {
                contentDescription = description
                role = Role.Image
            }.size(fill + ring * 2)
            .drawBehind {
                // paint-order: stroke — the ring first, then the flat fill over its inner half.
                drawCircle(ringColor, radius = size.minDimension / 2)
                drawCircle(warn, radius = fill.toPx() / 2)
            },
    )
}

/**
 * The people whose profile says they allow screenshots, by account id (MSGR-33.6-ANDROID): ProfileDao's stored flags
 * plus, on the primary device, this account itself while Block screenshots is off. Provided ONCE where the shell is
 * composed (MsgrNavHost), so every person avatar under it follows the stored flag live; the empty default shows no dot
 * anywhere it is not provided.
 */
val LocalScreenshotWarnings = compositionLocalOf<Set<String>> { emptySet() }

/**
 * The ONE place a person's avatar gets its warning dot (MSGR-33.6-ANDROID): [content] is the tile, drawn as it was,
 * and when [personAci] is in [LocalScreenshotWarnings] the dot is drawn over its top-left corner — a SIBLING of the
 * tile, so a tile's own `clearAndSetSemantics` cannot erase it, and placed absolutely (not mirrored in RTL) so
 * "top-left" is literal. The frame does not clip and the dot does not take part in layout: its box is smaller than
 * any tile, so the frame measures exactly as the tile does. [personAci] null — a group, Note to Self, an unknown
 * person — is no dot; [dotTag] names the dot for the surface's tests.
 */
@Composable
fun PersonAvatarFrame(
    personAci: String?,
    avatarSize: Dp,
    dotTag: String,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val warned = personAci != null && personAci in LocalScreenshotWarnings.current
    Box(modifier) {
        content()
        if (warned) {
            val ring = MsgrDimens.screenshotDotRing
            ScreenshotWarningDot(
                avatarSize,
                Modifier
                    .align(AbsoluteAlignment.TopLeft)
                    .absoluteOffset(-ring, -ring)
                    .testTag(dotTag),
            )
        }
    }
}
