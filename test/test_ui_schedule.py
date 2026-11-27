"""MSGR-17.3-ANDROID + MSGR-17.10-ANDROID: pins the locally observable half of the CI schedule.

Two nightly entries run on the default branch: android-release.yml (job `regression`) and
ui-regression-nightly.yml (job `full`). Both reuse claude-quality-gate.yml. Since MSGR-17.10 they pass the
workflow_call input `skip-ui: true`, so the gate's `instrumented` job (emulator + connectedDebugAndroidTest +
the producer receipt `ui-regression-receipt-<run_attempt>`) is skipped on every nightly event, while `checks`
(`./gradlew build check`, the JVM unit suites) always runs and `build` fails the run when it is red.

Why an input and not `github.event_name`: inside a called workflow `github.event_name` is the CALLER's event
(`schedule` or `workflow_dispatch`), so it cannot tell a nightly entry's manual dispatch from a dispatch of the
gate itself. On the gate's own push/pull_request/workflow_dispatch events `inputs.skip-ui` is unset, so the
instrumented job still runs (focused on PRs, the WHOLE suite otherwise) and uploads its receipt.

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


UI_TOKENS = re.compile(r"AndroidTest|android-emulator-runner|emulator|Api35|ManagedDevice")
SKIP_IF = "    if: ${{ !inputs.skip-ui }}"
BUILD_ASSERTS = (
    'skip=os.environ.get("SKIP_UI")=="true"',
    'r["checks"]["result"]=="success"',
    'r["instrumented"]["result"]==("skipped" if skip else "success")',
)


def job_names(text):
    return [line.strip().rstrip(":") for line in top_level_block(text, "jobs")
            if re.match(r"^  [A-Za-z_][\w-]*:\s*$", line)]


def workflow_call_block(text):
    """Lines under `on.workflow_call`, up to the next trigger key."""
    out, inside = [], False
    for line in top_level_block(text, "on"):
        if re.match(r"^  [A-Za-z_][\w-]*:", line):
            inside = line.strip().startswith("workflow_call:")
            continue
        if inside:
            out.append(line)
    return out


def passes_skip_ui(text, job):
    """True when `jobs.<job>` reuses the gate with `with: skip-ui: true`."""
    lines = job_block(text, job)
    for i, line in enumerate(lines):
        if line == "    with:":
            following = []
            for nxt in lines[i + 1:]:
                if not nxt.startswith("      "):
                    break
                following.append(nxt.strip())
            return reuses_gate(text, job) and "skip-ui: true" in following
    return False


def nightly_ui_problems(gate_text, release_text, nightly_text):
    """Why a nightly event could run a UI/instrumented test, or pass with red unit tests ([] when neither)."""
    problems = []
    call = "\n".join(workflow_call_block(gate_text))
    if "skip-ui:" not in call or "type: boolean" not in call or "default: false" not in call:
        problems.append("gate workflow_call does not declare boolean input skip-ui defaulting to false")
    if SKIP_IF not in job_block(gate_text, "instrumented"):
        problems.append("instrumented is not gated by if: ${{ !inputs.skip-ui }}")
    for job in job_names(gate_text):
        if job != "instrumented" and UI_TOKENS.search("\n".join(job_block(gate_text, job))):
            problems.append(f"gate job {job} can run a UI/instrumented test")
    checks = job_block(gate_text, "checks")
    if any(re.match(r"^    if:", line) for line in checks):
        problems.append("checks is gated by an if: (the unit-test job must always run)")
    if not any(line.strip() == "run: ./gradlew build check" for line in checks):
        problems.append("checks does not run ./gradlew build check")
    build = "\n".join(job_block(gate_text, "build"))
    if "needs: [checks, instrumented]" not in build:
        problems.append("build does not aggregate checks and instrumented")
    if "SKIP_UI: ${{ inputs.skip-ui }}" not in build:
        problems.append("build does not read inputs.skip-ui as SKIP_UI")
    if not all(part in build for part in BUILD_ASSERTS) or 'all(v["result"] == "success"' in build:
        problems.append("build does not require checks success and instrumented skipped exactly under skip-ui")
    for name, text, job in (("android-release.yml", release_text, "regression"),
                            ("ui-regression-nightly.yml", nightly_text, "full")):
        if not passes_skip_ui(text, job):
            problems.append(f"{name} {job} does not call the gate with skip-ui: true")
        if UI_TOKENS.search(text):
            problems.append(f"{name} names a UI/instrumented test, emulator or managed device")
    return problems


class CommittedWorkflowsTest(unittest.TestCase):
    def read(self, name):
        return (WORKFLOWS / name).read_text(encoding="utf-8")

    def test_android_release_is_scheduled_and_reuses_the_gate(self):
        text = self.read("android-release.yml")
        self.assertEqual(schedule_problems(text), [])
        self.assertTrue(reuses_gate(text, "regression"), "android-release.yml regression does not reuse the gate")

    def test_nightly_canary_is_scheduled_and_runs_the_unit_gate_without_ui(self):
        text = self.read("ui-regression-nightly.yml")
        self.assertEqual(schedule_problems(text), [])
        self.assertTrue(reuses_gate(text, "full"), "ui-regression-nightly.yml full does not reuse the gate")

    def test_the_gate_runs_the_full_suite_and_uploads_the_receipt(self):
        self.assertEqual(full_suite_problems(self.read("claude-quality-gate.yml")), [])

    def test_nightlies_run_no_ui_suite_and_fail_on_unit_tests(self):
        problems = nightly_ui_problems(
            self.read("claude-quality-gate.yml"), self.read("android-release.yml"),
            self.read("ui-regression-nightly.yml"))
        self.assertEqual(problems, [])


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


class NightlyCheckerRefusesBrokenConfigTest(unittest.TestCase):
    """Bad fixtures built from the committed workflows: each mutation names its own problem (MSGR-17.10)."""

    def setUp(self):
        self.gate = (WORKFLOWS / "claude-quality-gate.yml").read_text(encoding="utf-8")
        self.release = (WORKFLOWS / "android-release.yml").read_text(encoding="utf-8")
        self.nightly = (WORKFLOWS / "ui-regression-nightly.yml").read_text(encoding="utf-8")

    def problems(self, gate=None, release=None, nightly=None):
        return nightly_ui_problems(gate or self.gate, release or self.release, nightly or self.nightly)

    def mutate(self, text, old, new):
        self.assertIn(old, text)
        return text.replace(old, new)

    def test_an_ungated_instrumented_job_is_red(self):
        gate = self.mutate(self.gate, SKIP_IF + "\n", "")
        self.assertIn("instrumented is not gated by if: ${{ !inputs.skip-ui }}", self.problems(gate=gate))

    def test_an_undeclared_or_true_by_default_input_is_red(self):
        expected = "gate workflow_call does not declare boolean input skip-ui defaulting to false"
        flipped = self.mutate(self.gate, "default: false", "default: true")
        self.assertIn(expected, self.problems(gate=flipped))
        declared = "\n".join(["  workflow_call:"] + workflow_call_block(self.gate))
        bare = self.mutate(self.gate, declared, "  workflow_call: {}")
        self.assertIn(expected, self.problems(gate=bare))

    def test_a_caller_without_skip_ui_is_red(self):
        release = self.mutate(self.release, "    with:\n      skip-ui: true\n", "")
        self.assertIn("android-release.yml regression does not call the gate with skip-ui: true",
                      self.problems(release=release))
        nightly = self.mutate(self.nightly, "skip-ui: true", "skip-ui: false")
        self.assertIn("ui-regression-nightly.yml full does not call the gate with skip-ui: true",
                      self.problems(nightly=nightly))

    def test_a_build_that_ignores_skip_ui_is_red(self):
        no_env = self.mutate(self.gate, "          SKIP_UI: ${{ inputs.skip-ui }}\n", "")
        self.assertIn("build does not read inputs.skip-ui as SKIP_UI", self.problems(gate=no_env))
        build_run = next(line for line in job_block(self.gate, "build") if "python3 -c" in line)
        old = (build_run.split("run: ", 1)[0] + "run: python3 -c 'import json,os; "
               "r=json.loads(os.environ[\"RESULTS\"]); "
               "assert r and all(v[\"result\"] == \"success\" for v in r.values()), r'")
        restored = self.mutate(self.gate, build_run, old)
        self.assertIn("build does not require checks success and instrumented skipped exactly under skip-ui",
                      self.problems(gate=restored))

    def test_a_ui_step_outside_the_gated_job_is_red(self):
        checks = self.mutate(self.gate, "        run: ./gradlew build check\n",
                             "        run: ./gradlew build check connectedDebugAndroidTest\n")
        self.assertIn("gate job checks can run a UI/instrumented test", self.problems(gate=checks))
        nightly = (self.nightly + "  ui:\n    runs-on: ubuntu-latest\n    steps:\n"
                   "      - uses: reactivecircus/android-emulator-runner@v2\n")
        self.assertIn("ui-regression-nightly.yml names a UI/instrumented test, emulator or managed device",
                      self.problems(nightly=nightly))

    def test_a_gated_or_missing_unit_job_is_red(self):
        gated = self.mutate(self.gate, "  checks:\n", "  checks:\n    if: ${{ !inputs.skip-ui }}\n")
        self.assertIn("checks is gated by an if: (the unit-test job must always run)", self.problems(gate=gated))
        no_unit = self.mutate(self.gate, "        run: ./gradlew build check\n",
                              "        run: ./gradlew assemble\n")
        self.assertIn("checks does not run ./gradlew build check", self.problems(gate=no_unit))


if __name__ == "__main__":
    unittest.main()
