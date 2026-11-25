"""MSGR-17.3/17.10-ANDROID: pins the locally observable half of the nightly schedule and its UI-free gate.

Two scheduled nightlies reach the default branch: android-release.yml (job `regression`) and
ui-regression-nightly.yml (job `nightly`). Both reuse claude-quality-gate.yml through workflow_call, which inherits
the CALLER's github.event_name (`schedule` or `workflow_dispatch`). Since MSGR-17.10 the gate's `instrumented` job
runs only for `pull_request` (focused selection) and `push` (full suite + producer receipt
`ui-regression-receipt-<run_attempt>`), so a nightly runs no emulator or managed-device test. Its test gate is the
`checks` job (`./gradlew build check`: the :core and :app JVM unit suites), and the `build` aggregate requires
`checks` to succeed and `instrumented` to be exactly `skipped` on a nightly (exactly `success` on PR/push), so a
nightly where UI ran, even green, fails loudly.

This test reads the committed workflow files only, and executes the aggregate's own assertion against simulated job
results. Whether GitHub has the workflows enabled (`state: active`) is a repository setting, read back with `gh api`
in docs/manual-tests.md; no file can prove it, and only an executed nightly run shows its job list and logs.

Pure stdlib (no YAML parser), so it runs anywhere python3 does: `python3 -m unittest discover -s test -p 'test_ui_*.py'`.
`./gradlew check` runs exactly that through the root `uiScheduleCheck` task, so every gate run executes it.
"""

import json
import os
import re
import subprocess
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
WORKFLOWS = ROOT / ".github" / "workflows"
GATE = "./.github/workflows/claude-quality-gate.yml"
CRON = re.compile(r"^\s+-\s+cron:\s+'([^']+)'")
UI_EVENTS = "github.event_name == 'pull_request' || github.event_name == 'push'"
UI_GUARD = "    if: ${{ " + UI_EVENTS + " }}"
UI_EXPECTED = "UI_EXPECTED: ${{ (" + UI_EVENTS + ") && 'true' || 'false' }}"
AGGREGATE_RUN = "run: python3 -c '"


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


def aggregate_script(build_lines):
    """The python3 -c program of the `build` aggregate's run line (None when there is none)."""
    for line in build_lines:
        stripped = line.strip()
        if stripped.startswith(AGGREGATE_RUN) and stripped.endswith("'"):
            return stripped[len(AGGREGATE_RUN):-1]
    return None


def aggregate_passes(script, ui_expected, checks, instrumented):
    """Run the aggregate's own program with toJSON(needs)-shaped results; True when it exits 0."""
    results = {"checks": {"result": checks, "outputs": {}}, "instrumented": {"result": instrumented, "outputs": {}}}
    env = dict(os.environ, RESULTS=json.dumps(results), UI_EXPECTED=ui_expected)
    done = subprocess.run([sys.executable, "-c", script], env=env, capture_output=True, text=True, timeout=30,
                          check=False)
    return done.returncode == 0


# (UI_EXPECTED, checks, instrumented) -> must the aggregate pass?
AGGREGATE_CASES = (
    (("false", "success", "skipped"), True),    # nightly: unit gate green, no UI
    (("true", "success", "success"), True),     # PR/push: unit gate and UI green
    (("false", "success", "success"), False),   # nightly that ran UI (even green) fails loudly
    (("false", "success", "failure"), False),
    (("true", "success", "skipped"), False),    # PR/push whose UI was skipped fails loudly
    (("true", "success", "failure"), False),
    (("false", "failure", "skipped"), False),   # failing unit tests fail the nightly
    (("false", "cancelled", "skipped"), False),
    (("false", "skipped", "skipped"), False),
    (("true", "failure", "success"), False),
)


def aggregate_problems(text):
    """Why the `build` aggregate would not gate on the unit suite with UI exactly skipped on nightlies ([] if it does)."""
    build = job_block(text, "build")
    joined = "\n".join(build)
    problems = []
    if "needs: [checks, instrumented]" not in joined:
        problems.append("build does not aggregate checks and instrumented")
    if "if: always()" not in joined:
        problems.append("build does not run when a needed job is skipped or failed")
    if UI_EXPECTED not in joined:
        problems.append("build does not derive UI_EXPECTED from the instrumented job's event guard")
    script = aggregate_script(build)
    if script is None:
        problems.append("build has no python3 -c aggregate assertion")
        return problems
    for (ui, checks, instrumented), should_pass in AGGREGATE_CASES:
        if aggregate_passes(script, ui, checks, instrumented) != should_pass:
            verdict = "refuses" if should_pass else "accepts"
            problems.append(f"build {verdict} UI_EXPECTED={ui} checks={checks} instrumented={instrumented}")
    return problems


def nightly_gate_problems(text):
    """Why claude-quality-gate.yml would run UI on a nightly, or lose the PR/push UI path ([] when it does neither)."""
    problems = []
    instrumented_lines = job_block(text, "instrumented")
    instrumented = "\n".join(instrumented_lines)
    if UI_GUARD not in instrumented_lines:
        problems.append("instrumented is not guarded to pull_request/push (a nightly would run UI tests)")
    if "UI_TEST_MODE: ${{ github.event_name == 'pull_request' && 'focused' || 'full' }}" not in instrumented:
        problems.append("instrumented does not select focused on PRs and the full suite on push")
    if "scripts/ci/ui-tests.py --mode \"$UI_TEST_MODE\" --receipt build/ui-selection.json" not in instrumented:
        problems.append("instrumented does not run ui-tests.py with the receipt")
    if "connectedDebugAndroidTest" not in instrumented:
        problems.append("instrumented does not run connectedDebugAndroidTest")
    if "name: ui-regression-receipt-${{ github.run_attempt }}" not in instrumented \
            or "path: build/ui-selection.json" not in instrumented:
        problems.append("instrumented does not upload the producer receipt")
    checks_lines = job_block(text, "checks")
    checks = "\n".join(checks_lines)
    if "run: ./gradlew build check" not in checks:
        problems.append("checks does not run the unit gate ./gradlew build check")
    if any(re.match(r"^    if:", line) for line in checks_lines):
        problems.append("checks is conditional (the unit gate must run on every event)")
    if "AndroidTest" in checks or "android-emulator-runner" in checks:
        problems.append("checks runs an instrumented/emulator test")
    return problems + aggregate_problems(text)


class CommittedWorkflowsTest(unittest.TestCase):
    def read(self, name):
        return (WORKFLOWS / name).read_text(encoding="utf-8")

    def test_android_release_is_scheduled_and_runs_the_gate(self):
        text = self.read("android-release.yml")
        self.assertEqual(schedule_problems(text), [])
        self.assertTrue(reuses_gate(text, "regression"), "android-release.yml regression does not reuse the gate")

    def test_nightly_is_scheduled_and_runs_the_gate(self):
        text = self.read("ui-regression-nightly.yml")
        self.assertEqual(schedule_problems(text), [])
        self.assertTrue(reuses_gate(text, "nightly"), "ui-regression-nightly.yml nightly does not reuse the gate")

    def test_the_gate_runs_no_ui_on_nightlies_and_keeps_it_on_pr_and_push(self):
        self.assertEqual(nightly_gate_problems(self.read("claude-quality-gate.yml")), [])


class CheckerRefusesBrokenConfigTest(unittest.TestCase):
    """Bad fixtures: each checker goes red on the configuration it exists to catch."""

    GOOD = (
        "name: x\n"
        "on:\n"
        "  schedule:\n"
        "    - cron: '17 7 * * *'\n"
        "  workflow_dispatch: {}\n"
        "jobs:\n"
        "  nightly:\n"
        f"    uses: {GATE}\n"
    )

    @staticmethod
    def gate():
        return (WORKFLOWS / "claude-quality-gate.yml").read_text(encoding="utf-8")

    @staticmethod
    def with_aggregate(gate, script):
        lines = gate.splitlines(keepends=True)
        out = [f"        {AGGREGATE_RUN}{script}'\n" if line.strip().startswith(AGGREGATE_RUN) else line
               for line in lines]
        return "".join(out)

    def test_good_fixture_passes(self):
        self.assertEqual(schedule_problems(self.GOOD), [])
        self.assertTrue(reuses_gate(self.GOOD, "nightly"))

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
        self.assertFalse(reuses_gate(self.GOOD.replace(GATE, "./.github/workflows/other.yml"), "nightly"))
        self.assertFalse(reuses_gate(self.GOOD, "regression"))

    def test_an_unguarded_instrumented_job_is_red(self):
        unguarded = self.gate().replace(UI_GUARD + "\n", "")
        self.assertIn("instrumented is not guarded to pull_request/push (a nightly would run UI tests)",
                      nightly_gate_problems(unguarded))
        widened = self.gate().replace(UI_GUARD, "    if: ${{ always() }}")
        self.assertIn("instrumented is not guarded to pull_request/push (a nightly would run UI tests)",
                      nightly_gate_problems(widened))

    def test_a_lost_pr_or_push_ui_path_is_red(self):
        focused = self.gate().replace("&& 'focused' || 'full' }}", "&& 'focused' || 'focused' }}")
        self.assertIn("instrumented does not select focused on PRs and the full suite on push",
                      nightly_gate_problems(focused))
        unreceipted = self.gate().replace("name: ui-regression-receipt-${{ github.run_attempt }}", "name: receipt")
        self.assertIn("instrumented does not upload the producer receipt", nightly_gate_problems(unreceipted))

    def test_ui_in_the_checks_job_is_red(self):
        planted = self.gate().replace("run: ./gradlew build check",
                                      "run: ./gradlew build check connectedDebugAndroidTest")
        self.assertIn("checks runs an instrumented/emulator test", nightly_gate_problems(planted))
        softened = self.gate().replace("run: ./gradlew build check", "run: ./gradlew assemble")
        self.assertIn("checks does not run the unit gate ./gradlew build check", nightly_gate_problems(softened))

    def test_the_pre_17_10_all_success_aggregate_is_red(self):
        old = ("import json,os; r=json.loads(os.environ[\"RESULTS\"]); "
               "assert r and all(v[\"result\"] == \"success\" for v in r.values()), r")
        problems = aggregate_problems(self.with_aggregate(self.gate(), old))
        self.assertIn("build refuses UI_EXPECTED=false checks=success instrumented=skipped", problems)

    def test_an_aggregate_tolerating_ui_on_a_nightly_is_red(self):
        lenient = ("import json,os; r={k:v[\"result\"] for k,v in json.loads(os.environ[\"RESULTS\"]).items()}; "
                   "assert r[\"checks\"]==\"success\" and r[\"instrumented\"] in (\"success\",\"skipped\"), r")
        problems = aggregate_problems(self.with_aggregate(self.gate(), lenient))
        self.assertIn("build accepts UI_EXPECTED=false checks=success instrumented=success", problems)
        self.assertIn("build accepts UI_EXPECTED=true checks=success instrumented=skipped", problems)

    def test_an_aggregate_ignoring_the_unit_gate_is_red(self):
        no_checks = ("import json,os; r={k:v[\"result\"] for k,v in json.loads(os.environ[\"RESULTS\"]).items()}; "
                     "ui=os.environ[\"UI_EXPECTED\"]==\"true\"; "
                     "assert r[\"instrumented\"]==(\"success\" if ui else \"skipped\"), r")
        problems = aggregate_problems(self.with_aggregate(self.gate(), no_checks))
        self.assertIn("build accepts UI_EXPECTED=false checks=failure instrumented=skipped", problems)
        dropped = self.gate().replace("needs: [checks, instrumented]", "needs: [instrumented]")
        self.assertIn("build does not aggregate checks and instrumented", aggregate_problems(dropped))


if __name__ == "__main__":
    unittest.main()
