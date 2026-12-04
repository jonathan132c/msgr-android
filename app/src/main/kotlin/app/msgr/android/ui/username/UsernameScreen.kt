package app.msgr.android.ui.username

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import app.msgr.android.R
import app.msgr.android.ui.privacy.PrivacyIcons
import app.msgr.android.ui.theme.DISABLED_CONTENT_ALPHA
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentButtonColors
import app.msgr.android.ui.theme.accentFill
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.pressRaised
import app.msgr.core.settings.FindByNumber
import app.msgr.core.username.UsernameRules
import java.util.Locale

/** The Username screen's user actions; [UsernameRoute] turns each into a network call, a share or a clipboard write. */
interface UsernameActions {
    /** The header's "Back to privacy". */
    fun onBack()

    /** The nickname field changed to [value]. */
    fun onInput(value: String)

    /** "Save": reserve the typed nickname. */
    fun onSave()

    /** "Confirm": confirm the pending reservation. */
    fun onConfirm()

    /** "Share link". */
    fun onShare()

    /** "Copy". */
    fun onCopy()

    /** "Delete username" (opens the confirm dialog). */
    fun onDelete()
}

/**
 * Everything the Username screen shows. [username] is the confirmed `nickname.NN` (null when none); [input] the
 * nickname being typed; [reserved] and [countdown] the pending reservation, if any; [link] the shareable link of the
 * confirmed username; [findByNumber] gates the warning card.
 */
data class UsernameUiState(
    val username: String?,
    val input: String,
    val findByNumber: FindByNumber,
    val link: String?,
    val reserved: String? = null,
    val countdown: String? = null,
    val busy: Boolean = false,
    val notice: String? = null,
)

/**
 * Settings → Privacy → Username, per the Username artboard (MSGR-3.9-ANDROID). Pure: renders [state] and reports taps
 * through [actions], so an instrumented test drives it with no database or network. The artboard draws the confirmed
 * state; the Save → reserved → Confirm steps sit directly under the helper copy using the existing primary-button
 * tokens. The QR card, warning and bottom actions show only once a username is confirmed; the warning only when
 * find_by_number is Nobody. FLAG_SECURE is set by [UsernameRoute], not here, so the QR card can be captured in tests.
 */
@Composable
fun UsernameScreen(
    state: UsernameUiState,
    actions: UsernameActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
        modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .verticalScroll(rememberScrollState())
            .testTag(UsernameTags.ROOT),
    ) {
        UsernameHeader(onBack = actions::onBack)
        Column(
            modifier = Modifier.padding(horizontal = MsgrDimens.screenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.formSpacing),
        ) {
            Text(
                text = stringResource(R.string.username_intro),
                style = MsgrTypography.body,
                color = MsgrColors.muted,
            )
            FieldBlock(state, actions)
            ReserveBlock(state, actions)
            state.notice?.let { Notice(it) }
            val link = state.link
            if (state.username != null && link != null) {
                UsernameQrCard(link = link, onShare = actions::onShare, onCopy = actions::onCopy)
                if (state.findByNumber == FindByNumber.Nobody) WarningCard()
                BottomActions(busy = state.busy, onDelete = actions::onDelete)
            }
        }
    }
}

@Composable
private fun UsernameHeader(onBack: () -> Unit) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .height(MsgrDimens.settingsHeaderHeight)
            .padding(horizontal = MsgrDimens.settingsHeaderHorizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.settingsHeaderGap),
    ) {
        Box(
            modifier =
            Modifier
                .size(MsgrDimens.backButtonSize)
                .clickable(role = Role.Button, onClick = onBack)
                .testTag(UsernameTags.BACK),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = PrivacyIcons.back,
                contentDescription = stringResource(R.string.username_back),
                tint = MsgrColors.text,
                modifier = Modifier.size(MsgrDimens.backGlyphSize),
            )
        }
        Text(
            text = stringResource(R.string.username_title),
            style = MsgrTypography.screenTitle,
            color = MsgrColors.text,
            modifier = Modifier.semantics { heading() },
        )
    }
}

/** The label, the field with its discriminator chip, the two-digit helper and the inline validation error. */
@Composable
private fun FieldBlock(
    state: UsernameUiState,
    actions: UsernameActions,
) {
    val label = stringResource(R.string.username_field_label)
    Column(verticalArrangement = Arrangement.spacedBy(MsgrDimens.fieldLabelGap)) {
        // Drawn uppercase like a section header, but read in sentence case: no node carries the capitals.
        Text(
            text = label.uppercase(Locale.getDefault()),
            style = MsgrTypography.sectionHeader,
            color = MsgrColors.muted,
            modifier = Modifier.clearAndSetSemantics { text = AnnotatedString(label) },
        )
        UsernameField(
            value = state.input,
            chip = discriminatorChip(state),
            label = label,
            onValueChange = actions::onInput,
        )
        Text(
            text = stringResource(R.string.username_helper),
            style = MsgrTypography.caption,
            color = MsgrColors.muted,
        )
        if (state.input.isNotEmpty() && UsernameRules.checkNickname(state.input) == null) {
            Text(
                text = stringResource(R.string.username_invalid),
                style = MsgrTypography.caption,
                color = MsgrColors.warn,
                modifier = Modifier.testTag(UsernameTags.ERROR),
            )
        }
    }
}

/** ".NN" of the pending reservation, else of the confirmed username while the field still shows its nickname. */
@Composable
private fun discriminatorChip(state: UsernameUiState): String {
    val folded = UsernameRules.checkNickname(state.input)
    val shown =
        state.reserved ?: state.username?.takeIf { folded != null && UsernameRules.nickname(it) == folded }
    return shown?.let { "." + UsernameRules.discriminator(it) } ?: stringResource(R.string.username_discriminator_none)
}

@Composable
private fun UsernameField(
    value: String,
    chip: String,
    label: String,
    onValueChange: (String) -> Unit,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .height(MsgrDimens.usernameFieldHeight)
            .background(MsgrColors.surface, RoundedCornerShape(MsgrDimens.usernameFieldCorner))
            .border(
                MsgrDimens.usernameFieldBorder,
                MsgrColors.accent,
                RoundedCornerShape(MsgrDimens.usernameFieldCorner),
            ).padding(horizontal = MsgrDimens.usernameFieldPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = MsgrTypography.monoField.copy(color = MsgrColors.text),
            cursorBrush = SolidColor(MsgrColors.accent),
            keyboardOptions =
            KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Done,
            ),
            modifier =
            Modifier
                .weight(1f)
                .semantics { contentDescription = label }
                .testTag(UsernameTags.FIELD),
        )
        Text(
            text = chip,
            style = MsgrTypography.monoField,
            color = MsgrColors.accent,
            modifier = Modifier.testTag(UsernameTags.CHIP),
        )
    }
}

/** Save, and — while a reservation is pending — the assigned username, its countdown and Confirm. */
@Composable
private fun ReserveBlock(
    state: UsernameUiState,
    actions: UsernameActions,
) {
    PrimaryButton(
        text = stringResource(R.string.username_save),
        enabled = !state.busy && UsernameRules.checkNickname(state.input) != null,
        tag = UsernameTags.SAVE,
        onClick = actions::onSave,
    )
    val reserved = state.reserved ?: return
    Text(
        text = stringResource(R.string.username_reserved_as, reserved),
        style = MsgrTypography.mono,
        color = MsgrColors.accent,
        modifier = Modifier.testTag(UsernameTags.RESERVED),
    )
    state.countdown?.let {
        Text(
            text = stringResource(R.string.username_countdown, it),
            style = MsgrTypography.caption,
            color = MsgrColors.muted,
            modifier = Modifier.testTag(UsernameTags.COUNTDOWN),
        )
    }
    PrimaryButton(
        text = stringResource(R.string.username_confirm),
        enabled = !state.busy,
        tag = UsernameTags.CONFIRM,
        onClick = actions::onConfirm,
    )
}

@Composable
private fun PrimaryButton(
    text: String,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(MsgrDimens.actionButtonCorner),
        colors = accentButtonColors(),
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .accentFill(accentFillBrush(), RoundedCornerShape(MsgrDimens.actionButtonCorner), enabled)
            .testTag(tag),
    ) {
        Text(text = text, style = MsgrTypography.bodyStrong)
    }
}

/** The warning card, shown only when find_by_number is Nobody: deleting would leave no way to be reached. */
@Composable
private fun WarningCard() {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .background(MsgrColors.warnSurface, RoundedCornerShape(MsgrDimens.warnCardCorner))
            .padding(MsgrDimens.warnCardPadding)
            .testTag(UsernameTags.WARNING),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.warnIconGap),
    ) {
        Icon(
            imageVector = UsernameIcons.warning,
            contentDescription = null,
            tint = MsgrColors.warn,
            modifier = Modifier.size(MsgrDimens.warnIconSize),
        )
        Text(
            text = stringResource(R.string.username_warning),
            style = MsgrTypography.warning,
            color = MsgrColors.warn,
        )
    }
}

/** "Reset link and QR code" (disabled until rotatable links, MSGR-2.4-SERVER) and the warn "Delete username". */
@Composable
private fun BottomActions(
    busy: Boolean,
    onDelete: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(MsgrDimens.actionButtonGap)) {
        Button(
            onClick = {},
            enabled = false,
            shape = RoundedCornerShape(MsgrDimens.actionButtonCorner),
            colors =
            ButtonDefaults.buttonColors(
                disabledContainerColor = MsgrColors.surface,
                disabledContentColor = MsgrColors.text.copy(alpha = DISABLED_CONTENT_ALPHA),
            ),
            modifier =
            Modifier
                .fillMaxWidth()
                .height(MsgrDimens.actionButtonHeight)
                .testTag(UsernameTags.RESET),
        ) {
            Text(text = stringResource(R.string.username_reset), style = MsgrTypography.bodyStrong)
        }
        Text(
            text = stringResource(R.string.username_reset_caption),
            style = MsgrTypography.caption,
            color = MsgrColors.muted,
            modifier = Modifier.align(Alignment.CenterHorizontally).testTag(UsernameTags.RESET_CAPTION),
        )
        Button(
            onClick = onDelete,
            enabled = !busy,
            shape = RoundedCornerShape(MsgrDimens.actionButtonCorner),
            colors =
            ButtonDefaults.buttonColors(
                containerColor = MsgrColors.background,
                contentColor = MsgrColors.warn,
                disabledContainerColor = MsgrColors.background,
                disabledContentColor = MsgrColors.warn.copy(alpha = DISABLED_CONTENT_ALPHA),
            ),
            modifier =
            Modifier
                .fillMaxWidth()
                .height(MsgrDimens.actionButtonHeight)
                // MSGR-27.2-ANDROID: a background-coloured (no-fill) button presses with the raised fill.
                .pressRaised(RoundedCornerShape(MsgrDimens.actionButtonCorner), enabled = !busy)
                .testTag(UsernameTags.DELETE),
        ) {
            Text(text = stringResource(R.string.username_delete), style = MsgrTypography.bodyStrong)
        }
    }
}

@Composable
private fun Notice(text: String) {
    Text(
        text = text,
        style = MsgrTypography.caption,
        color = MsgrColors.warn,
        modifier =
        Modifier
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(UsernameTags.NOTICE),
    )
}
