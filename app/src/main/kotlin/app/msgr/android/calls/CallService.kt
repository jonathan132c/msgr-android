package app.msgr.android.calls

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Holds a 1:1 call while the app is in the background (MSGR-8.2-ANDROID): a foreground service of type microphone —
 * plus camera while the camera is on and granted — showing CallNotifier's ongoing-call notification. It holds no call
 * state: CallRuntime starts it when a call is placed or answered (the app is in the foreground then, as Android 14's
 * while-in-use rule requires), restarts it to change the camera type, and stops it when the call ends.
 */
class CallService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val camera = intent?.getBooleanExtra(EXTRA_CAMERA, false) == true && CallPermissions.camera(this)
        val types =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                    (if (camera) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0)
            } else {
                0
            }
        ServiceCompat.startForeground(this, CallNotifier.ONGOING_ID, CallNotifier.ongoing(this), types)
        return START_NOT_STICKY
    }

    /** Starting and stopping it from the call runtime. */
    companion object {
        private const val EXTRA_CAMERA = "app.msgr.android.extra.CALL_CAMERA"

        /** Starts (or updates) the service; [camera] adds the camera type when CAMERA is granted. */
        fun start(
            context: Context,
            camera: Boolean,
        ) {
            if (!CallPermissions.microphone(context)) return
            val intent = Intent(context, CallService::class.java).putExtra(EXTRA_CAMERA, camera)
            ContextCompat.startForegroundService(context, intent)
        }

        /** Stops the service; a no-op when it is not running. */
        fun stop(context: Context) {
            // A service stops by component, not Intent identity, so a fresh Intent naming it is correct; it is
            // built by a helper so lint's ImplicitSamInstance heuristic (new instance into a stop call) stays quiet.
            val intent = serviceIntent(context)
            context.stopService(intent)
        }

        private fun serviceIntent(context: Context): Intent = Intent(context, CallService::class.java)
    }
}
