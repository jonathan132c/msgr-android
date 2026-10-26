package app.msgr.android.calls

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/**
 * The runtime permissions a call needs (MSGR-8.2-ANDROID), asked for by the call screen at first use — placing or
 * answering a call asks for RECORD_AUDIO, and turning the camera on (or a video call) for CAMERA — never at launch.
 */
internal object CallPermissions {
    /** The package manager's answer: what [check] is outside tests. */
    val system: (Context, String) -> Boolean = { context, permission ->
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * The one permission check every call path reads. Only instrumented tests replace it (MSGR-8.7-ANDROID): a runtime
     * grant cannot be revoked in-process — revoking kills the app — so a test of the "not granted" path needs it.
     */
    @Volatile
    var check: (Context, String) -> Boolean = system

    /** True when RECORD_AUDIO is granted: no call starts or is answered without it. */
    fun microphone(context: Context): Boolean = granted(context, Manifest.permission.RECORD_AUDIO)

    /** True when CAMERA is granted: the camera opens, and the service claims the camera type, only then. */
    fun camera(context: Context): Boolean = granted(context, Manifest.permission.CAMERA)

    /** What to ask for before a call: the microphone, plus the camera when it starts with video and lacks it. */
    fun missing(
        context: Context,
        video: Boolean,
    ): List<String> = listOfNotNull(
        Manifest.permission.RECORD_AUDIO.takeUnless { microphone(context) },
        Manifest.permission.CAMERA.takeIf { video && !camera(context) },
    )

    /** True when [permission] is granted, by [check]. */
    fun granted(
        context: Context,
        permission: String,
    ): Boolean = check(context, permission)
}

/**
 * The system's RequestMultiplePermissions, except that its "already granted" shortcut reads [CallPermissions] — the
 * check the call screen made before asking — so the shortcut and that check can never disagree.
 */
internal class RequestCallPermissions : ActivityResultContract<Array<String>, Map<String, Boolean>>() {
    private val system = ActivityResultContracts.RequestMultiplePermissions()

    override fun createIntent(
        context: Context,
        input: Array<String>,
    ): Intent = system.createIntent(context, input)

    override fun parseResult(
        resultCode: Int,
        intent: Intent?,
    ): Map<String, Boolean> = system.parseResult(resultCode, intent)

    override fun getSynchronousResult(
        context: Context,
        input: Array<String>,
    ): SynchronousResult<Map<String, Boolean>>? = if (input.all { CallPermissions.granted(context, it) }) {
        SynchronousResult(input.associateWith { true })
    } else {
        null
    }
}
