# MSGR-17.10-ANDROID — Nightly CI: drop UI/instrumented tests, run unit tests only

## Decision

"The nightly workflow" is `ui-regression-nightly.yml` (cron `17 7 * * *`, job renamed `full` → `nightly`, title
"Nightly unit gate"). It calls `claude-quality-gate.yml` through `workflow_call`, and in a called workflow the
`github` context is the CALLER's, so `github.workflow_ref` names `ui-regression-nightly.yml` on its schedule and
dispatch runs. `android-release.yml` (cron `0 9 * * *`, job `regression`) calls the same gate, but its `bundle`
(`needs: regression`) signs the APK and distributes it to Firebase testers / the Play internal track; it is not the
nightly the ticket names and keeps its full instrumented prerequisite. So the fix is one guard in the shared gate:

- `instrumented` gained `if: ${{ !contains(github.workflow_ref, '/.github/workflows/ui-regression-nightly.yml@') }}`.
  The nightly skips it, so no emulator (`reactivecircus/android-emulator-runner`) or `connectedDebugAndroidTest` step
  runs. PRs keep the focused selection; pushes to main, a direct dispatch of the gate and the release's `regression`
  keep the full suite and the `ui-regression-receipt-<attempt>` upload.
- `checks` (`./gradlew build check`: the `:core` and `:app` JVM unit suites, lint, detekt, coverage, uiScheduleCheck)
  is unchanged and unconditional. It is the nightly's test gate.
- The `build` aggregate used to require every needed job to be `success`, which a skipped `instrumented` would fail.
  It now requires `checks` == `success` always, and `instrumented` == `success` when `UI_EXPECTED` (the guard's own
  condition) is true, else exactly `skipped`. A nightly where UI ran (even green) and a PR/push/release whose UI was
  skipped all fail loudly, so a mis-fired guard cannot degrade to a quiet green.
- `android-release.yml` is byte-identical and still ships only after the complete unfiltered suite passed.

Rejected: gating on a `workflow_call` input. Off `workflow_call` the `inputs` context is null, and a null compares
loosely equal to false, which would silently skip UI on PRs. Rejected in review round 1: a
`github.event_name == 'pull_request' || 'push'` guard. It also skipped UI in the release's `regression` (cron and
dispatch), so the signed tester/Play build shipped on unit tests alone, and a direct gate dispatch passed with no UI.

This reverses the MSGR-17.3/17.5 "nightly = full-UI producer" pins for `ui-regression-nightly.yml`; their evidence
files are left as history. The two workflow files
carry gantry "generated" headers ("edit freely or replace"); a future rollout.py/scaffold re-run that restores a UI
nightly turns `test/test_ui_schedule.py` red. `scripts/ci/ui-tests.py`'s docstring ("pending for nightly ...") is a
generated copy and was not hand-edited.

## Pins (`test/test_ui_schedule.py`, run by `./gradlew check` via the root `uiScheduleCheck`)

`nightly_gate_problems` checks the guard line inside `jobs.instrumented`, the intact PR/push UI path, and that
`checks` runs `./gradlew build check` with no job-level `if:` and no `AndroidTest`/emulator step. `aggregate_problems`
EXECUTES the aggregate's own `python3 -c` program against ten simulated `toJSON(needs)` results, all in one
interpreter (nightly green passes; nightly with UI run, PR/release with UI skipped, failed/cancelled/skipped `checks`
all refuse); only the main test and the aggregate fixtures call it (5 subprocesses per run, down from ~110). Bad
fixtures: guard removed or widened, the round-1 event-name guard (and its `UI_EXPECTED`) that dropped release UI,
focused-only selection, receipt dropped, `connectedDebugAndroidTest` planted in `checks`, `checks` softened to
`assemble`, the pre-17.10 all-success aggregate, an aggregate tolerating UI on a nightly, one ignoring `checks`,
`checks` dropped from `needs`.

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

## Review round 1 repair

- [important] The event-name guard took the instrumented suite out of `android-release.yml`'s signed release: the
  guard is now scoped to `ui-regression-nightly.yml` by `github.workflow_ref`, and docs/ui-regression.md again says
  release prerequisites run the complete unfiltered suite.
- [nit] A direct dispatch of the gate skipped UI and passed: it now runs the full suite (`UI_EXPECTED` true).
- [nit] ~110 interpreter starts per `./gradlew check`: the aggregate cases run in one interpreter and only the
  aggregate tests run them. Before: `Ran 15 tests in 8.171s`; after: `python3 -m unittest discover -s test -p
  'test_*.py'` `Ran 55 tests in 2.495s` (all stdlib pins, incl. the 16 in test_ui_schedule.py).

## Residual risk: accepted CI weakening (needs human sign-off)

Review round 2 flagged this as [important]: it is a deliberate reduction in CI coverage, which this ticket asks for.
It is not a defect, and a human must accept it explicitly before merge.

- Lost: the only scheduled run of the instrumented suite that needs no new commit or release. That is
  `ui-regression-nightly.yml`, cron `17 7 * * *`. It covered the Compose-screen, FLAG_SECURE, Keystore and
  network-policy UI criteria. A regression from outside the repo (an emulator image, a dependency resolved at build
  time, the device clock) is no longer caught overnight on an unchanged main.
- Still covered: PRs (the focused selection), every push to main (the full suite and its receipt), a direct dispatch
  of the Quality Gate (the full suite), and `android-release.yml`'s `regression`. The release job runs on its own daily
  cron `0 9 * * *` and on dispatch, and runs the complete unfiltered suite before `bundle` signs and distributes.
  The `build` aggregate fails any PR, push or release run whose UI was skipped.
- Undo: delete the `instrumented` job-level `if:` and restore the all-success aggregate. `test/test_ui_schedule.py`
  then needs its nightly pins reverted to the MSGR-17.3/17.5 full-UI form.

## Producer proofs (pending)

The acceptance criterion is a GitHub Actions observation of a triggered nightly on main; no local run establishes
it. Procedure and expected observations: docs/manual-tests.md, "MSGR-17.10-ANDROID — pending publication
obligations". Record the run URL, `headSha` and jobs JSON here once executed.
