package app.msgr.android.ui.notify

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.max
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import app.msgr.android.notify.BannerScreen
import app.msgr.android.notify.InAppBannerController
import app.msgr.android.notify.InAppBannerModel
import app.msgr.android.notify.InAppBannerState
import app.msgr.android.notify.PendingOpen
import app.msgr.android.profile.AvatarBitmaps
import app.msgr.android.ui.conversation.rememberMotionEnabled
import app.msgr.android.ui.nav.MsgrRoutes
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.bannerSideMargin
import app.msgr.android.ui.theme.bannerSlideEasing
import app.msgr.android.ui.theme.bannerSlideFrom
import app.msgr.android.ui.theme.bannerSlideMs
import app.msgr.android.ui.theme.bannerTop
import kotlinx.coroutines.delay

/**
 * Hosts the in-app message banner (MSGR-19.1-ANDROID) once, above the chat shell and inside AppLockGate — which
 * composes the lock view INSTEAD of its content, so the banner can never draw over the lock screen. It reports what is
 * behind it to [state] (the conversation on top of [shellNav]'s back stack, and whether the call screen shows), draws
 * the one banner [state] holds, runs its 4 s life on [state]'s clock (polled, so a test moves the pinned clock instead
 * of sleeping) and wires its gestures: a tap asks [PendingOpen] for the conversation — the same destination a tapped
 * notification gets — and removes the banner. It slides in from above unless the system's "Remove animations" is on,
 * which also hides the timer line. This host sits outside the shell's inset-handling Scaffold, so it applies
 * [windowInsets] itself: the side margins start inside the safe sides, and the artboard's top offset (measured from
 * the frame's edge) grows only when [windowInsets]'s safe top is taller than it.
 */
@Composable
internal fun InAppBannerHost(
    shellNav: NavHostController,
    state: InAppBannerState = InAppBannerController.state,
    windowInsets: WindowInsets = WindowInsets.safeDrawing,
) {
    val entry by shellNav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val top = if (route == MsgrRoutes.CONVERSATION) entry?.arguments?.getString(MsgrRoutes.CONVERSATION_ARG) else null
    val screen = BannerScreen(topConversationId = top, callShowing = route == MsgrRoutes.CALL)
    LaunchedEffect(state, screen) { state.onScreen(screen) }
    // Leaving the composition (the app locked, the activity went away): no banner outlives the host that drew it.
    DisposableEffect(state) {
        onDispose {
            state.onScreen(BannerScreen())
            state.dismiss()
        }
    }
    val banner by state.banner.collectAsState()
    val shown = banner ?: return
    val actions = remember(state) { HostActions(state) }
    // The artboard measures the top offset from the frame's edge, below its status band: the safe top is a minimum
    // clearance, never added to it.
    val safeTop = with(LocalDensity.current) { windowInsets.getTop(this).toDp() }
    Box(
        modifier =
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(windowInsets.only(WindowInsetsSides.Horizontal)),
    ) {
        key(shown.conversationId) {
            Banner(shown, state, actions, max(MsgrDimens.bannerTop, safeTop), Modifier.align(Alignment.TopCenter))
        }
    }
}

/** One conversation's banner: the slide-in, the life's poll and the card. */
@Composable
private fun Banner(
    shown: InAppBannerModel,
    state: InAppBannerState,
    actions: InAppBannerActions,
    top: Dp,
    modifier: Modifier = Modifier,
) {
    val motion = rememberMotionEnabled()
    val appear = remember { Animatable(if (motion) 0f else 1f) }
    LaunchedEffect(motion) {
        if (motion) {
            appear.animateTo(1f, tween(MsgrDimens.bannerSlideMs, easing = MsgrDimens.bannerSlideEasing))
        } else {
            appear.snapTo(1f)
        }
    }
    var remaining by remember { mutableLongStateOf(state.remainingMs()) }
    // Restarted on every show or update; a held press only freezes what remainingMs() reports.
    LaunchedEffect(shown.shownAt) {
        while (!state.expire()) {
            remaining = state.remainingMs()
            delay(LIFE_POLL_MS)
        }
    }
    val photo = remember(shown.peerAci) { shown.peerAci?.let { AvatarBitmaps.cache.peekLatest(it) } }
    InAppBannerCard(
        model = shown,
        photo = photo,
        // Reduced motion: no timer line at all (the life still runs).
        timerFraction = if (motion) ({ remaining.toFloat() / InAppBannerState.LIFE_MS }) else null,
        actions = actions,
        modifier =
        modifier
            .padding(
                start = MsgrDimens.bannerSideMargin,
                end = MsgrDimens.bannerSideMargin,
                top = top,
            ).graphicsLayer {
                val progress = appear.value
                translationY = (1f - progress) * MsgrDimens.bannerSlideFrom * size.height
                alpha = progress.coerceIn(0f, 1f)
            },
    )
}

/** What the banner's gestures do; the host wires them to the process-wide state. */
internal interface InAppBannerActions {
    /** A tap: open the conversation and remove the banner. */
    fun onOpen()

    /** The close button or a swipe up: remove the banner. */
    fun onDismiss()

    /** A finger went down on the banner ([held] true) or came up (false): pause or resume its life. */
    fun onHold(held: Boolean)
}

/** The card's gestures over the process-wide state. */
private class HostActions(
    private val state: InAppBannerState,
) : InAppBannerActions {
    override fun onOpen() {
        state.open()?.let(PendingOpen::open)
    }

    override fun onDismiss() = state.dismiss()

    override fun onHold(held: Boolean) = if (held) state.hold() else state.release()
}

/** How often the life is checked against the clock (and the timer line redrawn). */
private const val LIFE_POLL_MS = 50L
