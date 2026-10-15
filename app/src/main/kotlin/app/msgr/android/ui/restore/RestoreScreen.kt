package app.msgr.android.ui.restore

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import app.msgr.android.R
import app.msgr.android.ui.backups.BackupsTags
import app.msgr.android.ui.theme.DISABLED_CONTENT_ALPHA
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.backup.RecoveryKey

/**
 * The fresh-install restore offer (MSGR-9.2-ANDROID), shown right after registration succeeds and BEFORE the chat
 * list: "Restore from backup" opens the key entry — one grouped field (4-character groups, as the key was shown) that
 * keeps only the alphabet's characters, lowercased, up to 64 — and "Not now" goes on to the chats. Pure: the route
 * derives, downloads and imports. Values come from the theme tokens, in the Backups artboard's layout.
 */
// detekt LongParameterList: the four user events plus the state and modifier.
@Suppress("LongParameterList")
@Composable
fun RestoreScreen(
    state: RestoreUiState,
    onStart: () -> Unit,
    onInput: (String) -> Unit,
    onSubmit: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
        modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MsgrDimens.screenHorizontalPadding, vertical = MsgrDimens.backupsBottomPadding),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.backupsGap),
    ) {
        Text(
            text = stringResource(R.string.restore_title),
            style = MsgrTypography.backupsTitle,
            color = MsgrColors.text,
            modifier = Modifier.semantics { heading() },
        )
        if (state.entering) {
            KeyField(state.input, onInput)
            Muted(stringResource(R.string.restore_key_helper))
        } else {
            Muted(stringResource(R.string.restore_offer))
        }
        state.notice?.let { notice ->
            Text(
                text = notice,
                style = MsgrTypography.caption,
                color = MsgrColors.warn,
                modifier =
                Modifier
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag(BackupsTags.RESTORE_NOTICE),
            )
        }
        if (state.busy) {
            Text(text = stringResource(R.string.restore_working), style = MsgrTypography.body, color = MsgrColors.text)
        }
        if (state.entering) {
            val ready = state.complete && !state.busy
            Action(stringResource(R.string.restore_submit), ready, onSubmit, BackupsTags.RESTORE_SUBMIT)
        } else {
            Action(stringResource(R.string.restore_start), !state.busy, onStart, BackupsTags.RESTORE_START)
        }
        Action(stringResource(R.string.restore_skip), !state.busy, onSkip, BackupsTags.RESTORE_SKIP, primary = false)
    }
}

@Composable
private fun Muted(text: String) {
    Text(text = text, style = MsgrTypography.backupsIntro, color = MsgrColors.muted)
}

@Composable
private fun KeyField(
    value: String,
    onInput: (String) -> Unit,
) {
    val label = stringResource(R.string.restore_key_label)
    val shape = RoundedCornerShape(MsgrDimens.usernameFieldCorner)
    Column(verticalArrangement = Arrangement.spacedBy(MsgrDimens.fieldLabelGap)) {
        Text(text = label, style = MsgrTypography.caption, color = MsgrColors.muted)
        BasicTextField(
            value = value,
            onValueChange = { typed -> onInput(keyInput(typed)) },
            textStyle = MsgrTypography.recoveryKey.copy(color = MsgrColors.text),
            cursorBrush = SolidColor(MsgrColors.accent),
            visualTransformation = GroupedKey,
            keyboardOptions =
            KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
            ),
            modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = MsgrDimens.usernameFieldHeight)
                .border(MsgrDimens.usernameFieldBorder, MsgrColors.accent, shape)
                .padding(MsgrDimens.usernameFieldPadding)
                .semantics { contentDescription = label }
                .testTag(BackupsTags.RESTORE_FIELD),
        )
    }
}

@Composable
private fun Action(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    tag: String,
    primary: Boolean = true,
) {
    Box(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = if (primary) MsgrDimens.primaryButtonHeight else MsgrDimens.actionButtonHeight)
            .background(
                if (primary) MsgrColors.accent else MsgrColors.surface2,
                RoundedCornerShape(if (primary) MsgrDimens.primaryButtonCorner else MsgrDimens.actionButtonCorner),
            ).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else DISABLED_CONTENT_ALPHA)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = if (primary) MsgrTypography.rowTitle else MsgrTypography.bodyStrong,
            color = if (primary) MsgrColors.onAccent else MsgrColors.text,
        )
    }
}

/** What the key field keeps of [typed]: only the alphabet's characters, lowercased, at most 64 (spaces dropped). */
internal fun keyInput(typed: String): String {
    val kept = RecoveryKey.normalize(typed).filter(RecoveryKey::isKeyChar)
    return kept.take(RecoveryKey.KEY_CHARS)
}

/** Shows the kept characters in 4-character groups, as the key was displayed; the stored value has no spaces. */
private object GroupedKey : VisualTransformation {
    private const val GROUP = RecoveryKey.GROUP_CHARS

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val grouped = raw.chunked(GROUP).joinToString(" ")
        val mapping =
            object : OffsetMapping {
                override fun originalToTransformed(offset: Int): Int = minOf(offset + offset / GROUP, grouped.length)

                override fun transformedToOriginal(offset: Int): Int {
                    val original = offset - offset / (GROUP + 1)
                    return original.coerceIn(0, raw.length)
                }
            }
        return TransformedText(AnnotatedString(grouped), mapping)
    }
}
