package app.msgr.android.ui.safety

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.conversation.ConversationIcons
import app.msgr.android.ui.privacy.PrivacyIcons
import app.msgr.android.ui.privacy.SwitchRow
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentButtonColors
import app.msgr.android.ui.theme.accentFill
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.pressRaised

/** Where scanning the other person's code stands. */
enum class ScanState {
    /** Not scanning; no result yet. */
    Idle,

    /** The viewfinder is up. */
    Scanning,

    /** Their code is this conversation's fingerprint. */
    Match,

    /** Their code is for different keys, or not a safety-number code at all. */
    Mismatch,
}

/**
 * Whether there is a safety number to show (MSGR-11.23-ANDROID), so "still computing" and "no key on record" do not
 * both render as a blank screen.
 */
enum class SafetyNumberAvailability {
    /** The number is still being read and computed (5200 SHA-512 iterations). */
    Loading,

    /** No key on record for the peer (never messaged), or it could not be computed: there is no number yet. */
    Unavailable,

    /** The number is in [SafetyNumberUiState.groups] and [SafetyNumberUiState.qrPayload]. */
    Ready,
}

/**
 * Everything the screen shows: the peer's [title] (the displayed name: their nickname when one is set,
 * MSGR-18.4-ANDROID), whether a number is [availability], the 12 digit [groups], the QR [qrPayload], whether the key
 * is [verified], and the [scan] state. [nickname] and [nicknamedName] (the profile name, else the username, it
 * replaces) are set only while a nickname is: then the "<nickname> is your nickname for <profile name>." line shows.
 */
data class SafetyNumberUiState(
    val title: String,
    val groups: List<String> = emptyList(),
    val qrPayload: String? = null,
    val verified: Boolean = false,
    val scan: ScanState = ScanState.Idle,
    val availability: SafetyNumberAvailability = SafetyNumberAvailability.Ready,
    val nickname: String? = null,
    val nicknamedName: String? = null,
) {
    /** Never prints the digits or the payload. */
    override fun toString(): String = "SafetyNumberUiState(availability=$availability, scan=$scan, verified=$verified)"
}

/** The screen's events; [SafetyNumberRoute] turns them into runtime calls. */
interface SafetyNumberActions {
    /** "Back to chat". */
    fun onBack()

    /** "Scan" (or "Scan again" after a result). */
    fun onScan()

    /** "Cancel" under the viewfinder: closes it with no result, so "Scan" can be tapped again. */
    fun onCancelScan()

    /** The "Mark as verified" switch moved to [verified]. */
    fun onVerifiedChange(verified: Boolean)
}

/**
 * "Verify safety number" (MSGR-2.6-ANDROID): the 60 digits as 12 groups of 5 in JetBrains Mono (3 rows of 4), this
 * device's QR code, "Scan" with its match / mismatch result, and the "Mark as verified" switch. Stateless; the
 * viewfinder is the [scanner] slot, so a test renders the screen without a camera. FLAG_SECURE is the route's job.
 */
@Composable
fun SafetyNumberScreen(
    state: SafetyNumberUiState,
    actions: SafetyNumberActions,
    scanner: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
        modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .verticalScroll(rememberScrollState())
            .testTag(SafetyNumberTags.ROOT),
    ) {
        Header(actions::onBack)
        Column(
            modifier = Modifier.padding(horizontal = MsgrDimens.screenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.formSpacing),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // The intro asks the user to compare numbers, so it shows only once there are numbers to compare.
            // MSGR-18.4-ANDROID: it names the displayed name, and a set nickname says whose it is.
            if (state.availability == SafetyNumberAvailability.Ready) {
                Text(
                    text = stringResource(R.string.safety_number_compare, state.title),
                    style = MsgrTypography.body,
                    color = MsgrColors.muted,
                    modifier = Modifier.testTag(SafetyNumberTags.INTRO),
                )
                NicknameNote(state.nickname, state.nicknamedName)
            }
            when (state.availability) {
                SafetyNumberAvailability.Loading -> Loading()
                SafetyNumberAvailability.Unavailable -> Unavailable()
                SafetyNumberAvailability.Ready -> {
                    if (state.groups.isNotEmpty()) Digits(state.groups)
                    state.qrPayload?.let { SafetyNumberQrCard(it) }
                }
            }
            if (state.scan == ScanState.Scanning) {
                // The viewfinder may be a refusal rationale or a camera error; Cancel is always the way back to Scan.
                scanner()
                CancelScanButton(actions::onCancelScan)
            } else {
                ScanButton(state.qrPayload != null, actions::onScan)
            }
            ScanResultRow(state.scan)
        }
        SwitchRow(
            label = stringResource(R.string.safety_number_mark_verified),
            checked = state.verified,
            onCheckedChange = actions::onVerifiedChange,
            enabled = state.qrPayload != null,
            modifier = Modifier.testTag(SafetyNumberTags.VERIFIED_SWITCH),
        )
        Text(
            text = stringResource(R.string.safety_number_verified_footnote, state.title),
            style = MsgrTypography.caption,
            color = MsgrColors.muted,
            modifier =
            Modifier
                .padding(horizontal = MsgrDimens.screenHorizontalPadding)
                .testTag(SafetyNumberTags.VERIFIED_FOOTNOTE),
        )
    }
}

/** MSGR-18.4-ANDROID: "<nickname> is your nickname for <profile name>.", only while a nickname is set. */
@Composable
private fun NicknameNote(
    nickname: String?,
    nicknamedName: String?,
) {
    if (nickname.isNullOrBlank() || nicknamedName.isNullOrBlank()) return
    Text(
        text = stringResource(R.string.safety_number_nickname_note, nickname, nicknamedName),
        style = MsgrTypography.body,
        color = MsgrColors.muted,
        modifier = Modifier.testTag(SafetyNumberTags.NICKNAME_NOTE),
    )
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
                .testTag(SafetyNumberTags.BACK),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = PrivacyIcons.back,
                contentDescription = stringResource(R.string.safety_number_back),
                tint = MsgrColors.text,
                modifier = Modifier.size(MsgrDimens.backGlyphSize),
            )
        }
        Text(
            text = stringResource(R.string.safety_number_title),
            style = MsgrTypography.screenTitle,
            color = MsgrColors.text,
            modifier = Modifier.semantics { heading() },
        )
    }
}

/** While the number is computed: a spinner with a spoken label, never a blank screen (MSGR-11.23-ANDROID). */
@Composable
private fun Loading() {
    val label = stringResource(R.string.safety_number_loading)
    CircularProgressIndicator(
        color = MsgrColors.accent,
        modifier =
        Modifier
            .semantics { contentDescription = label }
            .testTag(SafetyNumberTags.LOADING),
    )
}

/** No key on record yet: say why there is nothing to compare, rather than show nothing (MSGR-11.23-ANDROID). */
@Composable
private fun Unavailable() {
    Text(
        text = stringResource(R.string.safety_number_unavailable),
        style = MsgrTypography.bodyStrong,
        color = MsgrColors.text,
        modifier = Modifier.testTag(SafetyNumberTags.UNAVAILABLE),
    )
}

/** 3 rows of 4 groups, each group 5 digits in the mono face, so two people can read them out side by side. */
@Composable
private fun Digits(groups: List<String>) {
    Column(
        modifier = Modifier.testTag(SafetyNumberTags.DIGITS),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.fieldLabelGap),
    ) {
        groups.chunked(GROUPS_PER_ROW).forEachIndexed { row, line ->
            Row(horizontalArrangement = Arrangement.spacedBy(MsgrDimens.formSpacing)) {
                line.forEachIndexed { column, group ->
                    Text(
                        text = group,
                        style = MsgrTypography.mono,
                        color = MsgrColors.text,
                        modifier = Modifier.testTag(SafetyNumberTags.group(row * GROUPS_PER_ROW + column)),
                    )
                }
            }
        }
    }
}

@Composable
private fun ScanButton(
    enabled: Boolean,
    onScan: () -> Unit,
) {
    Button(
        onClick = onScan,
        enabled = enabled,
        shape = RoundedCornerShape(MsgrDimens.actionButtonCorner),
        colors = accentButtonColors(),
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .accentFill(accentFillBrush(), RoundedCornerShape(MsgrDimens.actionButtonCorner), enabled)
            .testTag(SafetyNumberTags.SCAN),
    ) {
        Text(text = stringResource(R.string.safety_number_scan), style = MsgrTypography.bodyStrong)
    }
}

@Composable
private fun CancelScanButton(onCancel: () -> Unit) {
    OutlinedButton(
        onClick = onCancel,
        shape = RoundedCornerShape(MsgrDimens.actionButtonCorner),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MsgrColors.accent),
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .pressRaised(RoundedCornerShape(MsgrDimens.actionButtonCorner))
            .testTag(SafetyNumberTags.SCAN_CANCEL),
    ) {
        Text(text = stringResource(R.string.safety_number_scan_cancel), style = MsgrTypography.bodyStrong)
    }
}

/** The result of the last scan, announced politely; nothing before the first scan. */
@Composable
private fun ScanResultRow(scan: ScanState) {
    val match = scan == ScanState.Match
    if (!match && scan != ScanState.Mismatch) return
    val text = if (match) R.string.safety_number_match else R.string.safety_number_mismatch
    val tag = if (match) SafetyNumberTags.MATCH else SafetyNumberTags.MISMATCH
    val color = if (match) MsgrColors.accent else MsgrColors.warn
    // A mismatch never shows the shield's check stroke: a cross says "do not match" without relying on color.
    val icon = if (match) ConversationIcons.safetyNumber else ConversationIcons.safetyNumberMismatch
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.systemRowGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = color)
        Text(text = stringResource(text), style = MsgrTypography.bodyStrong, color = color)
    }
}

private const val GROUPS_PER_ROW = 4
