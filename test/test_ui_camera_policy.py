import json
import runpy
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
CI = ROOT / "scripts" / "ci"


class CameraPolicyTest(unittest.TestCase):
    """The camera send-path rule must never drop the FLAG_SECURE, permission, QR and capture suites."""

    PATHS = (
        "app/src/main/kotlin/app/msgr/android/ui/camera/CameraRoute.kt",
        "app/src/main/kotlin/app/msgr/android/ui/camera/CameraSendState.kt",
        "app/src/main/kotlin/app/msgr/android/ui/camera/CameraReviewScreen.kt",
        "app/src/main/kotlin/app/msgr/android/ui/nav/ShellCameraWiring.kt",
    )
    REQUIRED = (
        "app.msgr.android.CameraFlagSecureTest",
        "app.msgr.android.CameraPermissionTest",
        "app.msgr.android.CameraQrChipTest",
        "app.msgr.android.CameraQrNonMsgrTest",
        "app.msgr.android.CameraQrSheetBindTest",
        "app.msgr.android.CameraQrSheetStatusBarTest",
        "app.msgr.android.CameraQrShutterTest",
        "app.msgr.android.CameraOpenTest",
        "app.msgr.android.CameraCaptureTest",
        "app.msgr.android.CameraCacheTest",
        "app.msgr.android.CameraDiscardTest",
        "app.msgr.android.CameraVideoCaptureTest",
        "app.msgr.android.CameraChatListEntryTest",
        "app.msgr.android.CameraConversationSendFlowTest",
        "app.msgr.android.CameraTextAccessibilityTest",
    )

    def test_the_camera_send_path_keeps_its_security_permission_and_qr_suites(self):
        select = runpy.run_path(str(CI / "ui-tests.py"))["select"]
        policy = json.loads((CI / "ui-policy.json").read_text())
        for path in self.PATHS:
            with self.subTest(path=path):
                plan = select(ROOT, policy, [("M", path)], "focused")
                missing = [name for name in self.REQUIRED if name not in plan["selected"]]
                self.assertEqual([], missing, f"{path} selects {plan['selected']}")
                self.assertNotIn(path, [gap["path"] for gap in plan["coverageGaps"]])


if __name__ == "__main__":
    unittest.main()
