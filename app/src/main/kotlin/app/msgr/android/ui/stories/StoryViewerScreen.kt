package app.msgr.android.ui.stories

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.testTag
import androidx.core.graphics.toColorInt
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.StoryViewerColors
import app.msgr.android.ui.theme.StoryViewerDimens
import app.msgr.core.stories.StorySelection

/**
 * Stateless presentation and local control events, using the captured domain selection. [progress] is read only in
 * the bars' draw scope, so a per-frame progress write redraws the bars instead of recomposing the viewer.
 */
data class StoryViewerUi(
    val selection: StorySelection,
    val now: Long,
    val progress: () -> Float,
    val paused: Boolean,
    /** MSGR-23.5-ANDROID: the reply bar's state; null leaves the 96 dp reservation empty. */
    val reply: StoryReplyUi? = null,
)

/** Viewer-owned controls, and (MSGR-23.5-ANDROID) the reply bar's events. */
data class StoryViewerActions(
    val onPrevious: () -> Unit,
    val onNext: () -> Unit,
    val onPause: () -> Unit,
    val onHold: (Boolean) -> Unit,
    val onClose: () -> Unit,
    val onGoToChat: () -> Unit,
    val onMenu: (Boolean) -> Unit,
    val reply: StoryReplyActions? = null,
)

/** Download presentation never exposes a plaintext file path. */
sealed interface StoryViewerMedia {
    data object Loading : StoryViewerMedia

    data object Failed : StoryViewerMedia

    data object Video : StoryViewerMedia

    class Photo(val bitmap: ImageBitmap) : StoryViewerMedia
}

/** Paint behind the navigation bar before reserving its space; the shell background must never show through. */
internal fun Modifier.storyViewerViewport(
    navigationBars: WindowInsets,
    background: Color,
): Modifier = fillMaxSize()
    .background(background)
    .windowInsetsPadding(navigationBars)

/**
 * The StoryViewer artboard in the active theme's colours (black in dark mode, the light background in light mode,
 * MSGR-25.3-ANDROID), with a measured 96 dp bottom reservation — holding the reply bar (MSGR-23.5-ANDROID) — and
 * independently accessible chrome/link.
 */
@Composable
fun StoryViewerScreen(
    ui: StoryViewerUi,
    actions: StoryViewerActions,
    modifier: Modifier = Modifier,
    media: StoryViewerMedia = StoryViewerMedia.Loading,
    video: @Composable (Modifier) -> Unit = {},
) {
    // No nested MaterialTheme (MSGR-11.184-ANDROID): the link dialog and the More menu keep the app's MsgrColorScheme,
    // while the stage, header and reply bar draw StoryViewerDimens.colors — the active palette's (MSGR-25.3-ANDROID).
    Column(modifier.fillMaxSize().background(StoryViewerDimens.colors.background).testTag(StoryViewerTags.ROOT)) {
        ViewerStage(ui, actions, media, Modifier.weight(1f).fillMaxWidth(), video)
        val reply = ui.reply
        val replyActions = actions.reply
        if (reply != null && replyActions != null) {
            StoryReplyBar(reply, replyActions)
        } else {
            Spacer(Modifier.height(StoryViewerDimens.replyReservation))
        }
    }
}

@Composable
private fun ViewerStage(
    ui: StoryViewerUi,
    actions: StoryViewerActions,
    media: StoryViewerMedia,
    modifier: Modifier,
    video: @Composable (Modifier) -> Unit,
) {
    StoryViewerProbe.stageComposed()
    val d = StoryViewerDimens
    val colors = d.colors
    val previous = stringResource(R.string.story_viewer_previous)
    val next = stringResource(R.string.story_viewer_next)
    val description = stageDescription(ui, media)
    val background = ui.selection.story.text?.background?.let { Color(it.toColorInt()) }
        ?: colors.background
    val dark = MsgrColors.current.isDark
    val overTextStory = ui.selection.story.text != null
    val header = d.headerColors(dark, overTextStory)
    // MSGR-11.188-ANDROID: the status-bar icons follow the same choice, so a light-mode text story's white header
    // chrome over its black scrim gets light icons instead of the app-wide dark ones; restored when the viewer leaves.
    StoryViewerStatusBarIcons(dark, overTextStory)
    Box(
        modifier.clip(RoundedCornerShape(bottomStart = d.stageRadius, bottomEnd = d.stageRadius))
            .background(background),
    ) {
        StoryViewerContent(
            ui.selection.story,
            media,
            Modifier.fillMaxSize().storyViewerGestures(actions).clearAndSetSemantics {
                testTag = StoryViewerTags.STAGE
                contentDescription = description
                customActions = listOf(
                    CustomAccessibilityAction(previous) {
                        actions.onPrevious()
                        true
                    },
                    CustomAccessibilityAction(next) {
                        actions.onNext()
                        true
                    },
                )
            },
            video,
        )
        ui.selection.story.linkUrl?.let { url ->
            StoryViewerLink(url, actions.onMenu, Modifier.align(Alignment.BottomCenter).padding(d.contentSide))
        }
        Column(
            Modifier.fillMaxWidth()
                .background(Brush.verticalGradient(listOf(header.scrim, Color.Transparent)))
                .statusBarsPadding()
                .padding(top = d.progressTop),
        ) {
            ViewerProgress(ui, header)
            Spacer(Modifier.height(d.headerTop))
            Box(Modifier.height(d.headerHeight)) { StoryViewerControls(ui, actions, header) }
        }
    }
}

@Composable
private fun stageDescription(ui: StoryViewerUi, media: StoryViewerMedia): String {
    val story = ui.selection.story
    val text = story.text
    val kind = when {
        media == StoryViewerMedia.Failed -> stringResource(R.string.story_viewer_failed)
        text != null -> text.body
        media == StoryViewerMedia.Loading -> stringResource(R.string.story_viewer_loading)
        story.attachment?.contentType?.startsWith("video/") == true -> stringResource(R.string.story_viewer_video)
        else -> stringResource(R.string.story_viewer_photo)
    }
    return if (text != null || story.caption.isNullOrBlank()) kind else "$kind, ${story.caption}"
}

/**
 * Pure drawing: bars expose no announcement, progress-range property, action, or semantics node. This redraws every
 * playback frame, so it allocates nothing per bar; the measured rects are built only for a debug probe that asks.
 */
@Composable
private fun ViewerProgress(ui: StoryViewerUi, colors: StoryViewerColors) {
    val d = StoryViewerDimens
    Canvas(Modifier.fillMaxWidth().padding(horizontal = d.side).height(d.barHeight)) {
        val count = ui.selection.count
        val progress = ui.progress().coerceIn(0f, 1f)
        val gap = d.barGap.toPx()
        val width = (size.width - gap * (count - 1)) / count
        val corner = CornerRadius(d.barRadius.toPx())
        val bar = Size(width.coerceAtLeast(0f), size.height)
        val probed = if (StoryViewerProbe.wantsBars) ArrayList<Rect>(count) else null
        for (index in 0 until count) {
            val topLeft = Offset(index * (width + gap), 0f)
            val base = if (index < ui.selection.index) colors.watched else colors.upcoming
            drawRoundRect(base, topLeft, bar, corner)
            if (index == ui.selection.index) {
                drawRoundRect(colors.ink, topLeft, Size(bar.width * progress, bar.height), corner)
            }
            probed?.add(Rect(topLeft, bar).translate(Offset(d.side.toPx(), 0f)))
        }
        if (probed != null) StoryViewerProbe.bars(probed)
    }
}
