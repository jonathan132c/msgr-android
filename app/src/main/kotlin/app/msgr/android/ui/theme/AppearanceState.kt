package app.msgr.android.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import app.msgr.android.device.AppearanceMirror
import app.msgr.android.ui.nav.openSettings
import app.msgr.core.settings.AppearanceSetting
import app.msgr.core.settings.Settings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

// MSGR-25.2-ANDROID: the Appearance setting's stored choice wired into the production theme resolution.

/** The theme resolver's [Appearance] for a stored :core choice (:core cannot import :app's enum). */
fun AppearanceSetting.toAppearance(): Appearance = when (this) {
    AppearanceSetting.System -> Appearance.System
    AppearanceSetting.Light -> Appearance.Light
    AppearanceSetting.Dark -> Appearance.Dark
}

/** The stored :core choice for a picked [Appearance]. */
fun Appearance.toSetting(): AppearanceSetting = when (this) {
    Appearance.System -> AppearanceSetting.System
    Appearance.Light -> AppearanceSetting.Light
    Appearance.Dark -> AppearanceSetting.Dark
}

/**
 * The saved appearance, followed live: every write to msgr.db's appearance row emits here, so a pick in Settings
 * re-themes the running activity with no relaunch. A database that could not be opened reads as System (the device
 * decides), never a guess at the user's choice. Pure over [Settings] so the binding tests on the JVM.
 */
internal fun savedAppearance(settings: Settings?): Flow<Appearance> {
    val stored = settings?.appearance ?: return flowOf(Appearance.System)
    return stored.map { it.toAppearance() }.distinctUntilChanged()
}

/**
 * The saved appearance in composition. Until msgr.db (opened off the main thread) has answered it is
 * [AppearanceMirror]'s synchronous copy of the last value read from it, so the first frame is already in the saved
 * theme (review round 1: starting from null drew a saved Dark/Light user's shell in the device palette, then flipped
 * it on every launch); then the live value, each one mirrored for the next launch. Null only when nothing was ever
 * mirrored (a fresh install); MainActivity resolves null like System, so the shell is never held back for the read. A
 * failed open reads System as before but leaves the mirror alone.
 */
@Composable
fun rememberSavedAppearance(): Appearance? {
    val context = LocalContext.current.applicationContext
    val mirrored = remember(context) { AppearanceMirror.read(context)?.toAppearance() }
    val saved by produceState(initialValue = mirrored, context) {
        val settings = openSettings(context)
        savedAppearance(settings).collect {
            if (settings != null) AppearanceMirror.write(context, it.toSetting())
            value = it
        }
    }
    return saved
}
