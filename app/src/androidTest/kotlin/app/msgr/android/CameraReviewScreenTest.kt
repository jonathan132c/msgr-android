package app.msgr.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraReviewScreen
import app.msgr.android.ui.camera.CameraSendState
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.camera.ReviewPhoto
import app.msgr.android.ui.theme.MsgrTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-11.221-ANDROID: the review placeholder's three photo states are three distinct screens. While the capture is
 * still decrypting (Loading) an announced progress indicator shows instead of a blank black screen; a capture that
 * could not be opened (Failed) shows its message and never the indicator; a decoded photo (Shown) shows only the image.
 */
@RunWith(AndroidJUnit4::class)
class CameraReviewScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun eachPhotoStateShowsItsOwnNodeAndOnlyThat() {
        var photo by mutableStateOf<ReviewPhoto>(ReviewPhoto.Loading)
        val state = CameraSendState()
        compose.setContent {
            MsgrTheme { CameraReviewScreen(photo, targets = emptyList(), state = state, onRetake = {}, onSend = { _, _ -> }) }
        }

        compose.onNode(hasTestTag(CameraTags.REVIEW_LOADING) and described("Opening your photo…")).assertExists()
        compose.onNode(hasTestTag(CameraTags.REVIEW_FAILED)).assertDoesNotExist()
        compose.onNode(hasTestTag(CameraTags.REVIEW_IMAGE)).assertDoesNotExist()

        compose.runOnIdle { photo = ReviewPhoto.Failed }
        compose.onNode(hasTestTag(CameraTags.REVIEW_FAILED)).assertExists()
        compose.onNode(hasTestTag(CameraTags.REVIEW_LOADING)).assertDoesNotExist()
        compose.onNode(hasTestTag(CameraTags.REVIEW_IMAGE)).assertDoesNotExist()

        compose.runOnIdle { photo = ReviewPhoto.Shown(ImageBitmap(IMAGE_EDGE, IMAGE_EDGE)) }
        compose.onNode(hasTestTag(CameraTags.REVIEW_IMAGE)).assertExists()
        compose.onNode(hasTestTag(CameraTags.REVIEW_LOADING)).assertDoesNotExist()
        compose.onNode(hasTestTag(CameraTags.REVIEW_FAILED)).assertDoesNotExist()
    }

    private companion object {
        const val IMAGE_EDGE = 4
    }
}
