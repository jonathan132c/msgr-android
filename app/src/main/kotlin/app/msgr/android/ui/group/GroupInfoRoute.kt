package app.msgr.android.ui.group

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.msgr.android.BuildConfig
import app.msgr.android.R
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.profile.rememberScreenshotFlags
import app.msgr.android.ui.conversation.rememberContactTitles
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.core.groups.GroupFailure
import app.msgr.core.groups.GroupInfoRules
import app.msgr.core.groups.GroupLinks
import app.msgr.core.groups.GroupOutcome
import app.msgr.core.groups.GroupPermission
import app.msgr.core.groups.PermissionLevel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

/**
 * Group info for group [groupId] (MSGR-6.2-ANDROID), opened from the group conversation's header, under
 * [SecureWindow] like the conversation behind it: [GroupInfoScreen] over the stored group (re-read after every write)
 * and the messaging runtime's GroupRuntime. Opening it re-reads the roster from the relay once, so an admin sees new
 * join requests. Member names come from this device's direct conversations (their contact titles). A refused or failed
 * action shows "That did not go through"; leaving returns to the chat list. Disbanding (MSGR-33.3-ANDROID) shows
 * progress, then returns to the chat list once the group is gone, or names why it is not ([DisbandOutcomes]).
 */
// detekt LongParameterList: one navigation callback per screen Group info opens, plus the link base URL tests replace.
@Suppress("LongParameterList")
@Composable
fun GroupInfoRoute(
    groupId: String,
    onBack: () -> Unit,
    onLeft: () -> Unit,
    onOpenTimer: () -> Unit,
    onOpenAddMembers: () -> Unit = {},
    publicBaseUrl: String = BuildConfig.MSGR_PUBLIC_BASE_URL,
) {
    SecureWindow()
    val context = LocalContext.current
    val runtime by produceState<MessagingRuntime?>(initialValue = null, context) {
        value = Messaging.guarded("group_runtime_failed") { Messaging.get(context.applicationContext) }
    }
    val record by remember(runtime, groupId) { runtime?.groups?.observe(groupId) ?: emptyFlow() }
        .collectAsState(initial = null)
    val names = rememberContactTitles()
    // MSGR-33.6-ANDROID: member rows of people who allow screenshots carry the dot; follows msgr.db while open.
    val screenshotFlags = rememberScreenshotFlags()
    LaunchedEffect(runtime, groupId) {
        val groups = runtime?.groups ?: return@LaunchedEffect
        Messaging.guarded("group_refresh_failed") { groups.refresh(groupId) }
    }
    var panel by remember { mutableStateOf<GroupPanel?>(null) }
    var problem by remember { mutableStateOf(false) }
    var disband by remember { mutableStateOf(DisbandUi()) }
    // MSGR-33.9-ANDROID: the screenshot switch shows the picked value while its PATCH is in flight, and the relay's 403
    // puts it back and says why under the switch's own tag — never the generic ProblemDialog.
    var screenshots by remember { mutableStateOf(GroupScreenshotUi()) }
    val scope = rememberCoroutineScope()
    val group = record ?: return
    val selfAci = runtime?.selfAci ?: return
    val state = GroupInfoRules.state(group, selfAci, names::get)
    val inviteUrl = group.inviteLinkId?.let { GroupLinks.shareUrl(publicBaseUrl, it) }
    val act: (suspend MessagingRuntime.() -> GroupOutcome) -> Unit = { action ->
        val ready = runtime
        if (ready != null) {
            scope.launch {
                val outcome = Messaging.guarded("group_action_failed") { ready.action() }
                if (outcome == null || outcome is GroupFailure) problem = true
            }
        }
    }
    val back = onBack
    val left = onLeft
    val openTimer = onOpenTimer
    val openAddMembers = onOpenAddMembers
    val linkLabel = stringResource(R.string.group_invite_link)
    GroupInfoScreen(
        state = state,
        inviteUrl = inviteUrl,
        screenshotsAllowed = screenshotFlags,
        actions =
        object : GroupInfoActions {
            override fun onBack() = back()

            override fun onEdit() {
                panel = GroupPanel.Edit
            }

            override fun onMentions() {
                panel = GroupPanel.Mentions
            }

            override fun onSearch() {
                panel = GroupPanel.Search
            }

            override fun onPermission(
                permission: GroupPermission,
                level: PermissionLevel,
            ) = act { groups.setPermission(groupId, permission, level) }

            override fun onApproval(on: Boolean) = act { groups.setInviteLinkApproval(groupId, on) }

            override fun onBlockScreenshotters(on: Boolean) {
                val ready = runtime ?: return
                screenshots = GroupScreenshotUi(on = on)
                scope.launch {
                    val outcome =
                        Messaging.guarded("group_screenshots_failed") {
                            ready.groups.setBlockScreenshotters(groupId, on)
                        }
                    // The switch always returns to the stored flag, which follows a PATCH that went through.
                    screenshots =
                        when {
                            outcome is GroupOutcome.Patched -> GroupScreenshotUi()
                            outcome == GroupFailure.NotAllowed -> GroupScreenshotUi(refused = true)
                            else -> GroupScreenshotUi().also { problem = true }
                        }
                }
            }

            override fun onCreateLink() = act { groups.createInviteLink(groupId) }

            override fun onShareLink() {
                inviteUrl?.let { context.shareText(it) }
            }

            override fun onCopyLink() {
                inviteUrl?.let { context.copySensitive(linkLabel, it) }
            }

            override fun onTimer() = openTimer()

            override fun onAddMembers() = openAddMembers()

            override fun onMakeAdmin(aci: String) = act { groups.makeAdmin(groupId, aci) }

            override fun onRemove(aci: String) = act { groups.remove(groupId, aci) }

            override fun onApprove(aci: String) = act { groups.approve(groupId, aci) }

            override fun onReject(aci: String) = act { groups.reject(groupId, aci) }

            override fun onLeave() {
                val ready = runtime ?: return
                scope.launch {
                    val outcome = Messaging.guarded("group_leave_failed") { ready.groups.leave(groupId) }
                    if (outcome is GroupOutcome.Patched) left() else problem = true
                }
            }

            override fun onDisband() {
                val ready = runtime ?: return
                disband = DisbandUi(busy = true)
                scope.launch {
                    val outcome = Messaging.guarded("group_disband_failed") { ready.groups.disband(groupId) }
                    val error = DisbandOutcomes.error(outcome)
                    disband = DisbandUi(error = error)
                    if (error == null) left()
                }
            }

            override fun onDisbandErrorClosed() {
                disband = DisbandUi()
            }
        },
        disband = disband,
        screenshots = screenshots,
    )
    GroupPanels(
        panel = panel,
        state = state,
        runtime = runtime,
        onEdit = { name, description -> act { groups.editInfo(groupId, name, description) } },
        onClose = { panel = null },
    )
    if (problem) ProblemDialog(onClose = { problem = false })
}

/** Which overlay Group info shows: the Edit dialog, or the Mentions / Search message list. */
internal enum class GroupPanel {
    Edit,
    Mentions,
    Search,
}

/** The share sheet with the invite link as plain text. */
private fun Context.shareText(text: String) {
    val send =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
    startActivity(Intent.createChooser(send, null))
}

/** The invite link on the clipboard, marked sensitive: it is a capability to join the group. */
private fun Context.copySensitive(
    label: String,
    text: String,
) {
    val clip = ClipData.newPlainText(label, text)
    clip.description.extras = PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
}

/** ClipDescription.EXTRA_IS_SENSITIVE's value (API 33), as UsernameRoute uses it; older platforms ignore it. */
private const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
