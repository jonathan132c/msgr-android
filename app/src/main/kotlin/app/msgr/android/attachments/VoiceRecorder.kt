package app.msgr.android.attachments

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import app.msgr.android.log.MsgrLogger
import java.io.File
import java.io.IOException

/** A finished recording: the MPEG-4 file (deleted by whoever sends it) and its length. */
class Recording(
    val file: File,
    val durationMs: Long,
) {
    override fun toString(): String = "Recording(${durationMs}ms)"
}

/**
 * Hold-to-record voice notes (MSGR-5.4-ANDROID): MediaRecorder from the MIC, AAC in MPEG-4 at 32 kbps mono — the
 * contract's audio/mp4 voice note. The microphone is open ONLY between [start] and [stop]/[cancel], i.e. while the user
 * holds "Record voice message"; RECORD_AUDIO is asked for at the first hold.
 *
 * The one plaintext-on-disk exception, kept as small as possible: MPEG-4 output needs a seekable file, so the
 * recording is written to noBackupFilesDir/[FILE_NAME] (excluded from every backup) and is encrypted and DELETED as
 * soon as it is sent ([stop]'s caller) or discarded ([cancel]); a stale one left by a killed process is deleted at
 * process start ([sweepStale], MSGR-11.22-ANDROID) — not only at the next [start], which might never come. Main-thread
 * use only, like MediaRecorder itself.
 */
class VoiceRecorder(
    context: Context,
) {
    private val app = context.applicationContext
    private val file = recordingFile(app.noBackupFilesDir)
    private var recorder: MediaRecorder? = null
    private var startedAt = 0L

    /** True while the microphone is recording. */
    val isRecording: Boolean get() = recorder != null

    /** Opens the microphone and starts recording; false (nothing held) when the platform refuses. */
    fun start(): Boolean {
        cancel()
        val next = newRecorder()
        return try {
            next.setAudioSource(MediaRecorder.AudioSource.MIC)
            next.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            next.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            next.setAudioEncodingBitRate(BIT_RATE)
            next.setAudioChannels(1)
            next.setAudioSamplingRate(SAMPLE_RATE)
            next.setOutputFile(file.path)
            next.prepare()
            next.start()
            recorder = next
            startedAt = SystemClock.elapsedRealtime()
            true
        } catch (e: IOException) {
            fail(next, e)
        } catch (e: IllegalStateException) {
            fail(next, e)
        } catch (e: SecurityException) {
            fail(next, e)
        }
    }

    /** Stops and returns the recording, or null (file deleted) when it was too short to keep or did not finalize. */
    // detekt ReturnCount: nothing recording, and nothing worth keeping, each end early with null.
    @Suppress("ReturnCount")
    fun stop(): Recording? {
        val current = recorder ?: return null
        recorder = null
        val duration = SystemClock.elapsedRealtime() - startedAt
        val finished =
            try {
                current.stop()
                true
            } catch (
                // detekt TooGenericExceptionCaught: MediaRecorder.stop throws a bare RuntimeException when nothing was
                // captured (a very short press); that is an expected outcome, not a crash.
                @Suppress("TooGenericExceptionCaught") e: RuntimeException,
            ) {
                MsgrLogger.error(TAG, "voice_stop_failed", e)
                false
            } finally {
                current.release()
            }
        if (!finished || duration < MIN_DURATION_MS || !file.isFile) {
            file.delete()
            return null
        }
        return Recording(file, duration)
    }

    /** Stops without keeping anything: the microphone closes and the file is deleted. */
    fun cancel() {
        recorder?.let { current ->
            recorder = null
            try {
                current.stop()
            } catch (_: RuntimeException) {
                // Nothing captured yet: there is nothing to finalize, and the file is deleted below either way.
            }
            current.release()
        }
        file.delete()
    }

    private fun fail(
        next: MediaRecorder,
        e: Exception,
    ): Boolean {
        MsgrLogger.error(TAG, "voice_start_failed", e)
        next.release()
        file.delete()
        return false
    }

    private fun newRecorder(): MediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        MediaRecorder(app)
    } else {
        // The context-less constructor is deprecated from API 31 only; it is the one API 26-30 has.
        @Suppress("DEPRECATION")
        MediaRecorder()
    }

    /** The recording file's one location, and the process-start sweep of a recording a killed process left. */
    companion object {
        private const val TAG = "msgr.voice"
        private const val FILE_NAME = "rec.tmp"
        private const val BIT_RATE = 32_000
        private const val SAMPLE_RATE = 44_100
        private const val MIN_DURATION_MS = 500L

        /**
         * Deletes a plaintext recording a killed process left behind (MSGR-11.22-ANDROID). Call once at process start,
         * before any [VoiceRecorder] exists: no recording can be in progress yet, so whatever is there is stale.
         */
        fun sweepStale(context: Context) {
            if (sweepStale(context.applicationContext.noBackupFilesDir)) MsgrLogger.info(TAG, "voice_stale_deleted")
        }

        /** Deletes the recording under [noBackupDir]; true when one was there. The JVM-testable half of the sweep. */
        internal fun sweepStale(noBackupDir: File): Boolean = recordingFile(noBackupDir).delete()

        private fun recordingFile(noBackupDir: File): File = File(noBackupDir, FILE_NAME)
    }
}
