package app.msgr.android.log

import app.msgr.core.log.Logger

/** Release-build [Logger]: a no-op, so a release APK writes nothing to logcat. Same FQN as the debug one. */
object MsgrLogger : Logger {
    override fun info(tag: String, event: String) = Unit

    override fun warn(tag: String, event: String) = Unit

    override fun error(tag: String, event: String, throwable: Throwable) = Unit
}
