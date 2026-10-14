package app.msgr.android.ui.conversation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.conversation.TimerOptions
import app.msgr.core.conversation.TimerUnit

/** Digits kept in the number field: enough for 2 419 200 seconds, the largest custom time. */
private const val MAX_AMOUNT_DIGITS = 7

/**
 * The "Custom time" picker (MSGR-5.2-ANDROID): a number and a unit, bounded to 1 second .. 4 weeks by :core's
 * [TimerOptions.custom]; an out-of-range pick says so inline and is never handed on. Not drawn on the Timer artboard,
 * so it stays minimal: the same surface, type and radio rows as the screen behind it.
 */
@Composable
fun TimerCustomDialog(
    onConfirm: (seconds: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var amount by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf(TimerUnit.Days) }
    var outOfRange by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MsgrColors.surface,
        title = { Text(TimerOptions.CUSTOM_LABEL, style = MsgrTypography.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MsgrDimens.formSpacing)) {
                OutlinedTextField(
                    value = amount,
                    onValueChange = { typed ->
                        amount = typed.filter(Char::isDigit).take(MAX_AMOUNT_DIGITS)
                        outOfRange = false
                    },
                    label = { Text(stringResource(R.string.timer_custom_amount)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = MsgrTypography.body,
                    modifier = Modifier.fillMaxWidth().testTag(TimerTags.CUSTOM_AMOUNT),
                )
                UnitRows(unit) {
                    unit = it
                    outOfRange = false
                }
                if (outOfRange) {
                    Text(
                        text = stringResource(R.string.timer_custom_out_of_range),
                        style = MsgrTypography.caption,
                        color = MsgrColors.warn,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val seconds = amount.toLongOrNull()?.let { TimerOptions.custom(it, unit) }
                    if (seconds == null) outOfRange = true else onConfirm(seconds)
                },
                modifier = Modifier.testTag(TimerTags.CUSTOM_SET),
            ) { Text(stringResource(R.string.timer_custom_set)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.timer_custom_cancel)) }
        },
    )
}

/** The five units as radio rows, styled like the Timer screen's options. */
@Composable
private fun UnitRows(
    unit: TimerUnit,
    onPick: (TimerUnit) -> Unit,
) {
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(MsgrDimens.timerCardCorner))
            .selectableGroup(),
    ) {
        TimerUnit.entries.forEach { option ->
            TimerOptionRow(
                label = stringResource(option.label()),
                selected = unit == option,
                onClick = { onPick(option) },
                modifier = Modifier.testTag(TimerTags.unit(option.name)),
            )
        }
    }
}

private fun TimerUnit.label(): Int = when (this) {
    TimerUnit.Seconds -> R.string.timer_custom_seconds
    TimerUnit.Minutes -> R.string.timer_custom_minutes
    TimerUnit.Hours -> R.string.timer_custom_hours
    TimerUnit.Days -> R.string.timer_custom_days
    TimerUnit.Weeks -> R.string.timer_custom_weeks
}
