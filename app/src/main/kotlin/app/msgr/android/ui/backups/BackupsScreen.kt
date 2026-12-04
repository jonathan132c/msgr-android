// detekt TooManyFunctions: one private composable per block of the Backups artboard (header, key card, tier cards,
// acknowledgement, buttons), so the screen reads like the artboard; splitting the file would scatter one layout.
@file:Suppress("TooManyFunctions")

package app.msgr.android.ui.backups

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import app.msgr.android.R
import app.msgr.android.ui.privacy.PrivacyIcons
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.warnFillBrush
import app.msgr.core.backup.BackupTier
import java.util.Locale

/**
 * Which part of the Backups artboard shows: a spinner while the settings are being read, an error with "Try again"
 * once msgr.db could not open (MSGR-11.30-ANDROID), the tier choice, the key (with its acknowledgement), or backups on.
 */
enum class BackupsStep { Loading, Error, Tier, Key, On }

/** What the Backups screen renders; [keyGroups] are the recovery key's 16 groups, held only in memory. */
data class BackupsUiState(
    val step: BackupsStep,
    val keyGroups: List<String> = emptyList(),
    val tier: BackupTier = BackupTier.Free,
    val acknowledged: Boolean = false,
    val busy: Boolean = false,
    val lastBackup: String? = null,
    val notice: String? = null,
) {
    /** Never the key. */
    override fun toString(): String = "BackupsUiState(step=$step, tier=$tier, acknowledged=$acknowledged)"
}

/** The Backups screen's user actions; [BackupsRoute] turns each into a clipboard, share, print or network call. */
interface BackupsActions {
    /** "Back to privacy". */
    fun onBack()

    /** A tier card chosen. */
    fun onTier(tier: BackupTier)

    /** Step 1's Continue: on to the key. */
    fun onContinue()

    /** "Copy recovery key": a sensitive clip, cleared after 60 s. */
    fun onCopy()

    /** "Password manager": the system share sheet, text/plain. */
    fun onPasswordManager()

    /** "Print or write down": a print job of the key page. */
    fun onPrint()

    /** The acknowledgement checkbox set to [checked]. */
    fun onAcknowledge(checked: Boolean)

    /** "Turn on backups" (enabled only once acknowledged). */
    fun onTurnOn()

    /** "Turn off backups": deletes the stored copy. */
    fun onTurnOff()

    /** "Try again" after msgr.db could not open (MSGR-11.30-ANDROID): reads the settings again. */
    fun onRetry()
}

/**
 * Settings → Privacy → Secure backups (MSGR-9.2-ANDROID), per the Backups artboard (one 390x844 layout the steps
 * share): the header ("Secure backups · step N of 3" over the title), then step 1 the two tier cards, step 2 the
 * artboard itself — the explanation, the key card in mono 4-character groups, Password manager / Print or write down,
 * the tier cards, and the acknowledgement that gates "Turn on backups" (step 3 once ticked) — and, while backups are
 * on, the last backup and "Turn off backups". The bottom action and the footer stay pinned below the scrolling content,
 * as the artboard's margin-top:auto puts them. Before any step, a spinner while msgr.db's settings are read and, if it
 * could not open, an error with "Try again" (MSGR-11.30-ANDROID). Pure: [BackupsRoute] holds the key and runs
 * FLAG_SECURE. Every value comes from the theme tokens.
 */
@Composable
fun BackupsScreen(
    state: BackupsUiState,
    actions: BackupsActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
        modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .padding(bottom = MsgrDimens.backupsBottomPadding),
    ) {
        Column(
            modifier =
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .testTag(BackupsTags.ROOT),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.backupsGap),
        ) {
            when (state.step) {
                // MSGR-11.30-ANDROID: not "Save your recovery key" — nothing about the key is known yet.
                BackupsStep.Loading -> {
                    Header(null, stringResource(R.string.privacy_secure_backups), actions::onBack)
                    LoadingStep()
                }
                BackupsStep.Error -> {
                    Header(null, stringResource(R.string.privacy_secure_backups), actions::onBack)
                    ErrorStep()
                }
                BackupsStep.Tier -> TierStep(state, actions)
                BackupsStep.Key -> KeyStep(state, actions)
                BackupsStep.On -> OnStep(state, actions)
            }
        }
        BottomActions(state, actions)
    }
}

@Composable
private fun ColumnScope.TierStep(
    state: BackupsUiState,
    actions: BackupsActions,
) {
    val caption = stringResource(R.string.backups_step, STEP_TIER)
    Header(caption, stringResource(R.string.backups_choose_title), actions::onBack)
    Intro(stringResource(R.string.backups_choose_intro))
    TierCards(state.tier, actions::onTier)
}

@Composable
private fun ColumnScope.KeyStep(
    state: BackupsUiState,
    actions: BackupsActions,
) {
    val step = if (state.acknowledged) STEP_ACKNOWLEDGE else STEP_KEY
    Header(stringResource(R.string.backups_step, step), stringResource(R.string.backups_title), actions::onBack)
    Intro(stringResource(R.string.backups_intro))
    KeyCard(state.keyGroups, actions::onCopy)
    Row(
        modifier = Modifier.padding(horizontal = MsgrDimens.screenHorizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.backupsActionGap),
    ) {
        SecondaryButton(
            stringResource(R.string.backups_password_manager),
            actions::onPasswordManager,
            Modifier.weight(1f).testTag(BackupsTags.PASSWORD_MANAGER),
        )
        SecondaryButton(
            stringResource(R.string.backups_print),
            actions::onPrint,
            Modifier.weight(1f).testTag(BackupsTags.PRINT),
        )
    }
    TierCards(state.tier, actions::onTier)
    Acknowledgement(state.acknowledged, actions::onAcknowledge)
}

@Composable
private fun ColumnScope.OnStep(
    state: BackupsUiState,
    actions: BackupsActions,
) {
    Header(stringResource(R.string.privacy_secure_backups), stringResource(R.string.backups_on_title), actions::onBack)
    Intro(stringResource(R.string.backups_on_body))
    val last = state.lastBackup
    val never = stringResource(R.string.backups_never)
    Text(
        text = if (last != null) stringResource(R.string.backups_last, last) else never,
        style = MsgrTypography.body,
        color = MsgrColors.text,
        modifier = Modifier.padding(horizontal = MsgrDimens.screenHorizontalPadding),
    )
}

@Composable
private fun Header(
    caption: String?,
    title: String,
    onBack: () -> Unit,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.settingsHeaderHeight)
            .padding(horizontal = MsgrDimens.settingsHeaderHorizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.settingsHeaderGap),
    ) {
        Box(
            modifier =
            Modifier
                .size(MsgrDimens.backButtonSize)
                .clickable(role = Role.Button, onClick = onBack)
                .testTag(BackupsTags.BACK),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = PrivacyIcons.back,
                contentDescription = stringResource(R.string.backups_back),
                tint = MsgrColors.text,
                modifier = Modifier.size(MsgrDimens.backGlyphSize),
            )
        }
        Column {
            caption?.let { Text(text = it, style = MsgrTypography.caption, color = MsgrColors.muted) }
            Text(
                text = title,
                style = MsgrTypography.backupsTitle,
                color = MsgrColors.text,
                modifier = Modifier.semantics { heading() },
            )
        }
    }
}

@Composable
private fun Intro(text: String) {
    Text(
        text = text,
        style = MsgrTypography.backupsIntro,
        color = MsgrColors.muted,
        modifier = Modifier.padding(horizontal = MsgrDimens.screenHorizontalPadding),
    )
}

@Composable
private fun KeyCard(
    groups: List<String>,
    onCopy: () -> Unit,
) {
    Column(
        modifier =
        Modifier
            .padding(horizontal = MsgrDimens.screenHorizontalPadding)
            .fillMaxWidth()
            .background(MsgrColors.surface, RoundedCornerShape(MsgrDimens.keyCardCorner))
            .padding(MsgrDimens.keyCardPadding)
            .testTag(BackupsTags.KEY_CARD),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.keyCardGap),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val label = stringResource(R.string.backups_your_key)
            Text(
                text = label.uppercase(Locale.getDefault()),
                style = MsgrTypography.sectionHeader,
                color = MsgrColors.muted,
                modifier = Modifier.weight(1f).clearAndSetSemantics { text = AnnotatedString(label) },
            )
            Box(
                modifier =
                Modifier
                    .size(MinTouchTarget)
                    .clickable(role = Role.Button, onClick = onCopy)
                    .testTag(BackupsTags.COPY),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = BackupsIcons.copy,
                    contentDescription = stringResource(R.string.backups_copy),
                    tint = MsgrColors.accent,
                    modifier = Modifier.size(MsgrDimens.keyCopyGlyphSize),
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(MsgrDimens.keyGridRowGap)) {
            groups.chunked(GROUPS_PER_ROW).forEachIndexed { row, line ->
                Row(horizontalArrangement = Arrangement.spacedBy(MsgrDimens.keyGridColumnGap)) {
                    line.forEachIndexed { column, group ->
                        // The artboard's checkerboard: (row + index) even is text, odd is accent.
                        val index = row * GROUPS_PER_ROW + column
                        Text(
                            text = group,
                            style = MsgrTypography.recoveryKey,
                            color = if ((row + index) % 2 == 0) MsgrColors.text else MsgrColors.accent,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f).testTag(BackupsTags.KEY_GROUP),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TierCards(
    selected: BackupTier,
    onSelect: (BackupTier) -> Unit,
) {
    // MSGR-11.30-ANDROID: selectableGroup makes the two radio cards one group, so TalkBack reads "1 of 2".
    Row(
        modifier =
        Modifier
            .padding(horizontal = MsgrDimens.screenHorizontalPadding)
            .selectableGroup()
            .testTag(BackupsTags.TIERS),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.backupsActionGap),
    ) {
        TierCard(
            label = stringResource(R.string.backups_free_label),
            title = stringResource(R.string.backups_free_title),
            caption = stringResource(R.string.backups_free_caption),
            selected = selected == BackupTier.Free,
            onClick = { onSelect(BackupTier.Free) },
            modifier = Modifier.weight(1f).testTag(BackupsTags.TIER_FREE),
        )
        TierCard(
            label = stringResource(R.string.backups_paid_label),
            title = stringResource(R.string.backups_paid_title),
            caption = stringResource(R.string.backups_paid_caption),
            selected = selected == BackupTier.Paid,
            onClick = { onSelect(BackupTier.Paid) },
            modifier = Modifier.weight(1f).testTag(BackupsTags.TIER_PAID),
        )
    }
}

// detekt LongParameterList: a Compose card API — the three lines, its selection and its click.
@Suppress("LongParameterList")
@Composable
private fun TierCard(
    label: String,
    title: String,
    caption: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(MsgrDimens.tierCardCorner)
    Column(
        modifier =
        modifier
            .heightIn(min = MinTouchTarget)
            .background(if (selected) MsgrColors.tierSelected else Color.Transparent, shape)
            .border(MsgrDimens.tierCardBorder, if (selected) MsgrColors.accent else MsgrColors.border, shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(MsgrDimens.tierCardPadding),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.tierCardGap),
    ) {
        Text(text = label, style = MsgrTypography.badge, color = if (selected) MsgrColors.accent else MsgrColors.muted)
        Text(text = title, style = MsgrTypography.title, color = MsgrColors.text)
        Text(text = caption, style = MsgrTypography.caption, color = MsgrColors.muted)
    }
}

@Composable
private fun Acknowledgement(
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier =
        Modifier
            .padding(horizontal = MsgrDimens.screenHorizontalPadding)
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.settingsRowHeight)
            .background(MsgrColors.warnSurface, RoundedCornerShape(MsgrDimens.acknowledgeCorner))
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange)
            .padding(MsgrDimens.acknowledgePadding)
            .testTag(BackupsTags.ACKNOWLEDGE),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.acknowledgeGap),
    ) {
        val box = RoundedCornerShape(MsgrDimens.checkboxCorner)
        Box(
            modifier =
            Modifier
                .size(MsgrDimens.checkboxSize)
                // Checked, the box is a warn fill: the warn fade with an onWarn tick (MSGR-27.9-ANDROID).
                .background(if (checked) warnFillBrush() else SolidColor(Color.Transparent), box)
                // Checked, the border strokes the same fade, so no flat-warn ring frames it (MSGR-11.217-ANDROID).
                .border(MsgrDimens.checkboxBorder, if (checked) warnFillBrush() else SolidColor(MsgrColors.warn), box)
                .testTag(BackupsTags.ACKNOWLEDGE_BOX),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                Icon(
                    imageVector = BackupsIcons.check,
                    contentDescription = null,
                    tint = MsgrColors.onWarn,
                    modifier = Modifier.size(MsgrDimens.keyCopyGlyphSize),
                )
            }
        }
        Text(
            text = stringResource(R.string.backups_acknowledge),
            style = MsgrTypography.warning,
            color = MsgrColors.warn,
        )
    }
}

@Composable
private fun BottomActions(
    state: BackupsUiState,
    actions: BackupsActions,
) {
    Column(
        modifier = Modifier.padding(horizontal = MsgrDimens.screenHorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.footerGap),
    ) {
        state.notice?.let { notice ->
            Text(
                text = notice,
                style = MsgrTypography.caption,
                color = MsgrColors.warn,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(BackupsTags.NOTICE),
            )
        }
        when (state.step) {
            // No action until the settings are read: neither Continue nor Turn off can be right yet.
            BackupsStep.Loading -> Unit
            // The one action when msgr.db could not open: read it again (MSGR-11.30-ANDROID). Never Continue.
            BackupsStep.Error ->
                PrimaryButton(
                    stringResource(R.string.backups_retry),
                    true,
                    actions::onRetry,
                    BackupsTags.RETRY,
                )
            BackupsStep.Tier ->
                PrimaryButton(
                    stringResource(R.string.backups_continue),
                    !state.busy,
                    actions::onContinue,
                    BackupsTags.CONTINUE,
                )
            BackupsStep.Key ->
                PrimaryButton(
                    stringResource(R.string.backups_turn_on),
                    state.acknowledged && !state.busy,
                    actions::onTurnOn,
                    BackupsTags.TURN_ON,
                )
            BackupsStep.On ->
                SecondaryButton(
                    stringResource(R.string.backups_turn_off),
                    actions::onTurnOff,
                    Modifier.fillMaxWidth().testTag(BackupsTags.TURN_OFF),
                    enabled = !state.busy,
                )
        }
        Text(
            text = stringResource(R.string.backups_footer),
            style = MsgrTypography.caption,
            color = MsgrColors.muted,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Groups per row of the key grid (four rows of four). */
private const val GROUPS_PER_ROW = 4

/** The header's "step N of 3": 1 the tier, 2 the key, 3 once the loss of the key is acknowledged. */
private const val STEP_TIER = 1
private const val STEP_KEY = 2
private const val STEP_ACKNOWLEDGE = 3
