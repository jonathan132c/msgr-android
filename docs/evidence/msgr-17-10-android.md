# MSGR-17.10-ANDROID — Nightly CI: drop UI/instrumented tests, run unit tests only

## Decision

"The nightly workflow" is two workflows here, and both reach the same UI job:
`ui-regression-nightly.yml` (cron `17 7 * * *`, job renamed `full` → `nightly`, title "Nightly unit gate") and
`android-release.yml` (cron `0 9 * * *`, job `regression`). Each calls `claude-quality-gate.yml` through
`workflow_call`, and a called workflow sees the CALLER's `github.event_name` (`schedule` / `workflow_dispatch`).
So the fix is one guard in the shared gate, which covers both nightlies:

- `instrumented` gained `if: ${{ github.event_name == 'pull_request' || github.event_name == 'push' }}`. A nightly
  skips it, so no emulator (`reactivecircus/android-emulator-runner`) or `connectedDebugAndroidTest` step runs.
  PRs keep the focused selection; pushes to main keep the full suite and the `ui-regression-receipt-<attempt>` upload.
- `checks` (`./gradlew build check`: the `:core` and `:app` JVM unit suites, lint, detekt, coverage, uiScheduleCheck)
  is unchanged and unconditional. It is the nightly's test gate.
- The `build` aggregate used to require every needed job to be `success`, which a skipped `instrumented` would fail.
  It now requires `checks` == `success` always, and `instrumented` == `success` when `UI_EXPECTED` (the guard's own
  condition) is true, else exactly `skipped`. A nightly where UI ran (even green) and a PR whose UI was skipped both
  fail loudly, so a mis-fired guard cannot degrade to a quiet green.
- `android-release.yml` is byte-identical: `bundle` needs `regression`, whose result is the called gate's result,
  so failing unit tests still block the nightly tester release (`test/test_nightly_release.py` unchanged, green).

Rejected: gating on a `workflow_call` input. Off `workflow_call` the `inputs` context is null, and a null compares
loosely equal to false, which would silently skip UI on PRs.

Consequences, outside the ticket text and deliberate: push-to-main keeps the full UI suite (the only full-suite
producer now). A direct `workflow_dispatch` of `claude-quality-gate.yml` is indistinguishable from a dispatched
nightly and also skips UI; the on-demand full suite is local (`make ui-full` / `UI_TEST_MODE=full`). This reverses the
MSGR-17.3/17.5 "nightly = full-UI producer" pins; their evidence files are left as history. The two workflow files
carry gantry "generated" headers ("edit freely or replace"); a future rollout.py/scaffold re-run that restores a UI
nightly turns `test/test_ui_schedule.py` red. `scripts/ci/ui-tests.py`'s docstring ("pending for nightly ...") is a
generated copy and was not hand-edited.

## Pins (`test/test_ui_schedule.py`, run by `./gradlew check` via the root `uiScheduleCheck`)

`nightly_gate_problems` checks the guard line inside `jobs.instrumented`, the intact PR/push UI path, that `checks`
runs `./gradlew build check` with no job-level `if:` and no `AndroidTest`/emulator step, and `aggregate_problems`,
which EXECUTES the aggregate's own `python3 -c` program against ten simulated `toJSON(needs)` results (nightly green
passes; nightly with UI run, PR with UI skipped, failed/cancelled/skipped `checks` all refuse). Bad fixtures: guard
removed or widened, focused-only selection, receipt dropped, `connectedDebugAndroidTest` planted in `checks`,
`checks` softened to `assemble`, the pre-17.10 all-success aggregate, an aggregate tolerating UI on a nightly, one
ignoring `checks`, `checks` dropped from `needs`.

## Pre-fix red (new test against the unmodified workflows)

`python3 -m unittest discover -s test -p 'test_ui_*.py' -v`, via the lane's test_lifecycle wrapper:

```
test_nightly_is_scheduled_and_runs_the_gate ... FAIL
test_the_gate_runs_no_ui_on_nightlies_and_keeps_it_on_pr_and_push ... FAIL
AssertionError: False is not true : ui-regression-nightly.yml nightly does not reuse the gate
- ['instrumented is not guarded to pull_request/push (a nightly would run UI '
-  'tests)',
-  "build does not derive UI_EXPECTED from the instrumented job's event guard",
-  'build refuses UI_EXPECTED=false checks=success instrumented=skipped',
-  'build accepts UI_EXPECTED=false checks=success instrumented=success']
Ran 15 tests in 9.396s
FAILED (failures=2)
```

## Post-fix

- `python3 -m unittest discover -s test -p 'test_*.py'` (all stdlib pins incl. test_nightly_release.py and the
  force-stop pins): `Ran 54 tests ... OK`.
- `./gradlew uiScheduleCheck --console=plain`: 15 tests OK, `BUILD SUCCESSFUL`.
- PyYAML parse of both edited workflows: valid; `jobs.instrumented.if` and the aggregate `run`/`UI_EXPECTED` read back
  as written.
- `ruff check --line-length 120 test/test_ui_schedule.py`: all checks passed.

## Producer proofs (pending)

The acceptance criterion is a GitHub Actions observation of a triggered nightly on main; no local run establishes
it. Procedure and expected observations: docs/manual-tests.md, "MSGR-17.10-ANDROID — pending publication
obligations". Record the run URL, `headSha` and jobs JSON here once executed.
