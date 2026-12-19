import json
import runpy
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
CI = ROOT / "scripts" / "ci"


class CameraPolicyTest(unittest.TestCase):
    """The camera send-path rule must never drop the FLAG_SECURE, permission, QR and capture suites.

    For these four files the rule deliberately equals the whole Camera* family (MSGR-11.281-ANDROID, a MSGR-31.11
    review nit asked whether that is too wide; it was declined). Repair rounds 14 and 17 found that every narrowing
    dropped suites that drive these files directly: the review-screen consumers, the picker button, MSGR-31.9's Blur
    send gate, the metadata strip and the CameraSend*FlowTest classes. The pin below turns red by name if a later edit
    narrows the rule again. The reason sits here because scripts/ci/ui-policy.json is JSON, and ui-tests.py's
    inventory() refuses unknown top-level keys, so the policy file can hold no comment. The final selection's
    instrumented run is recorded in docs/evidence/msgr-11-281-android.md.
    """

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
        # CameraReviewScreen.kt holds MSGR-31.9's Blur faces send gate and the metadata strip.
        "app.msgr.android.CameraBlurOverlayTest",
        "app.msgr.android.CameraBlurTextAccessTest",
        "app.msgr.android.CameraSendMetadataTest",
        "app.msgr.android.CameraReviewVideoTest",
        "app.msgr.android.CameraConversationSendingRowTest",
        "app.msgr.android.CameraSendTextFlowTest",
        "app.msgr.android.CameraSendViewOnceFlowTest",
    )
    # Matches only the later ui/camera/** rule, whose selection is the whole Camera* family.
    FAMILY_PROBE = "app/src/main/kotlin/app/msgr/android/ui/camera/PolicyProbe.kt"

    def _select(self, path):
        select = runpy.run_path(str(CI / "ui-tests.py"))["select"]
        policy = json.loads((CI / "ui-policy.json").read_text())
        return select(ROOT, policy, [("M", path)], "focused")

    def test_the_camera_send_path_keeps_its_security_permission_and_qr_suites(self):
        for path in self.PATHS:
            with self.subTest(path=path):
                plan = self._select(path)
                missing = [name for name in self.REQUIRED if name not in plan["selected"]]
                self.assertEqual([], missing, f"{path} selects {plan['selected']}")
                self.assertNotIn(path, [gap["path"] for gap in plan["coverageGaps"]])

    def test_the_camera_send_path_drops_no_class_the_camera_family_selects(self):
        # The rule equals the Camera* family on purpose: every narrowing (repair rounds 14 and 17) dropped suites that
        # drive these four files directly, so a rule that selects less than the family fails here by class name.
        probe = self._select(self.FAMILY_PROBE)["selected"]
        family = [name for name in probe if name.startswith("app.msgr.android.Camera")]
        self.assertIn("app.msgr.android.CameraBlurOverlayTest", family)
        for path in self.PATHS:
            with self.subTest(path=path):
                selected = self._select(path)["selected"]
                self.assertEqual([], [name for name in family if name not in selected])


class StoriesPolicyTest(unittest.TestCase):
    """select() stops at the first matching rule, so the Stories entry rule must keep the composer and badge suites."""

    STORY_COMPOSER = (
        "app.msgr.android.StoryComposeScreenTest",
        "app.msgr.android.SqlStoryListStoreContractTest",
        "app.msgr.android.CameraSendFlowTest",
        "app.msgr.android.CameraStoriesEntryTest",
        "app.msgr.android.CameraNavigationTest",
    )
    STORIES_SCREEN_ONLY = (
        "app.msgr.android.ChatListScreenTest",
        "app.msgr.android.ConversationScreenTest",
        "app.msgr.android.ProfileDaoTest",
        "app.msgr.android.GroupInfoScreenTest",
    )
    WIRING = "app/src/main/kotlin/app/msgr/android/ui/nav/ShellStoriesWiring.kt"
    SCREEN = "app/src/main/kotlin/app/msgr/android/ui/stories/StoriesScreen.kt"

    def _selected(self, path):
        select = runpy.run_path(str(CI / "ui-tests.py"))["select"]
        policy = json.loads((CI / "ui-policy.json").read_text())
        plan = select(ROOT, policy, [("M", path)], "focused")
        self.assertNotIn(path, [gap["path"] for gap in plan["coverageGaps"]])
        return plan["selected"]

    def test_both_stories_files_keep_the_story_composer_suites(self):
        for path in (self.WIRING, self.SCREEN):
            with self.subTest(path=path):
                selected = self._selected(path)
                missing = [name for name in self.STORY_COMPOSER if name not in selected]
                self.assertEqual([], missing, f"{path} selects {selected}")

    def test_the_stories_screen_keeps_the_ui_stories_badge_suites(self):
        selected = self._selected(self.SCREEN)
        missing = [name for name in self.STORIES_SCREEN_ONLY if name not in selected]
        self.assertEqual([], missing, f"{self.SCREEN} selects {selected}")


if __name__ == "__main__":
    unittest.main()
