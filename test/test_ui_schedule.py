"""MSGR-17.3/17.10-ANDROID: pins the locally observable half of the nightly schedule and its UI-free gate.

Two scheduled workflows reach the default branch: android-release.yml (job `regression`, which gates the signed
tester/Play release) and ui-regression-nightly.yml (job `nightly`). Both reuse claude-quality-gate.yml through
workflow_call, where the `github` context is the CALLER's. Since MSGR-17.10 the gate's `instrumented` job skips only
when github.workflow_ref names ui-regression-nightly.yml, so the nightly runs no emulator or managed-device test,
while PRs (focused selection), pushes (full suite + producer receipt `ui-regression-receipt-<run_attempt>`), a direct
dispatch of the gate and the release's `regression` keep it. The nightly's test gate is the `checks` job
(`./gradlew build check`: the :core and :app JVM unit suites), and the `build` aggregate requires `checks` to succeed
and `instrumented` to be exactly `skipped` on the nightly (exactly `success` everywhere else), so a nightly where UI
ran, even green, or a release whose UI was skipped, fails loudly.

This test reads the committed workflow files only, and executes the aggregate's own assertion against simulated job
results (all cases in one interpreter). Whether GitHub has the workflows enabled (`state: active`) is a repository setting, read back with `gh api`
in docs/manual-tests.md; no file can prove it, and only an executed nightly run shows its job list and logs.

Pure stdlib (no YAML parser), so it runs anywhere python3 does: `python3 -m unittest discover -s test -p 'test_ui_*.py'`.
`./gradlew check` runs exactly that through the root `uiScheduleCheck` task, so every gate run executes it.
"""

import json
import re
import subprocess
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
WORKFLOWS = ROOT / ".github" / "workflows"
GATE = "./.github/workflows/claude-quality-gate.yml"
CRON = re.compile(r"^\s+-\s+cron:\s+'([^']+)'")
NOT_NIGHTLY = "!contains(github.workflow_ref, '/.github/workflows/ui-regression-nightly.yml@')"
UI_GUARD = "    if: ${{ " + NOT_NIGHTLY + " }}"
UI_EXPECTED = "UI_EXPECTED: ${{ " + NOT_NIGHTLY + " && 'true' || 'false' }}"
GUARD_PROBLEM = "instrumented is not skipped for exactly ui-regression-nightly.yml (UI on the nightly, or off a release)"
AGGREGATE_RUN = "run: python3 -c '"
# Runs the aggregate's program once per case inside ONE interpreter, as `python3 -c` would: passes iff it exits 0.
CASE_RUNNER = """
import json, os, sys
script, cases, verdicts = sys.argv[1], json.loads(sys.argv[2]), []
for ui, results in cases:
    os.environ["RESULTS"], os.environ["UI_EXPECTED"] = json.dumps(results), ui
    try:
        exec(compile(script, "<aggregate>", "exec"), {"__name__": "__main__"})
        verdicts.append(True)
    except SystemExit as done:
        verdicts.append(done.code in (None, 0))
    except BaseException:
        verdicts.append(False)
print(json.dumps(verdicts))
"""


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


def aggregate_verdicts(script, cases):
    """Run the aggregate's own program on each (UI_EXPECTED, checks, instrumented) with toJSON(needs)-shaped results
    in one subprocess; one bool per case, True when the program would exit 0."""
    payload = [(ui, {"checks": {"result": checks, "outputs": {}},
                     "instrumented": {"result": instrumented, "outputs": {}}})
               for ui, checks, instrumented in cases]
    done = subprocess.run([sys.executable, "-c", CASE_RUNNER, script, json.dumps(payload)], capture_output=True,
                          text=True, timeout=30, check=True)
    return json.loads(done.stdout)


# (UI_EXPECTED, checks, instrumented) -> must the aggregate pass?
AGGREGATE_CASES = (
    (("false", "success", "skipped"), True),    # nightly: unit gate green, no UI
    (("true", "success", "success"), True),     # PR/push/release: unit gate and UI green
    (("false", "success", "success"), False),   # nightly that ran UI (even green) fails loudly
    (("false", "success", "failure"), False),
    (("true", "success", "skipped"), False),    # PR/push/release whose UI was skipped fails loudly
    (("true", "success", "failure"), False),
    (("false", "failure", "skipped"), False),   # failing unit tests fail the nightly
    (("false", "cancelled", "skipped"), False),
    (("false", "skipped", "skipped"), False),
    (("true", "failure", "success"), False),
)


def aggregate_problems(text):
    """Why the `build` aggregate would not gate on the unit suite with UI exactly skipped on the nightly ([] if it does)."""
    build = job_block(text, "build")
    joined = "\n".join(build)
    problems = []
    if "needs: [checks, instrumented]" not in joined:
        problems.append("build does not aggregate checks and instrumented")
    if "if: always()" not in joined:
        problems.append("build does not run when a needed job is skipped or failed")
    if UI_EXPECTED not in joined:
        problems.append("build does not derive UI_EXPECTED from the instrumented job's guard")
    script = aggregate_script(build)
    if script is None:
        problems.append("build has no python3 -c aggregate assertion")
        return problems
    verdicts = aggregate_verdicts(script, [case for case, _ in AGGREGATE_CASES])
    for ((ui, checks, instrumented), should_pass), passed in zip(AGGREGATE_CASES, verdicts, strict=True):
        if passed != should_pass:
            verdict = "refuses" if should_pass else "accepts"
            problems.append(f"build {verdict} UI_EXPECTED={ui} checks={checks} instrumented={instrumented}")
    return problems


def nightly_gate_problems(text):
    """Why claude-quality-gate.yml's jobs would run UI on the nightly, or lose the PR/push/release UI path
    ([] when they do neither). The `build` aggregate is aggregate_problems'."""
    problems = []
    instrumented_lines = job_block(text, "instrumented")
    instrumented = "\n".join(instrumented_lines)
    if UI_GUARD not in instrumented_lines:
        problems.append(GUARD_PROBLEM)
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
    return problems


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

    def test_the_gate_runs_no_ui_on_the_nightly_and_keeps_it_elsewhere(self):
        gate = self.read("claude-quality-gate.yml")
        self.assertEqual(nightly_gate_problems(gate) + aggregate_problems(gate), [])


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
        self.assertIn(GUARD_PROBLEM, nightly_gate_problems(unguarded))
        widened = self.gate().replace(UI_GUARD, "    if: ${{ always() }}")
        self.assertIn(GUARD_PROBLEM, nightly_gate_problems(widened))

    def test_an_event_name_guard_that_drops_release_ui_is_red(self):
        # Round-1 review: a pull_request/push event guard also skipped UI in android-release.yml's `regression`, so
        # the signed tester/Play release shipped on unit tests alone, and a direct gate dispatch passed with no UI.
        events = "github.event_name == 'pull_request' || github.event_name == 'push'"
        broad = self.gate().replace(UI_GUARD, "    if: ${{ " + events + " }}")
        self.assertIn(GUARD_PROBLEM, nightly_gate_problems(broad))
        broad_aggregate = self.gate().replace(UI_EXPECTED, "UI_EXPECTED: ${{ (" + events + ") && 'true' || 'false' }}")
        self.assertIn("build does not derive UI_EXPECTED from the instrumented job's guard",
                      aggregate_problems(broad_aggregate))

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
