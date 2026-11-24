package app.msgr.android.ui.group

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.groups.AddMembersRules

// The AddMembers artboard's two overlays (MSGR-6.4-ANDROID): the confirm sheet and the done state, and the 52dp
// buttons they and the bottom bar share.

/**
 * A full-width button: [primary] is the accent fill with onAccent text, otherwise [MsgrColors.surface2] with text; a
 * disabled one is [MsgrColors.surface2] with muted text. 52dp ([MsgrDimens.primaryButtonHeight]) unless [height].
 * While [busy] (MSGR-11.65-ANDROID) a small spinner sits before the label, inside the button: the button keeps its
 * height, and the spinner has no semantics of its own, so screen readers hear only the label.
 */
// detekt LongParameterList: a button's label, look, tag, state, progress, size and action, each distinct.
@Suppress("LongParameterList")
@Composable
internal fun AddMembersButton(
    label: String,
    primary: Boolean,
    tag: String,
    enabled: Boolean = true,
    busy: Boolean = false,
    height: Dp = MsgrDimens.primaryButtonHeight,
    filled: Boolean = true,
    onClick: () -> Unit,
) {
    val fill =
        when {
            !filled -> MsgrColors.background
            primary && enabled -> MsgrColors.accent
            else -> MsgrColors.surface2
        }
    val ink =
        when {
            !enabled -> MsgrColors.muted
            primary && filled -> MsgrColors.onAccent
            else -> MsgrColors.text
        }
    Box(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = height)
            .clip(RoundedCornerShape(MsgrDimens.primaryButtonCorner))
            .background(fill)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(MsgrDimens.addMembersBusyGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (busy) {
                CircularProgressIndicator(
                    color = MsgrColors.accent,
                    strokeWidth = MsgrDimens.addMembersBusyStroke,
                    modifier =
                    Modifier
                        .size(MsgrDimens.addMembersBusySpinner)
                        .testTag(AddMembersTags.PROGRESS)
                        .clearAndSetSemantics {},
                )
            }
            Text(label, style = MsgrTypography.rowTitle, color = ink)
        }
    }
}

/**
 * "Add Mara and Jonas to Tenants Union?" with "Everyone in the group will see that you added them.", "Add to group"
 * and "Cancel", on the dimmed screen; a tap on the dim cancels. While the add runs ([AddMembersUi.busy],
 * MSGR-11.65-ANDROID) the confirm button shows a spinner and "Adding…", and neither Cancel nor the dim can close
 * it — the add cannot be called back, so the sheet stays until its outcome is known.
 */
@Composable
internal fun ConfirmSheet(
    ui: AddMembersUi,
    actions: AddMembersActions,
) {
    val names = AddMembersRules.joinNames(ui.selectedNames, stringResource(R.string.add_members_and))
    val pane = stringResource(R.string.add_members_confirm_label)
    val adding = stringResource(R.string.add_members_adding)
    val corner = MsgrDimens.folderSheetCorner
    Box(
        modifier =
        Modifier
            .fillMaxSize()
            .background(MsgrColors.sheetScrim)
            // A gesture, not a clickable: a clickable dim would merge the sheet (and its pane title) into itself.
            // Screen readers cancel with the sheet's own Cancel. Keyed on busy, so a running add's dim is inert.
            .pointerInput(ui.busy) { detectTapGestures { if (!ui.busy) actions.onCancel() } },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = corner, topEnd = corner))
                .background(MsgrColors.surface)
                // Taps on the sheet itself never reach the dim behind it.
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(
                    start = MsgrDimens.screenHorizontalPadding,
                    end = MsgrDimens.screenHorizontalPadding,
                    top = MsgrDimens.folderSheetTopPadding,
                    bottom = MsgrDimens.folderSheetBottomPadding,
                ).semantics { paneTitle = pane }
                .testTag(AddMembersTags.SHEET),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.folderSheetGap),
        ) {
            Text(
                stringResource(R.string.add_members_confirm_title, names, ui.groupName),
                style = MsgrTypography.sheetTitle,
                color = MsgrColors.text,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                stringResource(R.string.add_members_confirm_body),
                style = MsgrTypography.backupsIntro,
                color = MsgrColors.muted,
            )
            AddMembersButton(
                label = if (ui.busy) adding else stringResource(R.string.add_members_confirm),
                primary = true,
                tag = AddMembersTags.CONFIRM,
                enabled = !ui.busy,
                busy = ui.busy,
                onClick = actions::onConfirm,
            )
            AddMembersButton(
                label = stringResource(R.string.add_members_cancel),
                primary = false,
                tag = AddMembersTags.CANCEL,
                enabled = !ui.busy,
                onClick = actions::onCancel,
            )
        }
    }
}

/**
 * The done state over the whole screen: the tick, "2 people added", 'The group now shows "You added Mara and
 * Jonas".', "Back to group" and "Add more people". Announced as a status.
 */
@Composable
internal fun DoneState(
    names: List<String>,
    actions: AddMembersActions,
) {
    Column(
        modifier =
        Modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .pointerInput(Unit) { detectTapGestures { } }
            .padding(
                start = MsgrDimens.screenHorizontalPadding,
                end = MsgrDimens.screenHorizontalPadding,
                top = MsgrDimens.addMembersDoneTop,
                bottom = MsgrDimens.addMembersBarBottom,
            ).testTag(AddMembersTags.DONE),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.addMembersDoneGap),
    ) {
        DoneMessage(names, Modifier.fillMaxWidth().weight(1f))
        AddMembersButton(
            label = stringResource(R.string.add_members_back_to_group),
            primary = true,
            tag = AddMembersTags.BACK_TO_GROUP,
            onClick = actions::onBackToGroup,
        )
        AddMembersButton(
            label = stringResource(R.string.add_members_add_more),
            primary = false,
            tag = AddMembersTags.ADD_MORE,
            height = MsgrDimens.addMembersMoreHeight,
            filled = false,
            onClick = actions::onAddMore,
        )
    }
}

/** The done state's tick, "2 people added" and 'The group now shows "You added …".', read out once as a status. */
@Composable
private fun DoneMessage(
    names: List<String>,
    modifier: Modifier,
) {
    val joined = AddMembersRules.joinNames(names, stringResource(R.string.add_members_and))
    Column(
        modifier = modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.addMembersDoneInnerGap, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier =
            Modifier
                .size(MsgrDimens.addMembersDoneTile)
                .clip(RoundedCornerShape(MsgrDimens.addMembersDoneTileCorner))
                .background(MsgrColors.addMembersPill)
                .clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                GroupIcons.check,
                contentDescription = null,
                tint = MsgrColors.accent,
                modifier = Modifier.size(MsgrDimens.addMembersDoneTick),
            )
        }
        Text(
            pluralStringResource(R.plurals.add_members_done_title, names.size, names.size),
            style = MsgrTypography.screenTitle,
            color = MsgrColors.text,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.add_members_done_body, joined),
            style = MsgrTypography.backupsIntro,
            color = MsgrColors.muted,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = MsgrDimens.addMembersDoneTextWidth),
        )
    }
}
