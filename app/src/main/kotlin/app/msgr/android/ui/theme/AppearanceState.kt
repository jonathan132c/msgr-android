package app.msgr.android.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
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
 * The saved appearance in composition: null until msgr.db (opened off the main thread) has answered, then the live
 * value. MainActivity resolves null like System — the device setting, which is also what the pre-Compose window
 * (`@style/Theme.Msgr`) shows — so the shell is never held back for the read.
 */
@Composable
fun rememberSavedAppearance(): Appearance? {
    val context = LocalContext.current.applicationContext
    val saved by produceState<Appearance?>(initialValue = null, context) {
        savedAppearance(openSettings(context)).collect { value = it }
    }
    return saved
}
