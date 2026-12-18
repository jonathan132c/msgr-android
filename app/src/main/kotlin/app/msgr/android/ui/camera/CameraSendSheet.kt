package app.msgr.android.ui.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.accentFill
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.core.camera.CaptureSendPlan
import app.msgr.core.camera.SendButton
import app.msgr.core.camera.SendTarget

/**
 * The review screen's "Send to" sheet (CameraSend.dc.html's `section[aria-label="Send to"]`): a fixed 330dp panel with
 * 26dp top corners in the THEME's background — title and note, a local search, My story then the chats as checkbox
 * rows, and the Send button. [rows]' targets are null while msgr.db opens: a loading line, with My story offered only
 * when the Stories switch read on, or — once [SheetRows.failed] — a failure line and a Try again.
 * The rows, their order, what a search keeps and the button's state are :core's [app.msgr.core.camera.SendSheetRules];
 * this only draws them. The list scrolls inside the fixed height, so a large font never moves Send off the sheet.
 */
@Composable
internal fun CameraSendSheet(
    rows: SheetRows,
    state: CameraSendState,
    note: String,
    onSend: (CaptureSendPlan) -> Unit,
    modifier: Modifier = Modifier,
) {
    val targets = rows.targets
    val all = targets ?: if (rows.storyWhileLoading) listOf(SendTarget.MyStory) else emptyList()
    val shape = RoundedCornerShape(topStart = CameraSendDimens.sheetRadius, topEnd = CameraSendDimens.sheetRadius)
    Column(
        modifier =
        modifier
            .fillMaxWidth()
            .height(CameraSendDimens.sheetHeight)
            // Tagged before its padding, so the node's bounds are the whole 330dp sheet.
            .testTag(CameraTags.SEND_SHEET)
            .background(MsgrColors.background, shape)
            .padding(
                start = CameraSendDimens.sheetSide,
                top = CameraSendDimens.sheetTop,
                end = CameraSendDimens.sheetSide,
                bottom = CameraSendDimens.sheetBottom,
            ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.camera_send_title),
                style = CameraSendDimens.titleStyle,
                color = MsgrColors.text,
                modifier = Modifier.semantics { heading() }.testTag(CameraTags.SEND_TITLE),
            )
            Text(
                text = note,
                style = CameraSendDimens.noteStyle,
                color = MsgrColors.muted,
                modifier = Modifier.padding(start = CameraSendDimens.rowGap).testTag(CameraTags.SEND_NOTE),
            )
        }
        SearchField(state)
        RecipientList(all, loading = if (targets == null) rows else null, state, Modifier.weight(1f))
        val problem = state.problem
        if (problem != null) {
            val tooLarge = problem == CameraSendProblem.TooLarge
            val message = if (tooLarge) R.string.camera_send_too_large else R.string.camera_send_failed
            Text(
                text = stringResource(message),
                style = CameraSendDimens.noteStyle,
                color = MsgrColors.warn,
                modifier =
                Modifier
                    .padding(bottom = CameraSendDimens.searchGap)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag(CameraTags.SEND_ERROR),
            )
        }
        SendAction(state, all, onSend)
    }
}

/** `margin-top:10px;height:40px;border-radius:13px;background:var(--surface);gap:8px;padding:0 12px`, a 16px icon. */
@Composable
private fun SearchField(state: CameraSendState) {
    val hint = stringResource(R.string.camera_send_search)
    Row(
        modifier =
        Modifier
            .padding(top = CameraSendDimens.searchTop)
            .fillMaxWidth()
            .heightIn(min = CameraSendDimens.searchHeight)
            .background(MsgrColors.surface, RoundedCornerShape(CameraSendDimens.searchRadius))
            .padding(horizontal = CameraSendDimens.searchPadding),
        horizontalArrangement = Arrangement.spacedBy(CameraSendDimens.searchGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            CameraSendIcons.search,
            contentDescription = null,
            tint = MsgrColors.muted,
            modifier = Modifier.size(CameraSendDimens.searchIcon),
        )
        BasicTextField(
            value = state.query,
            onValueChange = { state.query = it },
            textStyle = CameraSendDimens.searchStyle.copy(color = MsgrColors.text),
            singleLine = true,
            cursorBrush = SolidColor(MsgrColors.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier.weight(1f).semantics { contentDescription = hint }.testTag(CameraTags.SEND_SEARCH),
            decorationBox = { field ->
                if (state.query.isEmpty()) {
                    Text(
                        hint,
                        style = CameraSendDimens.searchStyle,
                        color = MsgrColors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clearAndSetSemantics { },
                    )
                }
                field()
            },
        )
    }
}

/**
 * The sheet's rows: [targets] once read (null while they load). While they load, My story is offered only when
 * [storyWhileLoading]; [failed] means msgr.db or the messaging runtime did not open, and [onRetry] opens them again.
 */
internal class SheetRows(
    val targets: List<SendTarget>?,
    val storyWhileLoading: Boolean = false,
    val failed: Boolean = false,
    val onRetry: () -> Unit = {},
)

/** The rows; [loading] is non-null while the targets are not read, with the loading line or the failure under them. */
@Composable
private fun RecipientList(
    all: List<SendTarget>,
    loading: SheetRows?,
    state: CameraSendState,
    modifier: Modifier,
) {
    LazyColumn(modifier = modifier.padding(top = CameraSendDimens.listTop).testTag(CameraTags.SEND_LIST)) {
        items(state.visible(all), key = { it.key }) { target ->
            SendRow(
                target,
                checked = state.isChecked(target),
                onToggle = { state.toggle(target.key) },
                enabled = state.offered(target),
            )
        }
        when {
            loading == null -> Unit
            loading.failed -> item { LoadFailed(loading.onRetry) }
            else ->
                item {
                    Text(
                        text = stringResource(R.string.camera_send_loading),
                        style = CameraSendDimens.subtitleStyle,
                        color = MsgrColors.muted,
                        modifier = Modifier.padding(CameraSendDimens.rowPadding).testTag(CameraTags.SEND_LOADING),
                    )
                }
        }
    }
}

/** msgr.db or the runtime did not open: "Could not load your chats" (announced) and a 44dp Try again. */
@Composable
private fun LoadFailed(onRetry: () -> Unit) {
    Column(modifier = Modifier.padding(CameraSendDimens.rowPadding)) {
        Text(
            text = stringResource(R.string.camera_send_load_failed),
            style = CameraSendDimens.subtitleStyle,
            color = MsgrColors.warn,
            modifier =
            Modifier
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag(CameraTags.SEND_LOAD_FAILED),
        )
        Text(
            text = stringResource(R.string.camera_send_load_retry),
            style = CameraSendDimens.subtitleStyle,
            color = MsgrColors.accent,
            modifier =
            Modifier
                .heightIn(min = MinTouchTarget)
                .clickable(role = Role.Button, onClick = onRetry)
                .wrapContentHeight(Alignment.CenterVertically)
                .testTag(CameraTags.SEND_LOAD_RETRY),
        )
    }
}

/**
 * `height:50px;border-radius:17px;font:600 16px`: "Choose who to send to" on the raised fill and muted ink, disabled,
 * with nobody picked; "Send to N" on the accent fade with an 18dp arrow once someone is. While the send runs it says
 * "Sending…" with a progress ring in place of the arrow and cannot be tapped again. The text IS the label TalkBack
 * reads.
 */
@Composable
private fun SendAction(
    state: CameraSendState,
    all: List<SendTarget>,
    onSend: (CaptureSendPlan) -> Unit,
) {
    val button = state.button(all)
    val enabled = button is SendButton.SendTo && !state.sending && !state.held
    val shape = RoundedCornerShape(CameraSendDimens.sendRadius)
    val label =
        when {
            state.sending -> stringResource(R.string.camera_send_sending)
            state.held -> stringResource(R.string.camera_send_finding_faces)
            button is SendButton.SendTo -> stringResource(R.string.camera_send_to, button.count)
            else -> stringResource(R.string.camera_send_choose)
        }
    val filled = button is SendButton.SendTo
    val ink = if (filled) MsgrColors.onAccent else MsgrColors.muted
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = CameraSendDimens.sendHeight)
            .then(
                if (filled) {
                    Modifier.accentFill(accentFillBrush(), shape)
                } else {
                    Modifier.background(MsgrColors.raised, shape)
                },
            ).clickable(enabled = enabled, role = Role.Button) { state.begin(all)?.let(onSend) }
            .testTag(CameraTags.SEND_BUTTON),
        horizontalArrangement = Arrangement.spacedBy(CameraSendDimens.sendGap, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = CameraSendDimens.sendStyle, color = ink)
        if (state.sending || state.held) {
            CircularProgressIndicator(
                modifier = Modifier.size(CameraSendDimens.progress).testTag(CameraTags.SEND_PROGRESS),
                color = ink,
                strokeWidth = CameraSendDimens.progressStroke,
            )
        } else {
            Icon(CameraSendIcons.arrow, contentDescription = null, tint = ink)
        }
    }
}
