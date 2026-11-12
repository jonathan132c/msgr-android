package app.msgr.android

import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.ExternalResource

/**
 * Writes the global animator duration scale through the shell for one test, then puts the old value back — the real
 * system signal `rememberMotionEnabled()` reads, so the device's own animation setting never decides an outcome.
 * Shared by ConversationTypingTest (MSGR-3.16-ANDROID) and ChatListTypingTest (MSGR-22.1-ANDROID).
 */
class AnimatorScaleRule : ExternalResource() {
    private var previous: String? = null

    fun set(value: String) {
        if (previous == null) previous = shell("settings get global $SETTING")
        shell("settings put global $SETTING $value")
        val now = shell("settings get global $SETTING")
        check(now.toFloat() == value.toFloat()) { "animator duration scale is $now after writing $value" }
    }

    override fun after() {
        val restore = previous ?: return
        if (restore == "null") {
            shell("settings delete global $SETTING")
        } else {
            shell("settings put global $SETTING $restore")
        }
    }

    /** Runs [command] as the shell user and waits for it by reading its output to the end. */
    private fun shell(command: String): String {
        val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(output).bufferedReader().use { it.readText().trim() }
    }

    private companion object {
        const val SETTING = "animator_duration_scale"
    }
}
