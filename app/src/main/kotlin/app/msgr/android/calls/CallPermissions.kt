package app.msgr.android.calls

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat

/**
 * The runtime permissions a call needs (MSGR-8.2-ANDROID), asked for by the call screen at first use — placing or
 * answering a call asks for RECORD_AUDIO, and turning the camera on (or a video call) for CAMERA — never at launch.
 */
internal object CallPermissions {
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

    private fun granted(
        context: Context,
        permission: String,
    ): Boolean = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
