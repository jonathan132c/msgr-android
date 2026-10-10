package app.msgr.android

import android.app.Application
import androidx.lifecycle.ProcessLifecycleOwner
import app.msgr.android.keys.PreKeySync

/**
 * The process-wide entry point, so process-level triggers live here rather than in MainActivity: today the
 * pre-key refresh on every app foreground (MSGR-3.4-ANDROID).
 */
class MsgrApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ProcessLifecycleOwner.get().lifecycle.addObserver(PreKeySync.foregroundObserver(this))
    }
}
