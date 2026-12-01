package app.msgr.android.ui.conversation

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** MSGR-28.3-ANDROID: which provider types a shared photo may have to open the preview sheet. */
class SharedImageTypeTest {
    @Test
    fun `image types of any case open the preview sheet`() {
        listOf("image/jpeg", "image/png", "IMAGE/HEIC", "image/gif").forEach { type ->
            assertEquals(true, isSharedImage(type), "isSharedImage($type)")
        }
    }

    @Test
    fun `an unknown, video or file type is refused`() {
        listOf(null, "", "video/mp4", "application/pdf", "text/plain", "imagex/png").forEach { type ->
            assertEquals(false, isSharedImage(type), "isSharedImage($type)")
        }
    }
}
