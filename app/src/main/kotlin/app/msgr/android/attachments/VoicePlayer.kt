package app.msgr.android.attachments

import android.media.MediaDataSource
import android.media.MediaPlayer
import app.msgr.android.log.MsgrLogger
import java.io.IOException

/**
 * Plays one voice note (MSGR-5.4-ANDROID) from bytes already decrypted into memory (EncryptedAttachmentStore), through
 * a MediaDataSource — so the audio is never written back to disk in plaintext. Play/pause and the 1x / 1.5x / 2x speed
 * of VoiceSpeed. One note at a time: [play] of another stops the current one. Main-thread use only.
 */
class VoicePlayer {
    private var player: MediaPlayer? = null
    private var speed = 1f

    /** The message whose note is loaded (playing or paused), or null. */
    var current: String? = null
        private set

    /** True while a note is audibly playing. */
    val isPlaying: Boolean get() = player?.isPlaying == true

    /** Plays [audio] (message [messageId]) from the start at [speed]; [onDone] runs when it ends or fails. */
    fun play(
        messageId: String,
        audio: ByteArray,
        speed: Float,
        onDone: () -> Unit,
    ) {
        release()
        this.speed = speed
        val next = MediaPlayer()
        try {
            next.setDataSource(BytesDataSource(audio))
            next.setOnCompletionListener {
                release()
                onDone()
            }
            next.prepare()
            next.playbackParams = next.playbackParams.setSpeed(speed)
            next.start()
            player = next
            current = messageId
        } catch (e: IOException) {
            MsgrLogger.error(TAG, "voice_play_failed", e)
            next.release()
            onDone()
        } catch (e: IllegalStateException) {
            MsgrLogger.error(TAG, "voice_play_failed", e)
            next.release()
            onDone()
        }
    }

    /** Pauses the loaded note, keeping its position. */
    fun pause() {
        player?.takeIf { it.isPlaying }?.pause()
    }

    /** Resumes a paused note at the current speed. */
    fun resume() {
        val loaded = player ?: return
        loaded.playbackParams = loaded.playbackParams.setSpeed(speed)
        if (!loaded.isPlaying) loaded.start()
    }

    /** Sets the speed; applied at once when playing (setting it while paused would start playback). */
    fun setSpeed(value: Float) {
        speed = value
        player?.takeIf { it.isPlaying }?.let { it.playbackParams = it.playbackParams.setSpeed(value) }
    }

    /** Stops and frees the player. */
    fun release() {
        player?.release()
        player = null
        current = null
    }

    /** A voice note's decrypted bytes, served to MediaPlayer from memory. */
    private class BytesDataSource(
        private val bytes: ByteArray,
    ) : MediaDataSource() {
        override fun readAt(
            position: Long,
            buffer: ByteArray,
            offset: Int,
            size: Int,
        ): Int {
            if (position >= bytes.size) return END
            val count = minOf(size.toLong(), bytes.size - position).toInt()
            System.arraycopy(bytes, position.toInt(), buffer, offset, count)
            return count
        }

        override fun getSize(): Long = bytes.size.toLong()

        override fun close() = Unit
    }

    private companion object {
        const val TAG = "msgr.voice"
        const val END = -1
    }
}
