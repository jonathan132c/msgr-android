package app.msgr.android.ui.registration

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentButtonColors
import app.msgr.android.ui.theme.accentFill
import app.msgr.android.ui.theme.accentFillBrush
import kotlinx.coroutines.delay

/**
 * The shared frame of the phone, code and PIN screens: heading + body + content, and — because every one of them
 * shows a secret (number, code, PIN) — [SecureWindow], so FLAG_SECURE is structural rather than per-screen
 * bookkeeping.
 */
@Composable
internal fun RegistrationScreenLayout(
    title: String,
    body: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    SecureWindow()
    Column(
        modifier =
        Modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .safeDrawingPadding()
            .padding(horizontal = MsgrDimens.screenHorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.formSpacing),
    ) {
        Text(
            text = title,
            style = MsgrTypography.title,
            color = MsgrColors.text,
            modifier =
            Modifier
                .padding(top = MsgrDimens.formSpacing)
                .semantics { heading() },
        )
        Text(text = body, style = MsgrTypography.body, color = MsgrColors.muted)
        content()
    }
}

/** The accent call-to-action of a registration screen, at least [MinTouchTarget] tall. */
@Composable
internal fun RegistrationButton(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .accentFill(accentFillBrush(), ButtonDefaults.shape, enabled),
        colors =
        accentButtonColors(
            disabledContainerColor = MsgrColors.surface2,
            disabledContentColor = MsgrColors.muted,
        ),
    ) {
        Text(text = text, style = MsgrTypography.body)
    }
}

/** An inline error line under a field. */
@Composable
internal fun RegistrationError(text: String) {
    Text(text = text, style = MsgrTypography.caption, color = MsgrColors.warn)
}

/**
 * The current time from [clock], re-read once a second until [until] has passed, so countdowns derive from a clock
 * state instead of a decrementing counter. Stops ticking once the deadline is reached.
 */
@Composable
internal fun rememberNow(
    clock: () -> Long,
    until: Long,
): Long {
    var now by remember { mutableLongStateOf(clock()) }
    LaunchedEffect(until) {
        now = clock()
        while (now < until) {
            delay(minOf(TICK_MS, until - now))
            now = clock()
        }
    }
    return now
}

/** Whole seconds from [now] to [deadline], rounded up so "0 s" is never shown while still waiting. */
internal fun secondsUntil(
    deadline: Long,
    now: Long,
): Int = ((deadline - now + TICK_MS - 1) / TICK_MS).toInt().coerceAtLeast(0)

private const val TICK_MS = 1_000L
