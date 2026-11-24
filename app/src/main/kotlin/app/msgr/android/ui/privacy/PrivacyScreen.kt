package app.msgr.android.ui.privacy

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.devices.LinkedDevice
import app.msgr.core.settings.FindByNumber
import app.msgr.core.settings.NumberVisibility
import app.msgr.core.settings.PrivacySettings
import app.msgr.core.settings.defaultTimerLabel

/** The Privacy screen's user actions; [PrivacyRoute] turns each into a settings write, a prompt or a network call. */
// detekt TooManyFunctions: one event per row on the Privacy artboard; splitting the interface would split the one
// object the route implements and the screen tests fake.
@Suppress("TooManyFunctions")
interface PrivacyActions {
    /** The header's "Back to chats". */
    fun onBack()

    /** "Who can see my number" chosen. */
    fun onNumberVisibility(value: NumberVisibility)

    /** "Who can find me by number" chosen. */
    fun onFindByNumber(value: FindByNumber)

    /** Read receipts switched to [on]. */
    fun onReadReceipts(on: Boolean)

    /** Typing indicators switched to [on]. */
    fun onTypingIndicators(on: Boolean)

    /** Message previews in notifications switched to [on] (MSGR-3.11-ANDROID). */
    fun onNotificationPreviews(on: Boolean)

    /** App lock switched to [on]; it only takes effect after a successful device authentication. */
    fun onAppLock(on: Boolean)

    /** Block screenshots switched to [on]. */
    fun onBlockScreenshots(on: Boolean)

    /** Always relay calls switched to [on]. */
    fun onAlwaysRelayCalls(on: Boolean)

    /** The Registration lock PIN row tapped (turns it on through the PIN dialog, or off). */
    fun onRegistrationLock()

    /** The Username row tapped: opens Settings → Privacy → Username (MSGR-3.9-ANDROID). */
    fun onUsername()

    /** The Blocked users row tapped: opens Settings → Privacy → Blocked users (MSGR-5.6-ANDROID). */
    fun onBlockedUsers() = Unit

    /** The Default timer for new chats row tapped: opens the Timer screen for default_timer_s (MSGR-5.2-ANDROID). */
    fun onDefaultTimer() = Unit

    /** The Secure backups row tapped: opens Settings → Privacy → Secure backups (MSGR-9.2-ANDROID). */
    fun onBackups() = Unit

    /** The Linked devices row tapped: opens Settings → Privacy → Linked devices (MSGR-7.2-ANDROID). */
    fun onLinkedDevices() = Unit

    /** Link previews switched to [on] (MSGR-5.12-ANDROID): whether the composer offers "Generate preview". */
    fun onLinkPreviews(on: Boolean) = Unit

    /** In-app sounds switched to [on] (MSGR-20.4-ANDROID): whether the in-app message tones play. */
    fun onInAppSounds(on: Boolean) = Unit

    /** Stories switched to [on] (MSGR-23.2-ANDROID): off also deletes every stored story. */
    fun onStories(on: Boolean) = Unit
}

/** The live data the Privacy screen shows besides the settings themselves. */
data class PrivacyExtras(
    val username: String? = null,
    val linkedDevices: Int = 1,
    val backupsOn: Boolean = false,
    /** The last backup's date as the row shows it ("On · last <date>", MSGR-9.2-ANDROID); null before the first. */
    val lastBackupLabel: String? = null,
    val notice: String? = null,
    val busy: Boolean = false,
    /** False until msgr.db's settings have loaded; the setting rows stay disabled so a tap is never dropped. */
    val ready: Boolean = true,
    /** How many accounts are blocked (MSGR-5.6-ANDROID), the Blocked users row's value. */
    val blockedCount: Int = 0,
)

/**
 * Settings → Privacy, per the Privacy artboard (MSGR-3.8-ANDROID). Pure: renders [state] and [extras] and reports taps
 * through [actions], so an instrumented test drives it with no database or network. The Username row opens the
 * Username screen (MSGR-3.9-ANDROID) and shows the confirmed username or "None"; Blocked users (MSGR-5.6-ANDROID)
 * opens the list of blocked accounts; Default timer opens the Timer screen for new chats (MSGR-5.2-ANDROID); Secure
 * backups (MSGR-9.2-ANDROID) reads "On · last <date>" or "Off" and opens the Backups screen. Linked devices
 * (MSGR-7.2-ANDROID) reads "N of 5" and opens the Linked devices screen. The notification-previews switch
 * (MSGR-3.11-ANDROID) and the In-app sounds switch (MSGR-20.4-ANDROID) sit with the other message switches. The
 * rows scroll; a notice is pinned below them, outside the scroll, so it is always visible however far the rows are
 * scrolled (MSGR-11.15-ANDROID).
 */
@Composable
fun PrivacyScreen(
    state: PrivacySettings,
    extras: PrivacyExtras,
    actions: PrivacyActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
        modifier
            .fillMaxSize()
            .background(MsgrColors.background),
    ) {
        Column(
            modifier =
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .testTag(PrivacyTags.ROOT),
        ) {
            PrivacyHeader(onBack = actions::onBack)
            ReachSection(state, extras, actions)
            MessagesSection(state, extras, actions)
            DeviceSection(state, extras, actions)
            AccountSection(state, extras, actions)
        }
        extras.notice?.let { PrivacyNotice(it) }
    }
}

@Composable
private fun PrivacyHeader(onBack: () -> Unit) {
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
                .testTag(PrivacyTags.BACK),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = PrivacyIcons.back,
                contentDescription = stringResource(R.string.privacy_back),
                tint = MsgrColors.text,
                modifier = Modifier.size(MsgrDimens.backGlyphSize),
            )
        }
        Text(
            text = stringResource(R.string.privacy_title),
            style = MsgrTypography.screenTitle,
            color = MsgrColors.text,
            modifier = Modifier.semantics { heading() },
        )
    }
}

@Composable
private fun ReachSection(
    state: PrivacySettings,
    extras: PrivacyExtras,
    actions: PrivacyActions,
) {
    SectionHeader(stringResource(R.string.privacy_section_reach))
    val username = extras.username
    ValueRow(
        label = stringResource(R.string.privacy_username),
        value = username ?: stringResource(R.string.privacy_username_none),
        valueStyle = if (username != null) MsgrTypography.mono else MsgrTypography.body,
        valueColor = if (username != null) MsgrColors.accent else MsgrColors.muted,
        chevron = true,
        onClick = actions::onUsername,
        modifier = Modifier.testTag(PrivacyTags.USERNAME),
    )
    val nobody = stringResource(R.string.privacy_nobody)
    val everyone = stringResource(R.string.privacy_everyone)
    ChooserRow(
        label = stringResource(R.string.privacy_number_visibility),
        selected = state.numberVisibility,
        options = listOf(NumberVisibility.Nobody to nobody, NumberVisibility.Everyone to everyone),
        onSelect = actions::onNumberVisibility,
        modifier = Modifier.testTag(PrivacyTags.NUMBER_VISIBILITY),
    )
    ChooserRow(
        label = stringResource(R.string.privacy_find_by_number),
        selected = state.findByNumber,
        options = listOf(FindByNumber.Everyone to everyone, FindByNumber.Nobody to nobody),
        onSelect = actions::onFindByNumber,
        caption = stringResource(R.string.privacy_find_by_number_caption),
        modifier = Modifier.testTag(PrivacyTags.FIND_BY_NUMBER),
    )
}

@Composable
private fun MessagesSection(
    state: PrivacySettings,
    extras: PrivacyExtras,
    actions: PrivacyActions,
) {
    SectionHeader(stringResource(R.string.privacy_section_messages))
    SwitchRow(
        label = stringResource(R.string.privacy_read_receipts),
        checked = state.readReceipts,
        onCheckedChange = actions::onReadReceipts,
        enabled = extras.ready,
        modifier = Modifier.testTag(PrivacyTags.READ_RECEIPTS),
    )
    SwitchRow(
        label = stringResource(R.string.privacy_typing_indicators),
        checked = state.typingIndicators,
        onCheckedChange = actions::onTypingIndicators,
        enabled = extras.ready,
        modifier = Modifier.testTag(PrivacyTags.TYPING_INDICATORS),
    )
    // MSGR-3.11-ANDROID: off makes every new-message notification read only "New message".
    SwitchRow(
        label = stringResource(R.string.privacy_notification_previews),
        checked = state.notificationPreviews,
        onCheckedChange = actions::onNotificationPreviews,
        enabled = extras.ready,
        modifier = Modifier.testTag(PrivacyTags.NOTIFICATION_PREVIEWS),
    )
    // MSGR-5.12-ANDROID: off means the composer never offers, and never fetches, a link preview.
    SwitchRow(
        label = stringResource(R.string.privacy_link_previews),
        checked = state.linkPreviews,
        onCheckedChange = actions::onLinkPreviews,
        enabled = extras.ready,
        modifier = Modifier.testTag(PrivacyTags.LINK_PREVIEWS),
    )
    // MSGR-20.4-ANDROID: off silences the in-app tones only; the messages_v2 notification keeps its own sound.
    SwitchRow(
        label = stringResource(R.string.privacy_in_app_sounds),
        caption = stringResource(R.string.privacy_in_app_sounds_caption),
        checked = state.inAppSounds,
        onCheckedChange = actions::onInAppSounds,
        enabled = extras.ready,
        modifier = Modifier.testTag(PrivacyTags.IN_APP_SOUNDS),
    )
    StoriesSwitch(state, extras, actions)
    ValueRow(
        label = stringResource(R.string.privacy_default_timer),
        value = defaultTimerLabel(state.defaultTimerSeconds),
        chevron = true,
        onClick = actions::onDefaultTimer,
        enabled = extras.ready,
        modifier = Modifier.testTag(PrivacyTags.DEFAULT_TIMER),
    )
    // MSGR-5.6-ANDROID: the list of blocked conversations, each with Unblock.
    ValueRow(
        label = stringResource(R.string.privacy_blocked_users),
        value = extras.blockedCount.toString(),
        chevron = true,
        onClick = actions::onBlockedUsers,
        modifier = Modifier.testTag(PrivacyTags.BLOCKED_USERS),
    )
}

/** MSGR-23.2-ANDROID: the Stories switch; off hides the tab, deletes stored stories and drops incoming ones. */
@Composable
private fun StoriesSwitch(
    state: PrivacySettings,
    extras: PrivacyExtras,
    actions: PrivacyActions,
) {
    SwitchRow(
        label = stringResource(R.string.privacy_stories),
        caption = stringResource(R.string.privacy_stories_caption),
        checked = state.stories,
        onCheckedChange = actions::onStories,
        enabled = extras.ready,
        modifier = Modifier.testTag(PrivacyTags.STORIES),
    )
}

@Composable
private fun DeviceSection(
    state: PrivacySettings,
    extras: PrivacyExtras,
    actions: PrivacyActions,
) {
    SectionHeader(stringResource(R.string.privacy_section_device))
    SwitchRow(
        label = stringResource(R.string.privacy_app_lock),
        checked = state.appLock,
        onCheckedChange = actions::onAppLock,
        enabled = extras.ready && !extras.busy,
        modifier = Modifier.testTag(PrivacyTags.APP_LOCK),
    )
    SwitchRow(
        label = stringResource(R.string.privacy_block_screenshots),
        checked = state.blockScreenshots,
        onCheckedChange = actions::onBlockScreenshots,
        enabled = extras.ready,
        modifier = Modifier.testTag(PrivacyTags.BLOCK_SCREENSHOTS),
    )
    SwitchRow(
        label = stringResource(R.string.privacy_always_relay_calls),
        checked = state.alwaysRelayCalls,
        onCheckedChange = actions::onAlwaysRelayCalls,
        enabled = extras.ready,
        modifier = Modifier.testTag(PrivacyTags.ALWAYS_RELAY_CALLS),
    )
}

@Composable
private fun AccountSection(
    state: PrivacySettings,
    extras: PrivacyExtras,
    actions: PrivacyActions,
) {
    SectionHeader(stringResource(R.string.privacy_section_account))
    val on = stringResource(R.string.privacy_on)
    val off = stringResource(R.string.privacy_off)
    ValueRow(
        label = stringResource(R.string.privacy_registration_lock),
        value = if (state.registrationLock) on else off,
        onClick = actions::onRegistrationLock,
        enabled = extras.ready && !extras.busy,
        modifier = Modifier.testTag(PrivacyTags.REGISTRATION_LOCK),
    )
    ValueRow(
        label = stringResource(R.string.privacy_linked_devices),
        value = stringResource(R.string.privacy_linked_devices_value, extras.linkedDevices, LinkedDevice.MAX_DEVICES),
        chevron = true,
        onClick = actions::onLinkedDevices,
        modifier = Modifier.testTag(PrivacyTags.LINKED_DEVICES),
    )
    val lastBackup = extras.lastBackupLabel
    ValueRow(
        label = stringResource(R.string.privacy_secure_backups),
        value =
        when {
            !extras.backupsOn -> off
            lastBackup != null -> stringResource(R.string.privacy_backups_on_last, lastBackup)
            else -> on
        },
        chevron = true,
        onClick = actions::onBackups,
        modifier = Modifier.testTag(PrivacyTags.SECURE_BACKUPS),
    )
}
