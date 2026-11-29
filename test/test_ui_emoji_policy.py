import importlib
import json
import runpy
import sys
import unittest
from contextlib import redirect_stdout
from copy import deepcopy
from io import StringIO
from pathlib import Path
from unittest.mock import patch


ROOT = Path(__file__).resolve().parents[1]
CI = ROOT / "scripts" / "ci"


class EmojiPolicyTest(unittest.TestCase):
    def test_each_emoji_mapping_adds_the_bubble_test_to_focused_launch(self):
        main = runpy.run_path(str(CI / "ui-tests.py"))["main"]
        policy = json.loads((CI / "ui-policy.json").read_text())
        defaults = set(policy["smoke"] + policy["always"])
        bubble_test = "app.msgr.android.ConversationEmojiBubbleTest"
        emoji_paths = (
            "app/src/main/kotlin/app/msgr/android/ui/theme/EmojiBubbleDimens.kt",
            "app/src/test/kotlin/app/msgr/android/ui/conversation/LargeEmojiTextTest.kt",
        )
        unmapped_policy = deepcopy(policy)
        for feature in unmapped_policy["features"]:
            feature["paths"] = [path for path in feature["paths"] if path not in emoji_paths]

        for path in emoji_paths:
            with self.subTest(path=path, mapped=False):
                plan = self.check_launch(main, unmapped_policy, path, defaults)
                self.assertTrue(plan["fullSuitePending"])
                self.assertIn({"reason": "unmapped-or-shared", "path": path}, plan["coverageGaps"])
            with self.subTest(path=path, mapped=True):
                plan = self.check_launch(main, policy, path, defaults | {bubble_test})
                self.assertNotIn(path, [gap["path"] for gap in plan["coverageGaps"]])

    def check_launch(self, main, policy, path, expected_classes):
        command = ["./gradlew", "mediumPhoneApi35DebugAndroidTest", "--console=plain"]
        expected_filter = "-Pandroid.testInstrumentationRunnerArguments.class=" + ",".join(sorted(expected_classes))
        argv = [str(CI / "ui-tests.py"), "--mode", "focused", "--", *command]
        receipts = []
        with (
            patch.object(sys, "argv", argv),
            patch.object(sys, "path", [str(CI), *sys.path]),
            patch.object(Path, "cwd", return_value=ROOT),
            patch.object(json, "loads", return_value=policy),
            patch.dict(
                main.__globals__,
                changes=lambda root, base: ([("M", path)], "base"),
                git=lambda root, *args: "head",
                atomic=lambda path, plan: receipts.append(plan.copy()),
            ),
            redirect_stdout(StringIO()),
        ):
            launcher = importlib.import_module("native_fail_fast")
            # Run the real runner and native launcher up to the device process boundary.
            with patch.object(launcher, "ProcessScope") as scope:
                launch = scope.return_value.launch
                launch.side_effect = OSError("test intercepted Gradle launch")
                with self.assertRaisesRegex(OSError, "test intercepted Gradle launch"):
                    main()

        launch.assert_called_once()
        self.assertEqual(command + [expected_filter], launch.call_args.args[0])
        self.assertEqual("focused", receipts[-1]["mode"])
        return receipts[-1]
