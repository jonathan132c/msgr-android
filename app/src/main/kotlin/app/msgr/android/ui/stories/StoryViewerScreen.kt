package app.msgr.android.ui.stories

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.core.graphics.toColorInt
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.STORY_VIEWER_CAPTION_ALPHA
import app.msgr.android.ui.theme.STORY_VIEWER_PREVIOUS_FRACTION
import app.msgr.android.ui.theme.storyViewerBody
import app.msgr.android.ui.theme.storyViewerCanvas
import app.msgr.android.ui.theme.storyViewerCaption
import app.msgr.android.ui.theme.storyViewerCaptionGap
import app.msgr.android.ui.theme.storyViewerDisplay
import app.msgr.android.ui.theme.storyViewerInk
import app.msgr.android.ui.theme.storyViewerMono
import app.msgr.android.ui.theme.storyViewerStage
import app.msgr.android.ui.theme.storyViewerStageBottom
import app.msgr.android.ui.theme.storyViewerStageRadius
import app.msgr.android.ui.theme.storyViewerSwipeClose
import app.msgr.android.ui.theme.storyViewerTextMargin
import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText

/**
 * What the viewer draws for one story (MSGR-23.11-ANDROID): the row's [title] and [initials], the story's [age]
 * ("2 h ago"), its place [index] of [count], its [text] (a text story) or [media] (a photo/video story), the [caption],
 * the [linkUrl], the current bar's [fill] and whether the Pause button is on ([paused]).
 */
data class StoryViewerUi(
    val title: String,
    val initials: String,
    val age: String,
    val index: Int,
    val count: Int,
    val text: StoryText?,
    val media: StoryMedia?,
    val isVideo: Boolean,
    val caption: String?,
    val linkUrl: String?,
    val fill: Float,
    val paused: Boolean,
    val videoPlaying: Boolean = false,
) {
    override fun toString(): String = "StoryViewerUi(index=$index, count=$count)"
}

/** The viewer's events; the route turns them into [StoryViewerSession] calls and navigation. */
data class StoryViewerActions(
    val onPrevious: () -> Unit = {},
    val onNext: () -> Unit = {},
    val onHold: (Boolean) -> Unit = {},
    val onTogglePause: () -> Unit = {},
    /** The More options menu opened (true) or closed (false); it alone drives the menu's expanded state. */
    val onMenu: (Boolean) -> Unit = {},
    /** The link's "Open <host>?" dialog opened (true) or closed (false); its own pause flag, never the menu's. */
    val onDialog: (Boolean) -> Unit = {},
    val onGoToChat: () -> Unit = {},
    val onClose: () -> Unit = {},
    val onVideoDuration: (Long) -> Unit = {},
)

/**
 * The story viewer per the Story viewer artboard (design/msgr/StoryViewer.dc.html; every value in
 * ui/theme/StoryViewerDimens.kt). Always dark. Stateless: renders [ui] and reports through [actions]. The stage leaves
 * the artboard's 96 dp band at the bottom (the reply bar's — the reply/react ticket's; inert here). Accessibility: the
 * stage's content description is the story's text (or "Photo"/"Video" plus caption), "Previous story" and "Next story"
 * are its custom actions, and the bars are hidden from TalkBack.
 */
@Composable
fun StoryViewerScreen(
    ui: StoryViewerUi?,
    modifier: Modifier = Modifier,
    actions: StoryViewerActions = StoryViewerActions(),
    menuOpen: Boolean = false,
) {
    Box(
        modifier =
        modifier
            .fillMaxSize()
            .background(MsgrColors.storyViewerCanvas)
            .testTag(StoryViewerTags.ROOT),
    ) {
        if (ui == null) return@Box
        Box(
            modifier =
            Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .padding(bottom = MsgrDimens.storyViewerStageBottom)
                .clip(
                    RoundedCornerShape(
                        bottomStart = MsgrDimens.storyViewerStageRadius,
                        bottomEnd = MsgrDimens.storyViewerStageRadius,
                    ),
                ).background(stageColor(ui.text)),
        ) {
            Stage(ui, actions)
            ProgressBars(ui.index, ui.count, ui.fill)
            StoryHeader(ui, actions, menuOpen)
            ui.linkUrl?.let { url ->
                StoryLinkChip(url, Modifier.align(Alignment.BottomCenter), onDialog = actions.onDialog)
            }
        }
    }
}

/** The story itself, under one gesture layer that also carries the stage's accessibility. */
@Composable
private fun Stage(
    ui: StoryViewerUi,
    actions: StoryViewerActions,
) {
    val current by rememberUpdatedState(actions)
    val swipeClose = with(LocalDensity.current) { MsgrDimens.storyViewerSwipeClose.toPx() }
    val description = stageDescription(ui)
    val previous = stringResource(R.string.story_viewer_previous)
    val next = stringResource(R.string.story_viewer_next)
    Box(
        modifier =
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        current.onHold(true)
                        tryAwaitRelease()
                        current.onHold(false)
                    },
                    onTap = { offset ->
                        val back = offset.x < size.width * STORY_VIEWER_PREVIOUS_FRACTION
                        if (back) current.onPrevious() else current.onNext()
                    },
                )
            }.pointerInput(Unit) {
                var dragged = 0f
                detectVerticalDragGestures(
                    onDragStart = { dragged = 0f },
                    onDragEnd = { if (dragged > swipeClose) current.onClose() },
                    onDragCancel = { dragged = 0f },
                ) { change, dy ->
                    dragged += dy
                    change.consume()
                }
            }.semantics {
                contentDescription = description
                customActions =
                    listOf(
                        CustomAccessibilityAction(previous) {
                            current.onPrevious()
                            true
                        },
                        CustomAccessibilityAction(next) {
                            current.onNext()
                            true
                        },
                    )
            }.testTag(StoryViewerTags.STAGE),
        contentAlignment = Alignment.Center,
    ) {
        val text = ui.text
        when {
            text != null -> TextStory(text, ui.caption)
            ui.media is StoryMedia.Failed -> FailedNote()
            else -> MediaStory(ui, actions)
        }
    }
}

@Composable
private fun stageDescription(ui: StoryViewerUi): String {
    ui.text?.let { return it.body }
    val kind = stringResource(if (ui.isVideo) R.string.story_viewer_video else R.string.story_viewer_photo)
    return listOfNotNull(kind, ui.caption?.takeIf { it.isNotBlank() }).joinToString(", ")
}

/** A text story's background (one of StoryText.BACKGROUNDS, "#RRGGBB"); the dark stage behind media. */
private fun stageColor(text: StoryText?): Color = text?.let { Color(it.background.toColorInt()) }
    ?: MsgrColors.storyViewerStage

/** A text story: its body centred in its font, the caption below; both read through the stage's description. */
@Composable
private fun TextStory(
    text: StoryText,
    caption: String?,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MsgrDimens.storyViewerTextMargin),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = text.body,
            style =
            when (text.font) {
                StoryFont.Display -> MsgrTypography.storyViewerDisplay
                StoryFont.Body -> MsgrTypography.storyViewerBody
                StoryFont.Mono -> MsgrTypography.storyViewerMono
            },
            color = MsgrColors.storyViewerInk,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { hideFromAccessibility() }.testTag(StoryViewerTags.TEXT),
        )
        caption?.let { Caption(it, Modifier.padding(top = MsgrDimens.storyViewerCaptionGap)) }
    }
}

/** A photo (fit-centre) or video story with its caption under it; nothing while it loads. */
@Composable
private fun MediaStory(
    ui: StoryViewerUi,
    actions: StoryViewerActions,
) {
    Column(modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            when (val media = ui.media) {
                is StoryMedia.Photo ->
                    Image(
                        bitmap = media.bitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().testTag(StoryViewerTags.PHOTO),
                    )
                is StoryMedia.Video ->
                    StoryVideo(
                        bytes = media.bytes,
                        playing = ui.videoPlaying,
                        onDuration = actions.onVideoDuration,
                        modifier = Modifier.testTag(StoryViewerTags.VIDEO),
                    )
                else -> Unit
            }
        }
        ui.caption?.let {
            Caption(
                it,
                Modifier.padding(
                    start = MsgrDimens.storyViewerTextMargin,
                    end = MsgrDimens.storyViewerTextMargin,
                    top = MsgrDimens.storyViewerCaptionGap,
                    bottom = MsgrDimens.storyViewerCaptionGap,
                ),
            )
        }
    }
}

@Composable
private fun Caption(
    caption: String,
    modifier: Modifier,
) {
    Text(
        text = caption,
        style = MsgrTypography.storyViewerCaption,
        color = MsgrColors.storyViewerInk,
        textAlign = TextAlign.Center,
        modifier =
        modifier
            .alpha(STORY_VIEWER_CAPTION_ALPHA)
            .semantics { hideFromAccessibility() }
            .testTag(StoryViewerTags.CAPTION),
    )
}

/** "Couldn't load this story": the viewer moves on after 5 s (StoryViewerRules.STORY_MS). */
@Composable
private fun FailedNote() {
    Text(
        text = stringResource(R.string.story_viewer_failed),
        style = MsgrTypography.storyViewerCaption,
        color = MsgrColors.storyViewerInk,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(horizontal = MsgrDimens.storyViewerTextMargin).testTag(StoryViewerTags.FAILED),
    )
}
