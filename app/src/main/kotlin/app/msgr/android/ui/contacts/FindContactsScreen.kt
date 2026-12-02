package app.msgr.android.ui.contacts

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.privacy.PrivacyIcons
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentButtonColors
import app.msgr.android.ui.theme.accentFill
import app.msgr.android.ui.theme.accentFillBrush

/** One account discovery found: its id, the number it matched (from this address book) and the title to show. */
data class FindContactsMatch(
    val aci: String,
    val title: String,
    val number: String,
) {
    override fun toString(): String = "FindContactsMatch"
}

/** What Find contacts shows. */
sealed interface FindContactsUi {
    /** The permission request is on screen. */
    data object Asking : FindContactsUi

    /** The permission was denied: an explanation and an explicit "Allow access". */
    data object Denied : FindContactsUi

    /**
     * The permission was denied and Android will not ask again: an explanation and "Open settings", the only place it
     * can still be granted (MSGR-11.24-ANDROID).
     */
    data object DeniedForGood : FindContactsUi

    /** Looking up: [done] of [total] batches (0 of 0 while the address book is read). */
    data class Running(
        val done: Int,
        val total: Int,
    ) : FindContactsUi

    /** Finished with [matches]; [complete] false when the server's limit cut the run short. */
    data class Done(
        val matches: List<FindContactsMatch>,
        val complete: Boolean,
    ) : FindContactsUi

    /** The run failed. */
    data object Failed : FindContactsUi
}

/** The user's actions on Find contacts. */
interface FindContactsActions {
    /** The header's back button. */
    fun onBack()

    /** "Allow access" after a denial: asks for the permission again, because the user tapped it. */
    fun onAllowAccess()

    /** "Open settings" after a permanent denial: this app's page in system Settings. */
    fun onOpenSettings()

    /** "Try again" after a failure or a partial run. */
    fun onRetry()

    /** A match was tapped: open the conversation with [aci]. */
    fun onOpen(aci: String)
}

/**
 * Find contacts (MSGR-2.8-ANDROID), reached from the New-message sheet. Stateless: renders [state] and reports taps, so
 * a test drives it with no permission, database or network. Uses only the theme tokens; no Figma artboard exists for
 * this screen, so it follows the Username/Privacy screens' header, body and button styles.
 */
@Composable
fun FindContactsScreen(
    state: FindContactsUi,
    actions: FindContactsActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
        modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .testTag(FindContactsTags.ROOT),
    ) {
        Header(onBack = actions::onBack)
        Column(
            modifier = Modifier.padding(horizontal = MsgrDimens.screenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.formSpacing),
        ) {
            Text(
                text = stringResource(R.string.find_contacts_intro),
                style = MsgrTypography.body,
                color = MsgrColors.muted,
            )
            Body(state, actions)
        }
    }
}

@Composable
private fun Body(
    state: FindContactsUi,
    actions: FindContactsActions,
) {
    when (state) {
        FindContactsUi.Asking -> Line(stringResource(R.string.find_contacts_asking))
        FindContactsUi.Denied -> {
            Line(stringResource(R.string.find_contacts_denied), warn = true)
            PrimaryButton(
                stringResource(R.string.find_contacts_allow),
                actions::onAllowAccess,
                Modifier.testTag(FindContactsTags.ALLOW),
            )
        }
        FindContactsUi.DeniedForGood -> {
            Line(stringResource(R.string.find_contacts_denied), warn = true)
            Line(stringResource(R.string.find_contacts_denied_settings))
            PrimaryButton(
                stringResource(R.string.find_contacts_open_settings),
                actions::onOpenSettings,
                Modifier.testTag(FindContactsTags.OPEN_SETTINGS),
            )
        }
        is FindContactsUi.Running -> {
            Line(stringResource(R.string.find_contacts_running))
            LinearProgressIndicator(
                progress = { if (state.total == 0) 0f else state.done.toFloat() / state.total },
                color = MsgrColors.accent,
                trackColor = MsgrColors.surface,
                modifier = Modifier.fillMaxWidth().testTag(FindContactsTags.PROGRESS),
            )
            if (state.total > 0) Line(stringResource(R.string.find_contacts_progress, state.done, state.total))
        }
        is FindContactsUi.Done -> Matches(state, actions)
        FindContactsUi.Failed -> {
            Line(stringResource(R.string.find_contacts_failed), warn = true)
            PrimaryButton(
                stringResource(R.string.find_contacts_retry),
                actions::onRetry,
                Modifier.testTag(FindContactsTags.RETRY),
            )
        }
    }
}

@Composable
private fun Matches(
    state: FindContactsUi.Done,
    actions: FindContactsActions,
) {
    if (!state.complete) {
        // A partial run is shown again for DISCOVERY_REUSE_MS on re-entry, so "Try again" is the way to finish it.
        Line(stringResource(R.string.find_contacts_partial), warn = true)
        PrimaryButton(
            stringResource(R.string.find_contacts_retry),
            actions::onRetry,
            Modifier.testTag(FindContactsTags.RETRY),
        )
    }
    if (state.matches.isEmpty()) {
        Line(stringResource(R.string.find_contacts_none))
        return
    }
    LazyColumn {
        items(state.matches, key = { it.aci }) { match ->
            Column(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = MsgrDimens.settingsRowHeight)
                    .clickable(role = Role.Button) { actions.onOpen(match.aci) }
                    .testTag(FindContactsTags.match(match.aci)),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(text = match.title, style = MsgrTypography.rowTitle, color = MsgrColors.text)
                if (match.title != match.number) {
                    Text(text = match.number, style = MsgrTypography.caption, color = MsgrColors.muted)
                }
            }
        }
    }
}

@Composable
private fun Line(
    text: String,
    warn: Boolean = false,
) {
    Text(
        text = text,
        style = MsgrTypography.caption,
        color = if (warn) MsgrColors.warn else MsgrColors.muted,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun PrimaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onClick,
        colors = accentButtonColors(),
        modifier =
        modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .accentFill(accentFillBrush(), ButtonDefaults.shape),
    ) {
        Text(text = label, style = MsgrTypography.bodyStrong)
    }
}

@Composable
private fun Header(onBack: () -> Unit) {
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
                .testTag(FindContactsTags.BACK),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = PrivacyIcons.back,
                contentDescription = stringResource(R.string.find_contacts_back),
                tint = MsgrColors.text,
                modifier = Modifier.size(MsgrDimens.backGlyphSize),
            )
        }
        Text(
            text = stringResource(R.string.find_contacts_title),
            style = MsgrTypography.screenTitle,
            color = MsgrColors.text,
            modifier = Modifier.semantics { heading() },
        )
    }
}
