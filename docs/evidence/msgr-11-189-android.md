# MSGR-11.189-ANDROID — the MSGR-17.10 review nit

## The nit

`.github/workflows/android-release.yml:30` — the signed nightly APK now goes to Firebase testers with no
instrumented or security test in front of it: `regression` calls the gate with `skip-ui: true`, the gate
skips `instrumented` and `build` accepts the skip, so `bundle` (needs: regression) signs and distributes it.

## Decision: declined, with a reason at the line it applies to

The comment sits on android-release.yml's `regression` job, directly above `skip-ui: true`. No job, key,
value or step changed. The reasons:

1. Unit-only nightlies are MSGR-17.10-ANDROID's reviewed design. test/test_ui_schedule.py pins it:
   `nightly_ui_problems` (lines 135-163) requires `skip-ui: true` on `regression` and refuses any
   `UI_TOKENS` match (line 95) anywhere in android-release.yml. Putting a UI job back into the release lane
   would reverse that design against its own pins, CLAUDE.md section and docs/evidence/msgr-17-10-android.md,
   so it needs its own ticket rather than a fast-follow nit.
2. Security checks still gate `bundle` every night. `checks` (claude-quality-gate.yml lines 29-70) runs
   `./gradlew build check` (lint warnings-as-errors, detekt, uiScheduleCheck) at line 48,
   `scripts/gate/r8-store-proxies.py` on the release APK (line 50), `scripts/gate/detekt-fixture.sh`
   (line 52) and the coverage self-test (line 63). `build` (line 82) asserts `checks` succeeded, so a red
   `checks` fails `regression` and `bundle` never runs.

Not a reason: the instrumented suite has not run on the bundled commit in CI. claude-quality-gate.yml has no
UI/instrumented job on any event (line 10; its only jobs are `checks` and `build`, lines 28-82), and
.claude/skills/quality-gate/SKILL.md:23 says no UI/instrumented suite runs in CI or nightly. The suite runs
only in the local lane gate, when a change touches its `paths`. The decline rests on reasons 1 and 2 alone.

## Signal and pre-fix red

There is no pre-fix red. A declined nit changes no behaviour, so the only signal is the review nit text,
and nothing executable can be made red (rubrics/fix-cause.md). No test was added: a test that passes both
before and after a comment-only diff pins nothing. The comment's own risk is that its wording trips
`UI_TOKENS` (the scan covers comments too) or its placement breaks the line parsers. Two things cover that:
CommittedWorkflowsTest, and the committed mutants in NightlyCheckerRefusesBrokenConfigTest.

## Commands and results

```
python3 <kit>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode read \
  --phase msgr-11-189-pins --timeout 300 --resource device -- python3 -m unittest discover -s test -p "test_*.py" -v
```
Result: `Ran 56 tests ... OK`. That includes all 17 test_ui_schedule.py tests (incl.
`test_nightlies_run_no_ui_suite_and_fail_on_unit_tests`) and all 6 test_nightly_release.py tests.

The workflow runs the full lane gate (.claude/gate-plan.json phases) in its Gate step.

## Diff

Three files: android-release.yml (comment lines only, above `regression:`), CLAUDE.md (one paragraph in the
"Nightly CI runs unit tests only (MSGR-17.10-ANDROID)" section) and this file. The test/, scripts/,
claude-quality-gate.yml, ui-regression-nightly.yml and docs/manual-tests.md files are untouched. MSGR-17.10's
pending completed-nightly observation stays pending.
