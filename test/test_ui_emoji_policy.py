import json
import runpy
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
CI = ROOT / "scripts" / "ci"


class EmojiPolicyTest(unittest.TestCase):
    def test_each_emoji_file_selects_the_bubble_test(self):
        select = runpy.run_path(str(CI / "ui-tests.py"))["select"]
        policy = json.loads((CI / "ui-policy.json").read_text())
        expected = set(policy["smoke"] + policy["always"]) | {"app.msgr.android.ConversationEmojiBubbleTest"}
        for path in (
            "app/src/main/kotlin/app/msgr/android/ui/theme/EmojiBubbleDimens.kt",
            "app/src/test/kotlin/app/msgr/android/ui/conversation/LargeEmojiTextTest.kt",
        ):
            with self.subTest(path=path):
                plan = select(ROOT, policy, [("M", path)], "focused")
                self.assertNotIn(path, [gap["path"] for gap in plan["coverageGaps"]])
                self.assertEqual(expected, set(plan["selected"]))
