package app.msgr.android.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import app.msgr.android.R

/** The pure sizing rule of the screenshot warning dot (MSGR-33.6-ANDROID): 25 % of the avatar, never below 8dp. */
object ScreenshotDot {
    /** The dot's diameter on an [avatar] of that edge: `max(8dp, 25 % of avatar)`, before the ring. */
    fun diameter(avatar: Dp): Dp = maxOf(MsgrDimens.screenshotDotMin, avatar * MsgrDimens.screenshotDotFraction)

    /** The dot with its background-colour ring: the edge of the node that carries the content description. */
    fun outer(avatar: Dp): Dp = diameter(avatar) + MsgrDimens.screenshotDotRing * 2
}

/**
 * The accounts whose primary device allows screenshots, for the list surfaces that draw many person tiles in a row
 * (the Add members and New group pickers, the Stories list): their route provides msgr.db's set once, so a row reads it
 * instead of every call signature growing a parameter. Empty by default, so a surface nobody provided for shows no dot.
 */
val LocalScreenshotFlags = staticCompositionLocalOf<Set<String>> { emptySet() }

/** Test tags of the dot: [DOT] on every dot; surfaces tag their own avatar wrapper, so a test can scope to it. */
object ScreenshotDotTags {
    const val DOT = "screenshot.dot"
}

/**
 * The ONE person avatar wrapper (MSGR-33.6-ANDROID): a [size] x [size] box that does not clip — so a badge may
 * overhang it — holding the caller's own (clipped) [tile] and, when [screenshotsAllowed], the warning dot at its
 * top-left corner. Every surface that draws a person's avatar routes through it, so every caller gets the dot; a
 * group avatar or Note to Self passes false (the rule, [app.msgr.core.profile.ScreenshotWarning], lives in :core).
 */
@Composable
fun PersonAvatar(
    size: Dp,
    screenshotsAllowed: Boolean,
    modifier: Modifier = Modifier,
    tile: @Composable BoxScope.() -> Unit,
) {
    Box(modifier = modifier.size(size)) {
        tile()
        if (screenshotsAllowed) ScreenshotWarningDot(avatar = size, modifier = Modifier.align(Alignment.TopStart))
    }
}

/**
 * The dot itself: a flat warn circle (an indicator, not a fill — MSGR-27.9) of [ScreenshotDot.diameter] inside a ring
 * in the background colour. It is its OWN semantics node (content description "Allows screenshots"), a sibling of the
 * tile, so it survives a tile whose subtree is cleared for accessibility (the contact profile's decorative initials).
 */
@Composable
fun ScreenshotWarningDot(
    avatar: Dp,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(R.string.avatar_allows_screenshots)
    Box(
        modifier =
        modifier
            .size(ScreenshotDot.outer(avatar))
            .clip(CircleShape)
            .background(MsgrColors.background)
            .semantics { contentDescription = description }
            .testTag(ScreenshotDotTags.DOT),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(ScreenshotDot.diameter(avatar)).clip(CircleShape).background(MsgrColors.warn))
    }
}
