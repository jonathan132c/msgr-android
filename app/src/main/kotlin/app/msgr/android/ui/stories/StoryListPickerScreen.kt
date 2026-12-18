package app.msgr.android.ui.stories

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.msgr.android.R
import app.msgr.android.ui.group.AddMembersChip
import app.msgr.android.ui.group.AddMembersSearch
import app.msgr.android.ui.group.PersonRow
import app.msgr.android.ui.group.SelectedChips
import app.msgr.android.ui.theme.DISABLED_CONTENT_ALPHA
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.StoryComposeDimens
import app.msgr.core.groups.AddMembersRow

/** What the custom-list picker draws (MSGR-23.8-ANDROID): the list's name, the search, the people and the Save gate. */
internal data class StoryListPickerUi(
    val name: String,
    val query: String,
    val rows: List<AddMembersRow>,
    val chips: List<AddMembersChip>,
    val canSave: Boolean,
)

/** What its controls do. */
internal interface StoryListPickerActions {
    fun onBack()

    fun onName(name: String)

    fun onQuery(query: String)

    fun onToggle(aci: String)

    fun onSave()
}

/**
 * The "New custom list" picker (MSGR-23.8-ANDROID): a name field over MSGR-6.4's Recent chats picker — the same search,
 * chips and person rows as Add members, so the two cannot drift apart. Save is disabled until the list has a name and
 * at least one person. Stateless; [StoryListPickerRoute] owns the values.
 */
@Composable
internal fun StoryListPickerScreen(
    ui: StoryListPickerUi,
    actions: StoryListPickerActions,
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .testTag(StoryComposeTags.LIST_PICKER),
    ) {
        PickerHeader(ui.canSave, actions)
        NameField(ui.name, actions::onName)
        AddMembersSearch(ui.query, actions::onQuery)
        if (ui.chips.isNotEmpty()) SelectedChips(ui.chips, actions::onToggle)
        if (ui.rows.isEmpty()) {
            Text(
                stringResource(R.string.story_list_empty),
                style = MsgrTypography.body,
                color = MsgrColors.muted,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(StoryComposeDimens.canvasMargin),
            )
        }
        LazyColumn(Modifier.weight(1f)) {
            items(ui.rows, key = { it.aci }) { row -> PersonRow(row, actions::onToggle) }
        }
    }
}

@Composable
private fun PickerHeader(
    canSave: Boolean,
    actions: StoryListPickerActions,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = StoryComposeDimens.headerHeight)
            .padding(horizontal = StoryComposeDimens.headerSide),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        HeaderButton(
            stringResource(R.string.story_list_back),
            enabled = true,
            color = MsgrColors.text,
            tag = StoryComposeTags.LIST_BACK,
            onClick = actions::onBack,
        )
        Text(stringResource(R.string.story_list_title), style = MsgrTypography.title, color = MsgrColors.text)
        HeaderButton(
            stringResource(R.string.story_list_save),
            enabled = canSave,
            color = MsgrColors.accent,
            tag = StoryComposeTags.LIST_SAVE,
            onClick = actions::onSave,
        )
    }
}

@Composable
private fun HeaderButton(
    label: String,
    enabled: Boolean,
    color: Color,
    tag: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .heightIn(min = MinTouchTarget)
            .alpha(if (enabled) 1f else DISABLED_CONTENT_ALPHA)
            .semantics { role = Role.Button }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = StoryComposeDimens.captionPadding)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MsgrTypography.bodyStrong, color = color)
    }
}

@Composable
private fun NameField(
    name: String,
    onName: (String) -> Unit,
) {
    val hint = stringResource(R.string.story_list_name)
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = StoryComposeDimens.canvasMargin, vertical = StoryComposeDimens.cardHeaderBottom)
            .border(1.dp, MsgrColors.border, RoundedCornerShape(StoryComposeDimens.captionRadius))
            .padding(StoryComposeDimens.captionPadding),
    ) {
        BasicTextField(
            value = name,
            onValueChange = onName,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = hint }
                .testTag(StoryComposeTags.LIST_NAME),
            singleLine = true,
            textStyle = StoryComposeDimens.dialogFieldStyle.copy(color = MsgrColors.text),
            cursorBrush = SolidColor(MsgrColors.accent),
            decorationBox = { field ->
                if (name.isEmpty()) Text(hint, style = StoryComposeDimens.dialogFieldStyle, color = MsgrColors.muted)
                field()
            },
        )
    }
}
