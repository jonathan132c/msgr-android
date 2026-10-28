"""MSGR-17.3-ANDROID: pins the locally observable half of the full-suite schedule.

The nightly full UI suite reaches the default branch two ways: android-release.yml (job `regression`) and
ui-regression-nightly.yml (job `full`). Both reuse claude-quality-gate.yml, whose `instrumented` job runs the
WHOLE instrumented suite on CI's 320dp emulator for every non-PR event and uploads the producer receipt
`ui-regression-receipt-<run_attempt>` (build/ui-selection.json, which names the commit in `.head`).

This test reads the committed workflow files only. Whether GitHub has the workflows enabled (`state: active`)
is a repository setting, read back with `gh api` in docs/manual-tests.md (MSGR-17.3-ANDROID, AC2) and
docs/evidence/msgr-17-3-android-nightly-config.json; no file can prove it.

Pure stdlib (no YAML parser), so it runs anywhere python3 does: `python3 -m unittest discover -s test -p 'test_ui_*.py'`.
`./gradlew check` runs exactly that through the root `uiScheduleCheck` task, so every gate run executes it.
"""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
WORKFLOWS = ROOT / ".github" / "workflows"
GATE = "./.github/workflows/claude-quality-gate.yml"
CRON = re.compile(r"^\s+-\s+cron:\s+'([^']+)'")


def top_level_block(text, key):
    """Lines of the top-level `key:` mapping, up to the next top-level key."""
    lines = text.splitlines()
    out, inside = [], False
    for line in lines:
        if re.match(r"^[A-Za-z_][\w-]*:", line):
            inside = line.split(":", 1)[0] == key
            continue
        if inside:
            out.append(line)
    return out


def job_block(text, job):
    """Lines of `jobs.<job>`, up to the next two-space-indented job key."""
    out, inside = [], False
    for line in top_level_block(text, "jobs"):
        if re.match(r"^  [A-Za-z_][\w-]*:", line):
            inside = line.strip().rstrip(":") == job
            continue
        if inside:
            out.append(line)
    return out


def schedule_problems(text):
    """Why a workflow would never fire on the default-branch schedule or by dispatch ([] when it does)."""
    triggers = top_level_block(text, "on")
    problems = []
    crons = [m.group(1) for m in (CRON.match(line) for line in triggers) if m]
    if not any(re.match(r"^\s+schedule:\s*$", line) for line in triggers) or not crons:
        problems.append("no schedule cron under on:")
    for cron in crons:
        if len(cron.split()) != 5:
            problems.append(f"cron {cron!r} is not five fields")
    if not any(re.match(r"^\s+workflow_dispatch:", line) for line in triggers):
        problems.append("no workflow_dispatch under on: (no canary can be dispatched)")
    return problems


def reuses_gate(text, job):
    return any(line.strip() == f"uses: {GATE}" for line in job_block(text, job))


def full_suite_problems(text):
    """Why claude-quality-gate.yml would not run the full suite with a producer receipt off PRs ([] when it does)."""
    problems = []
    instrumented = "\n".join(job_block(text, "instrumented"))
    if "UI_TEST_MODE: ${{ github.event_name == 'pull_request' && 'focused' || 'full' }}" not in instrumented:
        problems.append("instrumented does not select the full suite for non-PR events")
    if "scripts/ci/ui-tests.py --mode \"$UI_TEST_MODE\" --receipt build/ui-selection.json" not in instrumented:
        problems.append("instrumented does not run ui-tests.py with the receipt")
    if "connectedDebugAndroidTest" not in instrumented:
        problems.append("instrumented does not run connectedDebugAndroidTest")
    if "name: ui-regression-receipt-${{ github.run_attempt }}" not in instrumented \
            or "path: build/ui-selection.json" not in instrumented:
        problems.append("instrumented does not upload the producer receipt")
    build = "\n".join(job_block(text, "build"))
    if "needs: [checks, instrumented]" not in build:
        problems.append("build does not aggregate checks and instrumented")
    return problems


class CommittedWorkflowsTest(unittest.TestCase):
    def read(self, name):
        return (WORKFLOWS / name).read_text(encoding="utf-8")

    def test_android_release_is_scheduled_and_runs_the_full_gate(self):
        text = self.read("android-release.yml")
        self.assertEqual(schedule_problems(text), [])
        self.assertTrue(reuses_gate(text, "regression"), "android-release.yml regression does not reuse the gate")

    def test_nightly_canary_is_scheduled_and_runs_the_full_gate(self):
        text = self.read("ui-regression-nightly.yml")
        self.assertEqual(schedule_problems(text), [])
        self.assertTrue(reuses_gate(text, "full"), "ui-regression-nightly.yml full does not reuse the gate")

    def test_the_gate_runs_the_full_suite_and_uploads_the_receipt(self):
        self.assertEqual(full_suite_problems(self.read("claude-quality-gate.yml")), [])


class CheckerRefusesBrokenConfigTest(unittest.TestCase):
    """Bad fixtures: each checker goes red on the configuration it exists to catch."""

    GOOD = (
        "name: x\n"
        "on:\n"
        "  schedule:\n"
        "    - cron: '17 7 * * *'\n"
        "  workflow_dispatch: {}\n"
        "jobs:\n"
        "  full:\n"
        f"    uses: {GATE}\n"
    )

    def test_good_fixture_passes(self):
        self.assertEqual(schedule_problems(self.GOOD), [])
        self.assertTrue(reuses_gate(self.GOOD, "full"))

    def test_missing_schedule_is_red(self):
        text = self.GOOD.replace("  schedule:\n    - cron: '17 7 * * *'\n", "")
        self.assertIn("no schedule cron under on:", schedule_problems(text))

    def test_commented_out_cron_is_red(self):
        text = self.GOOD.replace("    - cron:", "    # - cron:")
        self.assertIn("no schedule cron under on:", schedule_problems(text))

    def test_malformed_cron_is_red(self):
        text = self.GOOD.replace("'17 7 * * *'", "'17 7 * *'")
        self.assertIn("cron '17 7 * *' is not five fields", schedule_problems(text))

    def test_missing_dispatch_is_red(self):
        text = self.GOOD.replace("  workflow_dispatch: {}\n", "")
        self.assertIn("no workflow_dispatch under on: (no canary can be dispatched)", schedule_problems(text))

    def test_a_job_that_does_not_reuse_the_gate_is_red(self):
        self.assertFalse(reuses_gate(self.GOOD.replace(GATE, "./.github/workflows/other.yml"), "full"))
        self.assertFalse(reuses_gate(self.GOOD, "regression"))

    def test_a_focused_only_gate_is_red(self):
        gate = (WORKFLOWS / "claude-quality-gate.yml").read_text(encoding="utf-8")
        focused = gate.replace("&& 'focused' || 'full' }}", "&& 'focused' || 'focused' }}")
        self.assertIn("instrumented does not select the full suite for non-PR events", full_suite_problems(focused))
        unreceipted = gate.replace("name: ui-regression-receipt-${{ github.run_attempt }}", "name: receipt")
        self.assertIn("instrumented does not upload the producer receipt", full_suite_problems(unreceipted))


if __name__ == "__main__":
    unittest.main()
