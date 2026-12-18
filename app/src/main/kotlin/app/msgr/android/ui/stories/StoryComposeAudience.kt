package app.msgr.android.ui.stories

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.StoryComposeDimens
import app.msgr.core.stories.Audience
import app.msgr.core.stories.SendToRow

/** Tags the Send to rows share, so a test finds each by what it sends to. */
internal fun SendToRow.key(): String = when (val target = audience) {
    Audience.MyStory -> "my-story"
    is Audience.CustomList -> "list-${target.id}"
    is Audience.Group -> "group-${target.id}"
}

@Composable
private fun SendToRow.subtitle(): String = when (audience) {
    Audience.MyStory -> stringResource(R.string.story_compose_my_story_sub)
    is Audience.CustomList -> pluralStringResource(R.plurals.story_compose_list_sub, count, count)
    is Audience.Group -> pluralStringResource(R.plurals.story_compose_group_sub, count, count)
}

@Composable
private fun SendToRow.heading(): String = title ?: stringResource(R.string.stories_my_story)

/** One "Send to" row: the artboard's radio, the title and the people line, over a 1 dp divider. */
@Composable
internal fun AudienceRow(
    row: SendToRow,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val title = row.heading()
    val subtitle = row.subtitle()
    Column(Modifier.fillMaxWidth()) {
        RowDivider()
        // The tag sits on the selectable node itself, so a test reads its Selected state there.
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = StoryComposeDimens.rowMinHeight)
                .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
                .testTag(StoryComposeTags.audience(row.key()))
                .padding(horizontal = StoryComposeDimens.rowSide),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(StoryComposeDimens.rowGap),
        ) {
            Radio(selected)
            Column(Modifier.weight(1f)) {
                Text(title, style = StoryComposeDimens.rowTitleStyle, color = MsgrColors.text)
                Text(subtitle, style = StoryComposeDimens.rowSubtitleStyle, color = MsgrColors.muted)
            }
        }
    }
}

/** The row that opens the custom-list picker: the same box as a radio, with a plus where the dot would be. */
@Composable
internal fun NewListRow(onNewList: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        RowDivider()
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = StoryComposeDimens.rowMinHeight)
                .semantics { role = Role.Button }
                .clickable(onClick = onNewList)
                .testTag(StoryComposeTags.NEW_LIST)
                .padding(horizontal = StoryComposeDimens.rowSide),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(StoryComposeDimens.rowGap),
        ) {
            Icon(
                StoriesIcons.plus,
                contentDescription = null,
                tint = MsgrColors.accent,
                modifier = Modifier.size(StoryComposeDimens.radioSize),
            )
            Text(
                stringResource(R.string.story_compose_new_list),
                style = StoryComposeDimens.rowTitleStyle,
                color = MsgrColors.accent,
            )
        }
    }
}

@Composable
private fun RowDivider() {
    Box(Modifier.fillMaxWidth().height(StoryComposeDimens.rowLine).background(MsgrColors.border))
}

/** 20 dp ring (accent when selected, the radio-ring colour when not) with a 10 dp accent dot while selected. */
@Composable
private fun Radio(selected: Boolean) {
    val ring = if (selected) MsgrColors.accent else MsgrColors.radioRingOff
    Box(
        Modifier
            .size(StoryComposeDimens.radioSize)
            .border(StoryComposeDimens.radioStroke, ring, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(Modifier.size(StoryComposeDimens.radioDot).background(MsgrColors.accent, CircleShape))
        }
    }
}
