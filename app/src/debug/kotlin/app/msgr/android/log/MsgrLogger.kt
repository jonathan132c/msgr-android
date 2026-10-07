package app.msgr.android.log

import android.util.Log
import app.msgr.core.log.Logger

/**
 * Debug-build [Logger] over android.util.Log. This package is the one place detekt allows android.util.Log;
 * only event names and the throwable's type reach logcat, never a throwable message.
 */
object MsgrLogger : Logger {
    override fun info(tag: String, event: String) {
        Log.i(tag, event)
    }

    override fun warn(tag: String, event: String) {
        Log.w(tag, event)
    }

    override fun error(tag: String, event: String, throwable: Throwable) {
        Log.e(tag, "$event (${throwable.javaClass.name})")
    }
}
