package app.msgr.android.ui.onboarding

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.ui.nav.openSettings
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.core.onboarding.OnboardingRules
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * The launch gate in front of the main screen (MSGR-3.17-ANDROID). For a registered account it decides ONCE per
 * composition, from [load], whether to compose [onboarding] INSTEAD of [content] — the AppLockGate pattern, so the
 * chat shell does not exist underneath onboarding and Back cannot reach it. Until the decision is read it shows a
 * blank surface, so neither the chat list nor a step flashes first. The decision is latched (and survives a rotation):
 * confirming a username mid-flow does not drop the user out of the profile and contacts steps; only onboarding's own
 * completion switches to [content].
 */
@Composable
fun OnboardingGate(
    load: suspend (Context) -> Boolean = { loadEntersOnboarding(it) },
    onboarding: @Composable (onComplete: () -> Unit) -> Unit = { done -> OnboardingRoute(onComplete = done) },
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val currentLoad by rememberUpdatedState(load)
    // null until read; then whether this composition is onboarding.
    var onboards by rememberSaveable { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(context) {
        if (onboards == null) onboards = currentLoad(context)
    }
    when (onboards) {
        null ->
            Box(
                modifier =
                Modifier
                    .fillMaxSize()
                    .background(MsgrColors.background)
                    .testTag(OnboardingTags.PENDING),
            )
        true -> onboarding { onboards = false }
        false -> content()
    }
}

/**
 * Whether this launch onboards ([OnboardingRules.entersOnboarding]): the onboarding flag from msgr.device, then the
 * confirmed username from msgr.db's settings. The gate sits inside AppLockGate, which composes it only once msgr.db's
 * settings have opened; should an open still fail here, launch goes to the main screen (where every screen already
 * handles an unavailable database) rather than trapping a registered user in a flow that cannot save.
 */
internal suspend fun loadEntersOnboarding(
    context: Context,
    io: CoroutineDispatcher = Dispatchers.IO,
): Boolean {
    val completed = withContext(io) { DeviceCredentialStore.get(context).onboardingComplete() }
    val settings = if (completed) null else openSettings(context)
    return settings != null && OnboardingRules.entersOnboarding(settings.username.first(), completed)
}
