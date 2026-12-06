package app.msgr.android.ui.camera

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/**
 * The RECORD_AUDIO check the camera's video reads (MSGR-31.5-ANDROID). RECORD_AUDIO is already declared for voice
 * messages (MSGR-5.4); the camera asks for it only when the first video is started from Video mode, and without it a
 * clip records silently. Only tests replace [check]: a runtime grant cannot be revoked in-process (revoking kills the
 * app) — CameraPermission's and CallPermissions' pattern.
 */
object MicPermission {
    val system: (Context) -> Boolean = { context ->
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    @Volatile
    var check: (Context) -> Boolean = system

    /** Whether this process already asked once from the camera: "only on the first video". */
    @Volatile
    var asked: Boolean = false
}

/** The system's RequestPermission for RECORD_AUDIO, whose "already granted" shortcut reads [MicPermission.check]. */
internal class RequestRecordAudioPermission : ActivityResultContract<Unit, Boolean>() {
    private val system = ActivityResultContracts.RequestPermission()

    override fun createIntent(
        context: Context,
        input: Unit,
    ): Intent = system.createIntent(context, Manifest.permission.RECORD_AUDIO)

    override fun parseResult(
        resultCode: Int,
        intent: Intent?,
    ): Boolean = system.parseResult(resultCode, intent)

    override fun getSynchronousResult(
        context: Context,
        input: Unit,
    ): SynchronousResult<Boolean>? = if (MicPermission.check(context)) SynchronousResult(true) else null
}
