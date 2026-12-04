package app.msgr.android.ui.stories

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.StoryViewerColors
import app.msgr.android.ui.theme.StoryViewerDimens
import app.msgr.android.ui.theme.pressRaised
import app.msgr.core.stories.StoryFormat

/** Artboard header: 36 dp avatar, 15/12 sp title/position, three 44 dp controls. */
@Composable
@Suppress("LongMethod") // One small header with title and the three artboard controls; drawing lives below.
internal fun StoryViewerControls(ui: StoryViewerUi, actions: StoryViewerActions, colors: StoryViewerColors) {
    // [colors] are the header's (StoryViewerDimens.headerColors): white over a text story's own colour in either theme.
    var menu by remember { mutableStateOf(false) }
    val d = StoryViewerDimens
    // MSGR-11.184-ANDROID: the owner's Stories tab pair, so the avatar looks the same in the tab and the viewer.
    val (tint, ink) = storyAvatarPalette(ui.selection.row.owner, MsgrColors.current)
    Row(
        modifier = Modifier.fillMaxWidth().height(d.headerHeight).padding(start = d.side, end = d.headerEnd),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(d.avatar).background(tint, RoundedCornerShape(d.avatarRadius))
                .clearAndSetSemantics { testTag = StoryViewerTags.AVATAR },
            contentAlignment = Alignment.Center,
        ) {
            Text(ui.selection.row.initials, style = MsgrTypography.initials, color = ink)
        }
        Column(Modifier.weight(1f).padding(start = d.headerGap)) {
            Text(
                ui.selection.row.title,
                style = d.nameStyle,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                stringResource(
                    R.string.story_viewer_position,
                    StoryFormat.age(ui.selection.story.timestamp, ui.now),
                    ui.selection.index + 1,
                    ui.selection.count,
                ),
                style = d.subtitleStyle,
                color = colors.subtitle,
                modifier = Modifier.testTag(StoryViewerTags.POSITION),
            )
        }
        ViewerButton(
            stringResource(if (ui.paused) R.string.story_viewer_play else R.string.story_viewer_pause),
            if (ui.paused) ViewerGlyph.Play else ViewerGlyph.Pause,
            colors.ink,
            actions.onPause,
        )
        Box {
            ViewerButton(stringResource(R.string.story_viewer_more), ViewerGlyph.More, colors.ink) {
                menu = true
                actions.onMenu(true)
            }
            DropdownMenu(expanded = menu, onDismissRequest = {
                menu = false
                actions.onMenu(false)
            }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.story_viewer_chat)) },
                    onClick = {
                        menu = false
                        actions.onMenu(false)
                        actions.onGoToChat()
                    },
                    // MSGR-27.2-ANDROID: Material's ripple is off, so the menu item takes the raised press.
                    modifier = Modifier.pressRaised(RectangleShape),
                )
            }
        }
        ViewerButton(stringResource(R.string.story_viewer_close), ViewerGlyph.Close, colors.ink, actions.onClose)
    }
}

@Composable
@Suppress("MagicNumber") // The artboard's SVG paths, in its 44-unit control viewport.
private fun ViewerButton(label: String, glyph: ViewerGlyph, ink: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(StoryViewerDimens.control)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize()) {
            val unit = size.width / ICON_GRID
            fun line(x: Float, y: Float, endX: Float, endY: Float) = drawLine(
                ink,
                Offset(x * unit, y * unit),
                Offset(endX * unit, endY * unit),
                strokeWidth = unit * STROKE,
                cap = StrokeCap.Round,
            )
            when (glyph) {
                ViewerGlyph.Close -> {
                    line(16f, 16f, 28f, 28f)
                    line(28f, 16f, 16f, 28f)
                }
                ViewerGlyph.Pause -> {
                    line(18f, 16f, 18f, 28f)
                    line(26f, 16f, 26f, 28f)
                }
                ViewerGlyph.Play -> {
                    line(18f, 15f, 29f, 22f)
                    line(29f, 22f, 18f, 29f)
                    line(18f, 29f, 18f, 15f)
                }
                ViewerGlyph.More -> listOf(16f, 22f, 28f).forEach {
                    drawCircle(ink, unit * DOT, Offset(it * unit, 22f * unit))
                }
            }
        }
    }
}

private enum class ViewerGlyph {
    Play,
    Pause,
    More,
    Close,
}

private const val ICON_GRID = 44f
private const val STROKE = 2.2f
private const val DOT = 1.8f
