package app.msgr.android.ui.stories

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.StoryComposeDimens
import app.msgr.core.content.StoryFont
import app.msgr.core.stories.StoryComposeTab

/** The 440 dp canvas (MSGR-23.8-ANDROID): the text story's face, or the picked photo or video with its caption. */
@Composable
internal fun StoryComposeCanvas(
    ui: StoryComposeUi,
    actions: StoryComposeActions,
    videoPreview: @Composable () -> Unit,
) {
    val face = if (ui.tab == StoryComposeTab.Text) parseHex(ui.swatchHex) else MsgrColors.surface
    Box(
        Modifier
            .padding(
                top = StoryComposeDimens.canvasTop,
                start = StoryComposeDimens.canvasMargin,
                end = StoryComposeDimens.canvasMargin,
            )
            .fillMaxWidth()
            .height(StoryComposeDimens.canvasHeight)
            .clip(RoundedCornerShape(StoryComposeDimens.canvasRadius))
            .background(face)
            .testTag(StoryComposeTags.CANVAS),
    ) {
        if (ui.tab == StoryComposeTab.Text) TextFace(ui, actions) else MediaFace(ui, actions, videoPreview)
    }
}

@Composable
private fun TextFace(
    ui: StoryComposeUi,
    actions: StoryComposeActions,
) {
    val inner = StoryComposeDimens.canvasPadding * 2
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().padding(StoryComposeDimens.canvasPadding), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val placeholder = stringResource(R.string.story_compose_placeholder)
                val style = StoryComposeDimens.canvasStyle(ui.font)
                BasicTextField(
                    value = ui.text,
                    onValueChange = actions::onText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = StoryComposeDimens.canvasHeight - inner - MinTouchTarget * 2)
                        .testTag(StoryComposeTags.TEXT_FIELD),
                    textStyle = style.copy(color = StoryComposeDimens.canvasInk, textAlign = TextAlign.Center),
                    cursorBrush = SolidColor(StoryComposeDimens.canvasInk),
                    decorationBox = { field ->
                        Box(contentAlignment = Alignment.Center) {
                            if (ui.text.isEmpty()) {
                                Text(
                                    placeholder,
                                    style = style,
                                    color = StoryComposeDimens.canvasPlaceholderInk,
                                    textAlign = TextAlign.Center,
                                )
                            }
                            field()
                        }
                    },
                )
                ui.link?.let { LinkChip(it, actions::onRemoveLink) }
            }
        }
        CanvasButtons(ui.font, actions)
    }
}

@Composable
private fun BoxScope.CanvasButtons(
    font: StoryFont,
    actions: StoryComposeActions,
) {
    var linkDialog by remember { mutableStateOf(false) }
    val fontLabel = stringResource(R.string.story_compose_font_style)
    val fontState =
        stringResource(
            when (font) {
                StoryFont.Display -> R.string.story_compose_font_display
                StoryFont.Body -> R.string.story_compose_font_body
                StoryFont.Mono -> R.string.story_compose_font_mono
            },
        )
    val linkLabel = stringResource(R.string.story_compose_add_link)
    Row(
        Modifier.align(Alignment.TopEnd).padding(StoryComposeDimens.canvasButtonInset),
        horizontalArrangement = Arrangement.spacedBy(StoryComposeDimens.canvasButtonGap),
    ) {
        CanvasButton(
            Modifier
                .semantics {
                    contentDescription = fontLabel
                    stateDescription = fontState
                }
                .testTag(StoryComposeTags.FONT_BUTTON),
            onClick = actions::onFont,
        ) {
            Text("Aa", style = StoryComposeDimens.fontButtonStyle, color = StoryComposeDimens.canvasInk)
        }
        CanvasButton(
            Modifier.semantics { contentDescription = linkLabel }.testTag(StoryComposeTags.LINK_BUTTON),
            onClick = { linkDialog = true },
        ) {
            Icon(StoryComposeIcons.link, contentDescription = null, tint = StoryComposeDimens.canvasInk)
        }
    }
    if (linkDialog) AddLinkDialog(onSet = actions::onSetLink, onDismiss = { linkDialog = false })
}

@Composable
private fun CanvasButton(
    modifier: Modifier,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(StoryComposeDimens.canvasButtonRadius)
    Box(
        modifier
            .size(StoryComposeDimens.canvasButton)
            .background(StoryComposeDimens.canvasButtonScrim, shape)
            .semantics { role = Role.Button }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/** The https link as a chip under the text; its remove control is a 44 dp target. */
@Composable
private fun LinkChip(
    url: String,
    onRemove: () -> Unit,
) {
    val remove = stringResource(R.string.story_compose_link_remove)
    val shape = RoundedCornerShape(StoryComposeDimens.linkChipRadius)
    Row(
        Modifier
            .padding(top = StoryComposeDimens.linkChipTop)
            .background(StoryComposeDimens.canvasButtonScrim, shape)
            .padding(start = StoryComposeDimens.linkChipPadding)
            .testTag(StoryComposeTags.LINK_CHIP),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            url,
            style = StoryComposeDimens.linkChipStyle,
            color = StoryComposeDimens.canvasInk,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Box(
            Modifier
                .size(MinTouchTarget)
                .semantics {
                    contentDescription = remove
                    role = Role.Button
                }
                .clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                StoryComposeIcons.close,
                contentDescription = null,
                tint = StoryComposeDimens.canvasInk,
                modifier = Modifier.size(StoryComposeDimens.canvasButtonGlyph),
            )
        }
    }
}

/** The Photo and Video tabs' canvas: the picked media (tap to change it), the prompt, the limit message, caption. */
@Composable
private fun MediaFace(
    ui: StoryComposeUi,
    actions: StoryComposeActions,
    videoPreview: @Composable () -> Unit,
) {
    val isPhoto = ui.tab == StoryComposeTab.Photo
    val pickLabel =
        stringResource(if (isPhoto) R.string.story_compose_choose_photo else R.string.story_compose_choose_video)
    Box(Modifier.fillMaxSize()) {
        if (ui.hasMedia) {
            Box(
                Modifier
                    .fillMaxSize()
                    .semantics { role = Role.Button }
                    .clickable(onClick = actions::onPickMedia)
                    .testTag(StoryComposeTags.PICK_MEDIA),
            ) {
                if (isPhoto) {
                    ui.photo?.let {
                        Image(
                            it,
                            contentDescription = stringResource(R.string.story_compose_photo_description),
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    }
                } else {
                    videoPreview()
                }
            }
            CaptionField(ui.caption, actions::onCaption, Modifier.align(Alignment.BottomCenter))
        } else {
            Column(
                Modifier.align(Alignment.Center).padding(StoryComposeDimens.canvasPadding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(StoryComposeDimens.captionPadding),
            ) {
                if (ui.videoTooLong) {
                    Text(
                        stringResource(R.string.story_compose_video_too_long),
                        style = StoryComposeDimens.captionStyle,
                        color = MsgrColors.warn,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .testTag(StoryComposeTags.VIDEO_TOO_LONG),
                    )
                }
                Text(
                    pickLabel,
                    style = StoryComposeDimens.tabStyle,
                    color = MsgrColors.text,
                    modifier = Modifier
                        .heightIn(min = MinTouchTarget)
                        .semantics { role = Role.Button }
                        .clickable(onClick = actions::onPickMedia)
                        .padding(StoryComposeDimens.captionPadding)
                        .testTag(StoryComposeTags.PICK_MEDIA),
                )
            }
        }
    }
}

@Composable
private fun CaptionField(
    caption: String,
    onCaption: (String) -> Unit,
    modifier: Modifier,
) {
    val hint = stringResource(R.string.story_compose_caption)
    val shape = RoundedCornerShape(StoryComposeDimens.captionRadius)
    Box(
        modifier
            .fillMaxWidth()
            .padding(StoryComposeDimens.captionBottom)
            .background(StoryComposeDimens.canvasButtonScrim, shape)
            .padding(StoryComposeDimens.captionPadding),
    ) {
        BasicTextField(
            value = caption,
            onValueChange = onCaption,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = hint }
                .testTag(StoryComposeTags.CAPTION_FIELD),
            textStyle = StoryComposeDimens.captionStyle.copy(color = StoryComposeDimens.canvasInk),
            cursorBrush = SolidColor(StoryComposeDimens.canvasInk),
            maxLines = CAPTION_LINES,
            decorationBox = { field ->
                if (caption.isEmpty()) {
                    Text(hint, style = StoryComposeDimens.captionStyle, color = StoryComposeDimens.canvasPlaceholderInk)
                }
                field()
            },
        )
    }
}

private const val CAPTION_LINES = 3
private const val HEX_RADIX = 16

/** The artboard's `#RRGGBB` swatch colour. */
internal fun parseHex(hex: String): Color = Color(("FF" + hex.removePrefix("#")).toLong(HEX_RADIX))

/** The selected swatch's `0 0 0 3px var(--bg), 0 0 0 5px var(--accent)`: a background gap, then the accent ring. */
internal fun Modifier.swatchRing(
    selected: Boolean,
    ring: Color,
    gap: Color,
): Modifier = if (!selected) {
    this
} else {
    drawBehind {
        val gapPx = StoryComposeDimens.swatchRingGap.toPx()
        val outer = gapPx + StoryComposeDimens.swatchRingStroke.toPx()
        val radius = StoryComposeDimens.swatchRadius.toPx()
        drawRing(ring, outer, radius)
        drawRing(gap, gapPx, radius)
    }
}

private fun DrawScope.drawRing(
    color: Color,
    spread: Float,
    radius: Float,
) = drawRoundRect(
    color,
    Offset(-spread, -spread),
    Size(size.width + spread * 2, size.height + spread * 2),
    CornerRadius(radius + spread),
)
