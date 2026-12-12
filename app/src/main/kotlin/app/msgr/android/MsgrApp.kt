package app.msgr.android

import android.app.Application
import androidx.lifecycle.ProcessLifecycleOwner
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.attachments.VoiceRecorder
import app.msgr.android.calls.CallNotifier
import app.msgr.android.keys.PreKeySync
import app.msgr.android.messaging.BackupCatchUp
import app.msgr.android.messaging.BlocksSync
import app.msgr.android.messaging.ExpiryRunner
import app.msgr.android.messaging.LinkedDevices
import app.msgr.android.messaging.LiveDelivery
import app.msgr.android.messaging.MediaConfigSync
import app.msgr.android.messaging.OutboxRunner
import app.msgr.android.messaging.StoryExpiryRunner
import app.msgr.android.notify.MessageNotifier
import app.msgr.android.push.PushSync
import app.msgr.android.share.ShareShortcuts

/**
 * The process-wide entry point, so process-level triggers live here rather than in MainActivity: the pre-key refresh
 * (MSGR-3.4-ANDROID), the outbox runner (MSGR-3.6-ANDROID) and live delivery (MSGR-3.7-ANDROID: mailbox drain then
 * WebSocket on every app foreground, closed 30 s after background) and the block-list reconcile (MSGR-5.6-ANDROID) on
 * every app foreground, plus the "Messages"
 * notification channel and the FCM token check on every start. All of them do nothing until a valid device credential
 * exists. Every start also deletes a plaintext voice recording a killed process left behind (MSGR-11.22-ANDROID) and
 * any camera capture left in the encrypted capture cache (MSGR-31.3-ANDROID), and
 * starts the disappearing-message expiry job (MSGR-5.2-ANDROID), which every foreground restarts if it ended.
 */
class MsgrApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // One unlink in noBackupFilesDir, before any recorder exists: the plaintext must not wait for the next hold.
        VoiceRecorder.sweepStale(this)
        // MSGR-31.3-ANDROID: a camera capture a killed process left in cacheDir/captures goes before any camera opens.
        CaptureStore.sweepStale(this)
        MessageNotifier.createChannel(this)
        // MSGR-8.2-ANDROID: incoming calls ring on their own "Calls" channel.
        CallNotifier.createChannel(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(PreKeySync.foregroundObserver(this))
        ProcessLifecycleOwner.get().lifecycle.addObserver(OutboxRunner.foregroundObserver(this))
        ProcessLifecycleOwner.get().lifecycle.addObserver(LiveDelivery.foregroundObserver(this))
        ProcessLifecycleOwner.get().lifecycle.addObserver(BlocksSync.foregroundObserver(this))
        // MSGR-31.7-ANDROID: GET /config on every foreground (launch), the review's HD default cached in settings.
        ProcessLifecycleOwner.get().lifecycle.addObserver(MediaConfigSync.foregroundObserver(this))
        // MSGR-7.2-ANDROID: the linked-device list (Privacy's "N of 5", the sentSync targets) on every foreground.
        ProcessLifecycleOwner.get().lifecycle.addObserver(LinkedDevices.foregroundObserver(this))
        ProcessLifecycleOwner.get().lifecycle.addObserver(ExpiryRunner.foregroundObserver(this))
        // MSGR-11.35-ANDROID: an overdue backup catches up from the foreground, where its foreground grant is allowed.
        ProcessLifecycleOwner.get().lifecycle.addObserver(BackupCatchUp.foregroundObserver(this))
        // On every start, not only in the foreground: what expired while the process was dead goes now.
        ExpiryRunner.start(this)
        // MSGR-23.2-ANDROID: stories past their 24 h go at app start, then on a timer set for the next expires_at.
        StoryExpiryRunner.start(this)
        // MSGR-28.2-ANDROID: recent chats as direct-share targets, kept in step with msgr.db; restarted on foreground
        // so a registration finished in this process starts it, and withdrawn while there is no credential.
        ShareShortcuts.start(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(ShareShortcuts.foregroundObserver(this))
        PushSync.launchSyncCurrent(this)
    }
}
