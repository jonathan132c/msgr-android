package app.msgr.android

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.test.runner.AndroidJUnitRunner

/**
 * The instrumentation runner (MSGR-3.7-ANDROID): grants POST_NOTIFICATIONS before any test runs, so the API 33+
 * permission dialog the chat shell asks for once can never cover a Compose screen under test.
 */
class MsgrTestRunner : AndroidJUnitRunner() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            uiAutomation.grantRuntimePermission(targetContext.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
