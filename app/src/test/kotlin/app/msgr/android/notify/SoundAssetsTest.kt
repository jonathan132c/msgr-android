package app.msgr.android.notify

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.security.MessageDigest

/**
 * MSGR-20.1-ANDROID AC5: the three committed tones are byte for byte the Mixkit files the ticket names (copied, never
 * re-encoded; origin in docs/third-party.md). res/raw is not on the unit-test classpath, so the bytes are read from the
 * source tree: Gradle runs :app's unit tests with the module directory as the working directory.
 */
class SoundAssetsTest {
    private fun sha256(name: String): String {
        val file = File(RAW_DIR, name)
        assertTrue(file.isFile, "missing ${file.absolutePath}")
        return MessageDigest
            .getInstance("SHA-256")
            .digest(file.readBytes())
            .joinToString("") { "%02x".format(it) }
    }

    @Test
    fun `the three committed raw files match the ticket's sha256 sums`() {
        val actual = EXPECTED.keys.associateWith(::sha256)

        assertEquals(EXPECTED, actual, "sha256 of src/main/res/raw")
    }

    private companion object {
        const val RAW_DIR = "src/main/res/raw"

        val EXPECTED =
            mapOf(
                "notification.wav" to "7323c6ced9605a9b8a406cd088550d06d1a39dc8d37c9abfe52b536482468ad5",
                "message_incoming.mp3" to "a5bff45cc4ce9af02afc9a0eb3c9b70fa1b5c31b8f686d5483fb43ffb9440f91",
                "message_outgoing.wav" to "551c9e9a322d29efb24582b7465d8c5605338bd263d5c84eb93c148cf0648d48",
            )
    }
}
