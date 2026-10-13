package app.msgr.android

import android.app.Application
import androidx.lifecycle.ProcessLifecycleOwner
import app.msgr.android.keys.PreKeySync
import app.msgr.android.messaging.OutboxRunner

/**
 * The process-wide entry point, so process-level triggers live here rather than in MainActivity: the pre-key refresh
 * (MSGR-3.4-ANDROID) and the outbox runner (MSGR-3.6-ANDROID) on every app foreground. Both do nothing until a
 * device credential exists.
 */
class MsgrApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ProcessLifecycleOwner.get().lifecycle.addObserver(PreKeySync.foregroundObserver(this))
        ProcessLifecycleOwner.get().lifecycle.addObserver(OutboxRunner.foregroundObserver(this))
    }
}
