package app.msgr.android.ui.devices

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.backups.PrimaryButton
import app.msgr.android.ui.privacy.PrivacyIcons
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.pressRaised
import app.msgr.core.devices.DeviceListFormat
import app.msgr.core.devices.LastSeen
import app.msgr.core.devices.LinkedDevice
import java.text.DateFormat
import java.util.Date

/** The Linked devices screen's user actions; [LinkedDevicesRoute] turns each into a network call or navigation. */
interface LinkedDevicesActions {
    /** The header's "Back to privacy". */
    fun onBack()

    /** Unlink [device], already confirmed in the dialog. */
    fun onUnlink(device: LinkedDevice)

    /** "Link a device": opens the scanner. */
    fun onLink()

    /** "Try again" after GET /devices failed with no list to show (MSGR-11.31). */
    fun onRetry() = Unit
}

/**
 * What the Linked devices screen shows: [devices] (null while the first GET /devices runs) as of [now]. [loadFailed]
 * (MSGR-11.31) is true once that GET failed; with no cached list the screen says so and offers "Try again".
 */
data class LinkedDevicesUiState(
    val devices: List<LinkedDevice>?,
    val now: Long,
    val notice: String? = null,
    val busy: Boolean = false,
    val loadFailed: Boolean = false,
)

/**
 * Settings → Privacy → Linked devices (MSGR-7.2-ANDROID). Pure: renders [state] and reports taps through [actions],
 * so an instrumented test drives it without a network. The heading reads "Linked devices N of 5"; each row shows the
 * device's name, "Linked <date>" and "Last seen <relative>"; the primary row is marked "This phone" and has no action,
 * every other row has Unlink, which asks first. "Link a device" is disabled with "Limit reached" at five devices.
 *
 * With no list yet (MSGR-11.31) the heading reads just "Linked devices": a progress indicator while the first GET
 * /devices runs, or — once it failed — why, with "Try again"; "Link a device" stays disabled and says why.
 */
@Composable
fun LinkedDevicesScreen(
    state: LinkedDevicesUiState,
    actions: LinkedDevicesActions,
    modifier: Modifier = Modifier,
) {
    var confirming by remember { mutableStateOf<LinkedDevice?>(null) }
    val devices = state.devices
    Column(
        modifier =
        modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .testTag(LinkedDevicesTags.ROOT),
    ) {
        DevicesHeader(count = devices?.let(DeviceListFormat::count), onBack = actions::onBack)
        if (devices != null) state.notice?.let { Notice(it) }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                devices != null ->
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(devices, key = { it.id }) { device ->
                            DeviceRow(device, state.now, enabled = !state.busy, onUnlink = { confirming = device })
                        }
                    }
                state.loadFailed -> LoadFailed(onRetry = actions::onRetry)
                else -> Loading()
            }
        }
        LinkButton(devices = devices, busy = state.busy, onLink = actions::onLink)
    }
    confirming?.let { device ->
        UnlinkDialog(
            name = deviceName(device),
            onConfirm = {
                confirming = null
                actions.onUnlink(device)
            },
            onDismiss = { confirming = null },
        )
    }
}

/** "Linked devices N of 5", or just "Linked devices" while no list is known ([count] null, MSGR-11.31). */
@Composable
private fun DevicesHeader(
    count: Int?,
    onBack: () -> Unit,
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
                .testTag(LinkedDevicesTags.BACK),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = PrivacyIcons.back,
                contentDescription = stringResource(R.string.devices_back),
                tint = MsgrColors.text,
                modifier = Modifier.size(MsgrDimens.backGlyphSize),
            )
        }
        Text(
            text =
            if (count == null) {
                stringResource(R.string.devices_title_unknown)
            } else {
                stringResource(R.string.devices_title, count, LinkedDevice.MAX_DEVICES)
            },
            style = MsgrTypography.screenTitle,
            color = MsgrColors.text,
            modifier = Modifier.semantics { heading() }.testTag(LinkedDevicesTags.TITLE),
        )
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
            .padding(horizontal = MsgrDimens.screenHorizontalPadding)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(LinkedDevicesTags.NOTICE),
    )
}

/** One device: name, "Linked <date>", "Last seen <relative>", and Unlink — or "This phone" on the primary. */
@Composable
private fun DeviceRow(
    device: LinkedDevice,
    now: Long,
    enabled: Boolean,
    onUnlink: () -> Unit,
) {
    val name = deviceName(device)
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.settingsRowHeight)
            .padding(horizontal = MsgrDimens.screenHorizontalPadding, vertical = MsgrDimens.rowCaptionVerticalPadding)
            .testTag(LinkedDevicesTags.row(device.id)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.settingsRowGap),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MsgrTypography.body,
                color = MsgrColors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.devices_linked_on, linkedDate(device.created)),
                style = MsgrTypography.caption,
                color = MsgrColors.muted,
                modifier = Modifier.padding(top = MsgrDimens.rowCaptionGap),
            )
            Text(text = lastSeenText(device.lastSeen, now), style = MsgrTypography.caption, color = MsgrColors.muted)
        }
        if (DeviceListFormat.canUnlink(device)) {
            val label = stringResource(R.string.devices_unlink_named, name)
            Box(
                modifier =
                Modifier
                    .heightIn(min = MinTouchTarget)
                    .clickable(enabled = enabled, onClickLabel = label, role = Role.Button, onClick = onUnlink)
                    .padding(horizontal = MsgrDimens.rowValueGap)
                    .testTag(LinkedDevicesTags.unlink(device.id)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.devices_unlink),
                    style = MsgrTypography.bodyStrong,
                    color = MsgrColors.warn,
                )
            }
        } else {
            Text(stringResource(R.string.devices_this_phone), style = MsgrTypography.body, color = MsgrColors.muted)
        }
    }
}

/**
 * "Link a device", disabled with "Limit reached" under it at five devices, and while no list is known with why
 * (MSGR-11.31): the limit cannot be checked yet.
 */
@Composable
private fun LinkButton(
    devices: List<LinkedDevice>?,
    busy: Boolean,
    onLink: () -> Unit,
) {
    val atLimit = devices != null && !DeviceListFormat.canLinkMore(devices)
    val reason =
        when {
            devices == null -> R.string.devices_link_needs_list
            atLimit -> R.string.devices_limit_reached
            else -> null
        }
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MsgrDimens.screenHorizontalPadding, vertical = MsgrDimens.rowCaptionVerticalPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PrimaryButton(
            label = stringResource(R.string.devices_link),
            enabled = devices != null && !atLimit && !busy,
            onClick = onLink,
            tag = LinkedDevicesTags.LINK,
        )
        reason?.let {
            Text(
                text = stringResource(it),
                style = MsgrTypography.caption,
                color = MsgrColors.muted,
                modifier = Modifier.padding(top = MsgrDimens.rowCaptionGap).testTag(LinkedDevicesTags.LINK_REASON),
            )
        }
    }
}

/** Confirms Unlink before any DELETE is sent; the device keeps working until then. */
@Composable
private fun UnlinkDialog(
    name: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MsgrColors.surface,
        title = { Text(stringResource(R.string.devices_unlink_title, name), style = MsgrTypography.title) },
        text = {
            Text(stringResource(R.string.devices_unlink_body), style = MsgrTypography.body, color = MsgrColors.muted)
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.pressRaised().testTag(LinkedDevicesTags.UNLINK_CONFIRM),
            ) {
                Text(stringResource(R.string.devices_unlink_confirm), color = MsgrColors.warn)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.pressRaised().testTag(LinkedDevicesTags.UNLINK_CANCEL),
            ) {
                Text(stringResource(R.string.devices_unlink_cancel))
            }
        },
    )
}

@Composable
private fun deviceName(device: LinkedDevice): String = device.name?.takeIf { it.isNotBlank() }
    ?: stringResource(R.string.devices_unnamed)

@Composable
private fun lastSeenText(
    lastSeen: Long,
    now: Long,
): String = when (val bucket = DeviceListFormat.lastSeen(lastSeen, now)) {
    LastSeen.Today -> stringResource(R.string.devices_last_seen_today)
    LastSeen.Yesterday -> stringResource(R.string.devices_last_seen_yesterday)
    is LastSeen.DaysAgo -> {
        val days = bucket.days.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        pluralStringResource(R.plurals.devices_last_seen_days, days, days)
    }
}

/** The link date in the device's locale ("14 Oct 2026"). */
private fun linkedDate(at: Long): String = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at))
