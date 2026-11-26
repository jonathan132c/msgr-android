package app.msgr.android.ui.notify

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.notify.BannerBody
import app.msgr.android.notify.InAppBannerModel
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.bannerBodyLines
import app.msgr.android.ui.theme.bannerBorder
import app.msgr.android.ui.theme.bannerCorner
import app.msgr.android.ui.theme.bannerDismissCorner
import app.msgr.android.ui.theme.bannerDismissGlyph
import app.msgr.android.ui.theme.bannerDismissSize
import app.msgr.android.ui.theme.bannerElevation
import app.msgr.android.ui.theme.bannerGap
import app.msgr.android.ui.theme.bannerHandleBottom
import app.msgr.android.ui.theme.bannerHandleHeight
import app.msgr.android.ui.theme.bannerHandleWidth
import app.msgr.android.ui.theme.bannerLineGap
import app.msgr.android.ui.theme.bannerMinTarget
import app.msgr.android.ui.theme.bannerPaddingBottom
import app.msgr.android.ui.theme.bannerPaddingEnd
import app.msgr.android.ui.theme.bannerPaddingStart
import app.msgr.android.ui.theme.bannerPaddingTop
import app.msgr.android.ui.theme.bannerSwipeDismiss
import app.msgr.android.ui.theme.bannerTile
import app.msgr.android.ui.theme.bannerTileCorner
import app.msgr.android.ui.theme.bannerTimerHeight
import app.msgr.android.ui.theme.bannerTitleGap
import app.msgr.core.chatlist.ChatListFormat

/**
 * The in-app message banner's card (MSGR-19.1-ANDROID), stateless but for its drag offset, drawn as the
 * InAppNotification artboard's phone pane shows it: surface fill, 1dp line border and drop shadow, 22dp corners; the
 * 40dp initials tile (the contact's picture when one is decoded) in the conversation's tint and ink; the name at weight
 * 600 on one ellipsised line with "now" beside it; the body in 14sp muted, two lines at most; a 36dp Dismiss at the top
 * end; the grab handle bottom centre; and — unless [timerFraction] is null (reduced motion) — the 2dp accent line
 * shrinking from full width to zero, left anchored, as the fraction (read in the draw phase only) runs down.
 *
 * The card is a polite live region. A tap on it opens ("Open <name>"); a finger held anywhere on it pauses the life
 * until release, without consuming the tap; a swipe up dismisses it. Every target is at least 48dp tall.
 */
@Composable
internal fun InAppBannerCard(
    model: InAppBannerModel,
    photo: ImageBitmap?,
    timerFraction: (() -> Float)?,
    actions: InAppBannerActions,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(MsgrDimens.bannerCorner)
    val current by rememberUpdatedState(actions)
    var drag by remember { mutableFloatStateOf(0f) }
    Box(
        modifier =
        modifier
            .graphicsLayer { translationY = drag }
            .fillMaxWidth()
            .shadow(
                elevation = MsgrDimens.bannerElevation,
                shape = shape,
                ambientColor = MsgrColors.bannerShadow,
                spotColor = MsgrColors.bannerShadow,
            ).clip(shape)
            .background(MsgrColors.surface)
            .border(MsgrDimens.bannerBorder, MsgrColors.border, shape)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(InAppBannerTags.BANNER)
            .bannerGestures(
                swipePx = with(LocalDensity.current) { MsgrDimens.bannerSwipeDismiss.toPx() },
                actions = { current },
                onDrag = { drag = it },
            ),
    ) {
        OpenArea(model, photo, onOpen = { current.onOpen() })
        DismissButton(onDismiss = { current.onDismiss() }, modifier = Modifier.align(Alignment.TopEnd))
        HandleAndTimer(timerFraction)
    }
}

/**
 * The card's two gestures. A hold seen on the Initial pass and never consumed, so the life pauses while the tap below
 * still opens; and a vertical drag that follows the finger upwards and dismisses once it travelled [swipePx] up.
 */
private fun Modifier.bannerGestures(
    swipePx: Float,
    actions: () -> InAppBannerActions,
    onDrag: (Float) -> Unit,
): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        actions().onHold(true)
        try {
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
            } while (event.changes.any { it.pressed })
        } finally {
            actions().onHold(false)
        }
    }
}.pointerInput(Unit) {
    var travelled = 0f
    detectVerticalDragGestures(
        onDragStart = { travelled = 0f },
        onDragEnd = {
            onDrag(0f)
            if (travelled <= -swipePx) actions().onDismiss()
        },
        onDragCancel = { onDrag(0f) },
    ) { change, dy ->
        change.consume()
        travelled += dy
        onDrag(travelled.coerceAtMost(0f))
    }
}

/** The grab handle bottom centre and, when [timerFraction] is given, the accent timer line along the bottom edge. */
@Composable
private fun BoxScope.HandleAndTimer(timerFraction: (() -> Float)?) {
    Box(
        modifier =
        Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = MsgrDimens.bannerHandleBottom)
            .size(MsgrDimens.bannerHandleWidth, MsgrDimens.bannerHandleHeight)
            .clip(RoundedCornerShape(MsgrDimens.bannerHandleHeight / 2))
            .background(MsgrColors.bannerHandle),
    )
    if (timerFraction != null) {
        val accent = MsgrColors.accent
        Box(
            modifier =
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .height(MsgrDimens.bannerTimerHeight)
                .drawBehind {
                    drawRect(accent, size = Size(size.width * timerFraction(), size.height))
                }.clearAndSetSemantics { testTag = InAppBannerTags.TIMER },
        )
    }
}

/**
 * The tile, the name with "now", and the body: one button, "Open <name>". A tap opens; a press held past the long-press
 * timeout only paused the life (the card's hold), so its release opens nothing.
 */
@Composable
private fun OpenArea(
    model: InAppBannerModel,
    photo: ImageBitmap?,
    onOpen: () -> Unit,
) {
    val openLabel = stringResource(R.string.in_app_banner_open, model.title)
    val open by rememberUpdatedState(onOpen)
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.bannerMinTarget)
            .pointerInput(Unit) { detectTapGestures(onLongPress = {}, onTap = { open() }) }
            .semantics(mergeDescendants = true) {
                role = Role.Button
                // Keep title, "now" and body as the button's text; name its action without overriding them.
                onClick(label = openLabel) {
                    open()
                    true
                }
            }.testTag(InAppBannerTags.OPEN)
            .padding(
                start = MsgrDimens.bannerPaddingStart,
                top = MsgrDimens.bannerPaddingTop,
                end = MsgrDimens.bannerPaddingEnd,
                bottom = MsgrDimens.bannerPaddingBottom,
            ),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.bannerGap),
        verticalAlignment = Alignment.Top,
    ) {
        Tile(model, photo)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.bannerLineGap),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(MsgrDimens.bannerTitleGap),
            ) {
                Text(
                    text = model.title,
                    style = MsgrTypography.bodyStrong,
                    color = MsgrColors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).alignByBaseline(),
                )
                Text(
                    text = stringResource(R.string.in_app_banner_now),
                    style = MsgrTypography.meta,
                    color = MsgrColors.muted,
                    modifier = Modifier.alignByBaseline(),
                )
            }
            Text(
                text = bodyText(model.body),
                style = MsgrTypography.bannerBody,
                color = MsgrColors.muted,
                maxLines = MsgrDimens.bannerBodyLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The second line's words: the text, "New message", or the grouped "N new messages" forms. */
@Composable
private fun bodyText(body: BannerBody): String = when (body) {
    is BannerBody.Single -> body.text
    BannerBody.NewMessage -> stringResource(R.string.notification_new_message)
    is BannerBody.Grouped ->
        pluralStringResource(R.plurals.in_app_banner_count_latest, body.count, body.count, body.text)
    is BannerBody.GroupedGeneric -> pluralStringResource(R.plurals.in_app_banner_count, body.count, body.count)
}

/** The chat's tile: the decoded picture, else its initials in the tint and ink. Decorative: the name names it. */
@Composable
private fun Tile(
    model: InAppBannerModel,
    photo: ImageBitmap?,
) {
    Box(
        modifier =
        Modifier
            .size(MsgrDimens.bannerTile)
            .clip(RoundedCornerShape(MsgrDimens.bannerTileCorner))
            .background(if (model.isGroup) MsgrColors.bannerTileGroup else MsgrColors.bannerTileDirect)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        if (photo != null) {
            Image(
                bitmap = photo,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = ChatListFormat.initials(model.title),
                style = MsgrTypography.initials,
                color = if (model.isGroup) MsgrColors.bannerInkGroup else MsgrColors.bannerInkDirect,
            )
        }
    }
}

/** "Dismiss": the artboard's 36dp button 6dp from the top end, centred in a 48dp touch target. */
@Composable
private fun DismissButton(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(R.string.in_app_banner_dismiss)
    Box(
        modifier =
        modifier
            .size(MsgrDimens.bannerMinTarget)
            .clickable(role = Role.Button, onClick = onDismiss)
            .semantics { contentDescription = description }
            .testTag(InAppBannerTags.DISMISS),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
            Modifier
                .size(MsgrDimens.bannerDismissSize)
                .clip(RoundedCornerShape(MsgrDimens.bannerDismissCorner)),
            contentAlignment = Alignment.Center,
        ) {
            val muted = MsgrColors.muted
            Canvas(modifier = Modifier.size(MsgrDimens.bannerDismissGlyph)) {
                // The artboard's 24-unit "M6 6l12 12M18 6L6 18" at stroke 2.2, scaled to the glyph.
                val unit = size.width / GLYPH_VIEWPORT
                val stroke = GLYPH_STROKE * unit
                val near = GLYPH_NEAR * unit
                val far = GLYPH_FAR * unit
                drawLine(muted, Offset(near, near), Offset(far, far), stroke, StrokeCap.Round)
                drawLine(muted, Offset(far, near), Offset(near, far), stroke, StrokeCap.Round)
            }
        }
    }
}

private const val GLYPH_VIEWPORT = 24f
private const val GLYPH_STROKE = 2.2f
private const val GLYPH_NEAR = 6f
private const val GLYPH_FAR = 18f
