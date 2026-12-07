package app.msgr.android

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraTags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-11.222-ANDROID: a full-screen QR sheet covers the viewfinder, so the camera (and its ImageAnalysis stream) is
 * unbound while it shows — measured on the fake session's own bind/unbind record, not on what is drawn — and closing
 * it binds the same lens again at the zoom the user had picked, with no notice raised.
 */
@RunWith(AndroidJUnit4::class)
class CameraQrSheetBindTest {
    private val camera = FakeCameraRule()
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(camera)
            .around(CameraQrLookupsRule())
            .around(compose)

    @Test
    fun aQrSheetUnbindsTheCameraAndClosingItBindsTheSameLensAtTheSameZoom() {
        val session = camera.session
        compose.openCameraFromChatList()
        compose.awaitNode(described("Zoom 2×"))
        compose.onNode(described("Zoom 2×")).performClick()
        compose.waitUntil(WAIT_MS) { session.zooms.lastOrNull() == 2f }
        val lens = session.binds.last()
        val bindsBefore = session.binds.size
        assertTrue("bound on the viewfinder", session.bound)
        assertEquals("unbinds on the viewfinder", 0, session.unbinds.size)

        session.showQr(QrFixtures.groupInvite)
        compose.awaitNode(qrChip("Join group"))
        compose.onNode(qrChip("Join group")).performClick()
        compose.awaitNode(hasTestTag(CameraTags.QR_GROUP_NAME))

        compose.waitUntil(WAIT_MS) { !session.bound }
        assertEquals("unbinds under the sheet", 1, session.unbinds.size)
        assertEquals("binds under the sheet", bindsBefore, session.binds.size)

        compose.onNode(hasTestTag(CameraTags.QR_BACK)).performClick()
        compose.awaitNode(hasTestTag(CameraTags.SCREEN))

        compose.waitUntil(WAIT_MS) { session.bound }
        assertEquals("binds after the sheet closed", bindsBefore + 1, session.binds.size)
        assertEquals("lens after the sheet closed", lens, session.binds.last())
        assertEquals("zoom after the sheet closed", 2f, session.zooms.last())
        compose.onNode(hasTestTag(CameraTags.UNAVAILABLE)).assertDoesNotExist()
        compose.onNode(hasTestTag(CameraTags.CAPTURE_FAILED)).assertDoesNotExist()
    }

    private companion object {
        const val WAIT_MS = 5_000L
    }
}
