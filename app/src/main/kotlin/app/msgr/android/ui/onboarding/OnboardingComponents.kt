package app.msgr.android.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import app.msgr.android.R
import app.msgr.android.ui.backups.PrimaryButton
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.onboarding.OnboardingRules
import app.msgr.core.onboarding.OnboardingStep

/** What tops an onboarding step: which step it is, its root test tag, its heading and its intro copy. */
internal class StepHeader(
    val step: OnboardingStep,
    val rootTag: String,
    val title: String,
    val intro: String,
)

/** What every onboarding step's footer offers: its primary button and, except on the username step, Skip. */
internal class StepFooter(
    val primaryLabel: String,
    val primaryEnabled: Boolean,
    val primaryTag: String,
    val onPrimary: () -> Unit,
    val onSkip: (() -> Unit)?,
)

/** An onboarding text field's label (its accessibility name), test tag, text style and keyboard. */
internal class FieldSpec(
    val label: String,
    val tag: String,
    val textStyle: TextStyle,
    val keyboardOptions: KeyboardOptions,
)

/**
 * One onboarding step: "Step N of 3", the step's heading and intro, its [content], then the footer — the primary
 * button and Skip (only where [OnboardingRules.canSkip] allows it, so the username step can never show one). Scrolls,
 * so the footer stays reachable with the keyboard up or at a large font. Values come from MsgrDimens/MsgrColors.
 */
@Composable
internal fun OnboardingStepLayout(
    header: StepHeader,
    footer: StepFooter,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier =
        Modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState())
            .padding(
                start = MsgrDimens.screenHorizontalPadding,
                end = MsgrDimens.screenHorizontalPadding,
                top = MsgrDimens.onboardingTopPadding,
                bottom = MsgrDimens.onboardingBottomPadding,
            ).testTag(header.rootTag),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.onboardingGap),
    ) {
        Text(
            text = stringResource(R.string.onboarding_progress, header.step.ordinal + 1, OnboardingStep.entries.size),
            style = MsgrTypography.caption,
            color = MsgrColors.muted,
        )
        Text(
            text = header.title,
            style = MsgrTypography.display,
            color = MsgrColors.text,
            modifier = Modifier.semantics { heading() },
        )
        Text(text = header.intro, style = MsgrTypography.body, color = MsgrColors.muted)
        content()
        Column(verticalArrangement = Arrangement.spacedBy(MsgrDimens.onboardingFooterGap)) {
            PrimaryButton(
                label = footer.primaryLabel,
                enabled = footer.primaryEnabled,
                onClick = footer.onPrimary,
                tag = footer.primaryTag,
            )
            val onSkip = footer.onSkip
            if (onSkip != null && OnboardingRules.canSkip(header.step)) SkipButton(onSkip)
        }
    }
}

/** "Skip": a full-width text button at least [MinTouchTarget] tall. */
@Composable
private fun SkipButton(onClick: () -> Unit) {
    Box(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(OnboardingTags.SKIP),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.onboarding_skip),
            style = MsgrTypography.bodyStrong,
            color = MsgrColors.accent,
        )
    }
}

/** A single-line field in the username field's box (same tokens), with [trailing] drawn after the text. */
@Composable
internal fun OnboardingField(
    value: String,
    onValueChange: (String) -> Unit,
    spec: FieldSpec,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val shape = RoundedCornerShape(MsgrDimens.usernameFieldCorner)
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .height(MsgrDimens.usernameFieldHeight)
            .background(MsgrColors.surface, shape)
            .border(MsgrDimens.usernameFieldBorder, MsgrColors.accent, shape)
            .padding(horizontal = MsgrDimens.usernameFieldPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = spec.textStyle.copy(color = MsgrColors.text),
            cursorBrush = SolidColor(MsgrColors.accent),
            keyboardOptions = spec.keyboardOptions,
            modifier =
            Modifier
                .weight(1f)
                .semantics { contentDescription = spec.label }
                .testTag(spec.tag),
        )
        trailing()
    }
}

/** A notice line read out politely when it appears. */
@Composable
internal fun OnboardingNotice(text: String) {
    Text(
        text = text,
        style = MsgrTypography.caption,
        color = MsgrColors.warn,
        modifier =
        Modifier
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(OnboardingTags.NOTICE),
    )
}
