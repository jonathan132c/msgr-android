package app.msgr.android.ui.nav

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import app.msgr.android.R
import app.msgr.android.calls.CallLaunch
import app.msgr.android.calls.CallRequest
import app.msgr.android.calls.CallRuntime
import app.msgr.android.calls.CallView
import app.msgr.android.messaging.Messaging
import app.msgr.android.ui.calls.CallsRoute
import app.msgr.android.ui.calls.CallsTags
import app.msgr.android.ui.conversation.ConversationIcons
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.pressFill
import app.msgr.core.calls.CallSnapshot
import app.msgr.core.calls.CallState
import kotlinx.coroutines.flow.flowOf

// Shell pieces added by MSGR-8.7-ANDROID: the Calls tab's history, and the return-to-call banner that brings the user
// back to a ringing or connected call from any shell screen.

/** The Calls tab: its title, then the history ([CallsRoute]); a row opens its conversation. */
internal fun NavGraphBuilder.callsDestinations(navController: NavHostController) {
    composable(MsgrRoutes.CALLS) {
        TabTitleScreen(TopLevelTab.Calls.label) {
            CallsRoute(
                onOpenConversation = { id -> navController.openConversation(id) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * True while the shell shows the return-to-call banner (MSGR-8.7-ANDROID): [call] rings or lasts
 * ([CallSnapshot.inProgress] — a ring timeout, a hangup, a decline or a failure ends it) and the call screen itself is
 * not the current [route].
 */
internal fun returnToCallVisible(
    call: CallSnapshot,
    route: String?,
): Boolean = call.inProgress && route != MsgrRoutes.CALL

/**
 * The return-to-call banner (MSGR-8.7-ANDROID), the shell's top bar while a call rings or lasts off the call screen. It
 * follows the process-wide [CallRuntime]'s state, so it survives tab changes and the app going to the background and
 * back. A tap asks [CallLaunch] only to SHOW the call: the call screen's request runner places nothing for
 * [CallRequest.Show], so returning never sends a second offer or starts another session. It is composed inside the
 * shell, under the app-lock gate and the shell's FLAG_SECURE rule.
 */
@Composable
internal fun ReturnToCallBanner(route: String?) {
    val context = LocalContext.current.applicationContext
    val runtime by produceState<CallRuntime?>(initialValue = null, context) {
        value = Messaging.guarded("calls_banner_runtime_failed") { Messaging.get(context)?.calls }
    }
    val view by remember(runtime) { runtime?.state ?: flowOf(CallView()) }.collectAsState(initial = CallView())
    if (!returnToCallVisible(view.call, route)) return
    val text =
        when (view.call.state) {
            CallState.IncomingRinging -> stringResource(R.string.calls_return_incoming, view.peerTitle)
            CallState.OutgoingRinging -> stringResource(R.string.calls_return_ringing, view.peerTitle)
            else -> stringResource(R.string.calls_return_connected, view.peerTitle)
        }
    val label = stringResource(R.string.calls_return_label)
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            // MSGR-27.2-ANDROID: the banner's fill is a press surface (grows 1dp while held, no raised overlay).
            .pressFill(accentFillBrush())
            .statusBarsPadding()
            .heightIn(min = MinTouchTarget)
            .clickable(onClickLabel = label, role = Role.Button) { CallLaunch.request(CallRequest.Show) }
            .testTag(CallsTags.RETURN_BANNER)
            .padding(horizontal = MsgrDimens.screenHorizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.pinnedBannerGap),
    ) {
        Icon(
            imageVector = if (view.call.video) ConversationIcons.video else ConversationIcons.phone,
            contentDescription = null,
            tint = MsgrColors.onAccent,
        )
        Text(
            text = text,
            style = MsgrTypography.bodyStrong,
            color = MsgrColors.onAccent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
