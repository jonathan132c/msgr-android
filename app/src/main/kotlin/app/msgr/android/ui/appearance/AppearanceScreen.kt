package app.msgr.android.ui.appearance

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.conversation.TimerOptionRow
import app.msgr.android.ui.privacy.PrivacyIcons
import app.msgr.android.ui.theme.Appearance
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography

/** The label of each choice on the Appearance screen's radio rows (the Settings row shows no value). */
@StringRes
internal fun Appearance.label(): Int = when (this) {
    Appearance.System -> R.string.appearance_system
    Appearance.Light -> R.string.appearance_light
    Appearance.Dark -> R.string.appearance_dark
}

/**
 * Settings → Appearance (MSGR-25.2-ANDROID): back button and title, one line of intro, and ONE radio group of System,
 * Light and Dark — the Timer screen's 50dp option rows (≥ 44dp targets, selectable semantics), so it reads like the
 * other settings pickers. [selected] is null while the stored choice is still loading: nothing is drawn selected and a
 * pick is not offered yet. Stateless; AppearanceRoute stores the pick.
 */
@Composable
fun AppearanceScreen(
    selected: Appearance?,
    onSelect: (Appearance) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
        modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .verticalScroll(rememberScrollState())
            .testTag(AppearanceTags.ROOT),
    ) {
        AppearanceHeader(onBack)
        Column(
            modifier = Modifier.padding(horizontal = MsgrDimens.screenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.timerScreenGap),
        ) {
            Text(
                text = stringResource(R.string.appearance_intro),
                style = MsgrTypography.body,
                color = MsgrColors.muted,
            )
            val group = stringResource(R.string.appearance_options)
            Column(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(MsgrDimens.timerCardCorner))
                    .background(MsgrColors.surface)
                    .semantics { contentDescription = group }
                    .selectableGroup()
                    .testTag(AppearanceTags.OPTIONS),
            ) {
                Appearance.entries.forEachIndexed { index, choice ->
                    if (index > 0) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(MsgrDimens.timerRowDivider)
                                .background(MsgrColors.background),
                        )
                    }
                    TimerOptionRow(
                        label = stringResource(choice.label()),
                        selected = selected == choice,
                        enabled = selected != null,
                        onClick = { onSelect(choice) },
                        modifier = Modifier.testTag(AppearanceTags.option(choice)),
                    )
                }
            }
        }
    }
}

@Composable
private fun AppearanceHeader(onBack: () -> Unit) {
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
                .testTag(AppearanceTags.BACK),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = PrivacyIcons.back,
                contentDescription = stringResource(R.string.appearance_back),
                tint = MsgrColors.text,
                modifier = Modifier.size(MsgrDimens.backGlyphSize),
            )
        }
        Text(
            text = stringResource(R.string.appearance_title),
            style = MsgrTypography.screenTitle,
            color = MsgrColors.text,
            modifier = Modifier.semantics { heading() },
        )
    }
}
