package app.msgr.android.ui.conversation

import androidx.annotation.StringRes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.privacy.PrivacyIcons
import app.msgr.android.ui.theme.DISABLED_CONTENT_ALPHA
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.pressFill
import app.msgr.core.conversation.TimerOptions
import app.msgr.core.conversation.formatTimer

/** Which timer the screen sets: one conversation's, or default_timer_s for new chats (Privacy's row). */
enum class TimerMode {
    Conversation,
    Default,
}

/**
 * What the Timer screen shows: the timer now in force ([seconds], 0 = off; null while it is still loading, when no
 * option is drawn as selected — MSGR-11.26-ANDROID), and whether a pick can be stored yet.
 */
data class TimerUiState(
    val seconds: Int?,
    val mode: TimerMode = TimerMode.Conversation,
    val enabled: Boolean = true,
)

/** The Timer screen's events; TimerRoute / DefaultTimerRoute turn them into writes. */
interface TimerActions {
    /** The header's back button. */
    fun onBack()

    /** A timer of [seconds] (0 = off) was picked: a preset row, or a custom time confirmed in the picker. */
    fun onSelect(seconds: Int)
}

/**
 * "Disappearing messages" per the Timer artboard (MSGR-5.2-ANDROID): the back button and title, the intro, ONE rounded
 * radio group of exactly nine 50dp rows (Off, 30 seconds, 5 minutes, 1 hour, 8 hours, 1 day, 1 week, 4 weeks, Custom
 * time — labels from :core's formatTimer), and ONE bordered explanation card (For you / For them / Backups). "Custom
 * time" opens the number + unit picker bounded to 1 second .. 4 weeks; a timer that is no preset shows as Custom time
 * with its value. Stateless but for that picker; every visual value comes from the theme tokens.
 */
@Composable
fun TimerScreen(
    state: TimerUiState,
    actions: TimerActions,
    modifier: Modifier = Modifier,
) {
    var picking by remember { mutableStateOf(false) }
    val conversation = state.mode == TimerMode.Conversation
    Column(
        modifier =
        modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .verticalScroll(rememberScrollState())
            .testTag(TimerTags.ROOT),
    ) {
        TimerHeader(
            title = if (conversation) R.string.timer_title else R.string.timer_default_title,
            back = if (conversation) R.string.timer_back else R.string.timer_default_back,
            onBack = actions::onBack,
            backTag = TimerTags.BACK,
        )
        Column(
            modifier = Modifier.padding(horizontal = MsgrDimens.screenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.timerScreenGap),
        ) {
            Text(
                text = stringResource(if (conversation) R.string.timer_intro else R.string.timer_default_intro),
                style = MsgrTypography.body,
                color = MsgrColors.muted,
            )
            TimerOptionsCard(state, onSelect = actions::onSelect, onCustom = { picking = true })
            TimerNotes()
        }
    }
    if (picking) {
        TimerCustomDialog(
            onConfirm = { seconds ->
                picking = false
                actions.onSelect(seconds)
            },
            onDismiss = { picking = false },
        )
    }
}

/**
 * A settings picker's header: the back button (tagged [backTag]) and the [title] heading. Shared with the Appearance
 * screen (MSGR-11.199-ANDROID), so both pickers keep one header.
 */
@Composable
internal fun TimerHeader(
    @StringRes title: Int,
    @StringRes back: Int,
    onBack: () -> Unit,
    backTag: String,
) {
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
                .testTag(backTag),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = PrivacyIcons.back,
                contentDescription = stringResource(back),
                tint = MsgrColors.text,
                modifier = Modifier.size(MsgrDimens.backGlyphSize),
            )
        }
        Text(
            text = stringResource(title),
            style = MsgrTypography.screenTitle,
            color = MsgrColors.text,
            modifier = Modifier.semantics { heading() },
        )
    }
}

/** The radio group: the eight presets, then Custom time — selected when the timer is no preset. */
@Composable
private fun TimerOptionsCard(
    state: TimerUiState,
    onSelect: (Int) -> Unit,
    onCustom: () -> Unit,
) {
    val group = stringResource(R.string.timer_options)
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(MsgrDimens.timerCardCorner))
            .background(MsgrColors.surface)
            .semantics { contentDescription = group }
            .selectableGroup()
            .testTag(TimerTags.OPTIONS),
    ) {
        TimerOptions.PRESETS.forEach { seconds ->
            TimerOptionRow(
                label = formatTimer(seconds),
                selected = state.seconds == seconds,
                enabled = state.enabled,
                onClick = { onSelect(seconds) },
                modifier = Modifier.testTag(TimerTags.option(seconds)),
            )
            RowDivider()
        }
        val seconds = state.seconds
        val custom = seconds != null && !TimerOptions.isPreset(seconds)
        TimerOptionRow(
            label = TimerOptions.CUSTOM_LABEL,
            value = if (seconds != null && custom) formatTimer(seconds) else null,
            selected = custom,
            enabled = state.enabled,
            onClick = onCustom,
            modifier = Modifier.testTag(TimerTags.CUSTOM),
        )
    }
}

/** The artboard's 1px rule between rows, in the screen background color (also the Appearance screen's). */
@Composable
internal fun RowDivider() {
    Box(
        modifier =
        Modifier
            .fillMaxWidth()
            .height(MsgrDimens.timerRowDivider)
            .background(MsgrColors.background),
    )
}

/**
 * One 50dp option: its label (600 when selected) on the selected tint, then the radio. A disabled row (the timer or
 * the runtime still loading) draws its label and radio at [DISABLED_CONTENT_ALPHA], so it does not look tappable
 * (MSGR-11.26-ANDROID).
 */
// detekt LongParameterList: a Compose row API — each parameter is one independent visual input, most defaulted.
@Suppress("LongParameterList")
@Composable
internal fun TimerOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    enabled: Boolean = true,
) {
    // MSGR-27.2-ANDROID: the row's presses also grow its selected radio dot. A selected row's tint is its press
    // surface, so the theme indication's raised fill never covers it while held.
    val interactions = remember { MutableInteractionSource() }
    Row(
        modifier =
        modifier
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.timerRowHeight)
            .then(
                if (selected) {
                    Modifier.pressFill(
                        SolidColor(MsgrColors.timerSelectedRow),
                        interactions = interactions,
                        enabled = enabled,
                    )
                } else {
                    Modifier.background(MsgrColors.surface)
                },
            )
            .selectable(
                selected = selected,
                interactionSource = interactions,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = MsgrDimens.timerRowPadding)
            .alpha(if (enabled) 1f else DISABLED_CONTENT_ALPHA),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.settingsRowGap),
    ) {
        Text(
            text = label,
            style = if (selected) MsgrTypography.bodyStrong else MsgrTypography.body,
            color = MsgrColors.text,
            modifier = Modifier.weight(1f),
        )
        if (value != null) Text(text = value, style = MsgrTypography.body, color = MsgrColors.muted)
        Radio(selected, interactions)
    }
}

/**
 * The 22dp radio: a muted ring when off; when on, an accent ring filled with the accent fade (MSGR-27.11-ANDROID),
 * which grows 1dp with the row's [press] (MSGR-27.2-ANDROID) — unclipped, still drawn over the ring as before.
 */
@Composable
private fun Radio(
    selected: Boolean,
    press: InteractionSource,
) {
    val color = if (selected) MsgrColors.accent else MsgrColors.radioRingOff
    Box(
        modifier =
        Modifier
            .size(MsgrDimens.radioSize)
            .border(MsgrDimens.radioRing, color, CircleShape)
            .then(if (selected) Modifier.pressFill(accentFillBrush(), CircleShape, press) else Modifier),
    )
}

/** ONE bordered card of three label + text rows, as the artboard draws it. */
@Composable
private fun TimerNotes() {
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .border(MsgrDimens.timerNoteBorder, MsgrColors.border, RoundedCornerShape(MsgrDimens.timerNoteCorner))
            .padding(
                horizontal = MsgrDimens.timerNoteHorizontalPadding,
                vertical = MsgrDimens.timerNoteVerticalPadding,
            ).testTag(TimerTags.NOTES),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.timerNoteGap),
    ) {
        NoteRow(R.string.timer_for_you, R.string.timer_for_you_text)
        NoteRow(R.string.timer_for_them, R.string.timer_for_them_text)
        NoteRow(R.string.timer_backups, R.string.timer_backups_text)
    }
}

/** "For you  The countdown starts when you send.": an accent label column, then the muted text; read as one. */
@Composable
private fun NoteRow(
    @StringRes label: Int,
    @StringRes text: Int,
) {
    Row(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.timerNoteGap),
    ) {
        Text(
            text = stringResource(label),
            style = MsgrTypography.noteLabel,
            color = MsgrColors.accent,
            modifier = Modifier.width(MsgrDimens.timerNoteLabelWidth),
        )
        Text(text = stringResource(text), style = MsgrTypography.note, color = MsgrColors.muted)
    }
}
