"""MSGR-17.3-ANDROID + MSGR-17.10-ANDROID + the hosted unit-only gate: pins the locally observable half of CI.

Two nightly entries run on the default branch: android-release.yml (job `regression`) and
ui-regression-nightly.yml (job `full`). Both reuse claude-quality-gate.yml. That gate runs the unit work only,
on every event (push, pull_request, dispatch, and the nightly callers): its `checks` job runs every phase of
.claude/gate-plan.json except the `suite: "ui"` one, and it has no UI/instrumented job at all. The UI suite
(`instrumented`) runs only in the local lane gate, when a change touches its `paths`. `build` fails the run when
`checks` is red, so a red unit test fails the nightly and blocks android-release's `bundle`.

The callers still pass `skip-ui: true`; the gate accepts and ignores it (no UI job exists to skip).

This test reads the committed workflow files only. Whether GitHub has the workflows enabled (`state: active`)
is a repository setting, read back with `gh api` in docs/manual-tests.md (MSGR-17.3-ANDROID, AC2) and
docs/evidence/msgr-17-3-android-nightly-config.json; no file can prove it.

Pure stdlib (no YAML parser), so it runs anywhere python3 does: `python3 -m unittest discover -s test -p 'test_ui_*.py'`.
`./gradlew check` runs exactly that through the root `uiScheduleCheck` task, so every gate run executes it.
"""

import json
import re
import shlex
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
WORKFLOWS = ROOT / ".github" / "workflows"
GATE = "./.github/workflows/claude-quality-gate.yml"
CRON = re.compile(r"^\s+-\s+cron:\s+'([^']+)'")
UI_TOKENS = re.compile(r"AndroidTest|android-emulator-runner|emulator|Api35|ManagedDevice")


def read_plan():
    return json.loads((ROOT / ".claude" / "gate-plan.json").read_text(encoding="utf-8"))


def top_level_block(text, key):
    """Lines of the top-level `key:` mapping, up to the next top-level key."""
    out, inside = [], False
    for line in text.splitlines():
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


def job_names(text):
    return [line.strip().rstrip(":") for line in top_level_block(text, "jobs")
            if re.match(r"^  [A-Za-z_][\w-]*:\s*$", line)]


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


def unit_gate_problems(gate_text, release_text, nightly_text, plan):
    """Why CI could run a UI/instrumented test, skip a unit phase, or pass with red unit tests ([] when none)."""
    problems = []
    for job in job_names(gate_text):
        if UI_TOKENS.search("\n".join(job_block(gate_text, job))):
            problems.append(f"gate job {job} can run a UI/instrumented test")
    checks = job_block(gate_text, "checks")
    if any(re.match(r"^    if:", line) for line in checks):
        problems.append("checks is gated by an if: (the unit-test job must always run)")
    runs = {line.strip()[len("run: "):] for line in checks if line.strip().startswith("run: ")}
    for phase in plan["phases"]:
        run = shlex.join(phase["argv"])
        if phase.get("suite") == "ui":
            if any(run in "\n".join(job_block(gate_text, job)) for job in job_names(gate_text)):
                problems.append(f"the gate runs the UI phase {phase['name']}")
        elif phase["kind"] != "setup" and run not in runs:
            problems.append(f"checks does not run the {phase['name']} phase")
    build = "\n".join(job_block(gate_text, "build"))
    if "needs: [checks]" not in build or 'r["checks"]["result"]=="success"' not in build:
        problems.append("build does not require checks success")
    for name, text, job in (("android-release.yml", release_text, "regression"),
                            ("ui-regression-nightly.yml", nightly_text, "full")):
        if not reuses_gate(text, job):
            problems.append(f"{name} {job} does not reuse the gate")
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

    def test_ci_runs_every_unit_phase_and_no_ui_suite(self):
        problems = unit_gate_problems(
            self.read("claude-quality-gate.yml"), self.read("android-release.yml"),
            self.read("ui-regression-nightly.yml"), read_plan())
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


class UnitGateCheckerRefusesBrokenConfigTest(unittest.TestCase):
    """Bad fixtures built from the committed workflows and plan: each mutation names its own problem."""

    def setUp(self):
        self.gate = (WORKFLOWS / "claude-quality-gate.yml").read_text(encoding="utf-8")
        self.release = (WORKFLOWS / "android-release.yml").read_text(encoding="utf-8")
        self.nightly = (WORKFLOWS / "ui-regression-nightly.yml").read_text(encoding="utf-8")

    def problems(self, gate=None, release=None, nightly=None, plan=None):
        return unit_gate_problems(gate or self.gate, release or self.release, nightly or self.nightly,
                                  plan or read_plan())

    def mutate(self, text, old, new):
        self.assertIn(old, text)
        return text.replace(old, new)

    def test_a_ui_job_in_the_gate_is_red(self):
        gate = self.mutate(self.gate, "\n  build:\n",
                           "\n  instrumented:\n    runs-on: ubuntu-latest\n    steps:\n"
                           "      - uses: reactivecircus/android-emulator-runner@v2\n\n  build:\n")
        self.assertIn("gate job instrumented can run a UI/instrumented test", self.problems(gate=gate))

    def test_the_ui_phase_in_checks_is_red(self):
        ui = next(p for p in read_plan()["phases"] if p.get("suite") == "ui")
        gate = self.mutate(self.gate, "      # <<< gantry gate-plan phases\n",
                           f"      - name: {ui['name']}\n        run: {shlex.join(ui['argv'])}\n"
                           "      # <<< gantry gate-plan phases\n")
        self.assertIn(f"the gate runs the UI phase {ui['name']}", self.problems(gate=gate))

    def test_a_missing_unit_phase_is_red(self):
        gate = self.mutate(self.gate, "        run: ./gradlew --console=plain :core:test\n",
                           "        run: ./gradlew --console=plain help\n")
        self.assertIn("checks does not run the core-unit phase", self.problems(gate=gate))

    def test_a_gated_unit_job_is_red(self):
        gated = self.mutate(self.gate, "  checks:\n", "  checks:\n    if: ${{ !inputs.skip-ui }}\n")
        self.assertIn("checks is gated by an if: (the unit-test job must always run)", self.problems(gate=gated))

    def test_a_build_that_does_not_require_checks_is_red(self):
        gate = self.mutate(self.gate, 'assert r["checks"]["result"]=="success", r', "assert r, r")
        self.assertIn("build does not require checks success", self.problems(gate=gate))

    def test_a_nightly_ui_job_or_a_caller_off_the_gate_is_red(self):
        nightly = (self.nightly + "  ui:\n    runs-on: ubuntu-latest\n    steps:\n"
                   "      - uses: reactivecircus/android-emulator-runner@v2\n")
        self.assertIn("ui-regression-nightly.yml names a UI/instrumented test, emulator or managed device",
                      self.problems(nightly=nightly))
        release = self.mutate(self.release, f"uses: {GATE}", "uses: ./.github/workflows/other.yml")
        self.assertIn("android-release.yml regression does not reuse the gate", self.problems(release=release))


if __name__ == "__main__":
    unittest.main()
