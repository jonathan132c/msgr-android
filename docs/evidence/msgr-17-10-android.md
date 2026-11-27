# MSGR-17.10-ANDROID — nightly CI runs unit tests only, no UI suite

## Change

- `.github/workflows/claude-quality-gate.yml`: `on.workflow_call` declares input `skip-ui` (boolean, default
  false); `instrumented` (android-emulator-runner, `connectedDebugAndroidTest`, receipt upload) carries
  `if: ${{ !inputs.skip-ui }}`; `build` reads `SKIP_UI: ${{ inputs.skip-ui }}` and requires `checks` == success
  always and `instrumented` == `skipped` exactly when `SKIP_UI` == `true`, else `success`.
- `.github/workflows/android-release.yml` (`regression`) and `.github/workflows/ui-regression-nightly.yml` (`full`)
  call the gate with `with: skip-ui: true`. `bundle: needs: regression` is unchanged, so a red `checks` fails
  `build`, then `regression`, and no APK is built or distributed.
- `checks` (`./gradlew build check`: the JVM unit suites, lint, uiScheduleCheck, coverage) is untouched and ungated.

## Decision: an input, not `github.event_name`

Inside a called workflow `github.event_name` is the caller's event (`schedule` or `workflow_dispatch`). An
event-name gate cannot tell a nightly entry's manual dispatch (must skip UI) from a dispatch of the gate itself
(must not). The input is set only by the nightly callers; on the gate's own push/pull_request/workflow_dispatch
events `inputs.skip-ui` is unset, so `!inputs.skip-ui` is true and PR `focused` / push `full` behaviour is the same
bytes as before.

The `build` assertion distinguishes the three states explicitly: a UI job that ran on a nightly fails, and a
skipped UI job on a PR or push still fails. Simulated locally by running the committed `run:` line with each env
(phase `msgr-17-10-build-assert-sim`, exit codes):

```
SKIP_UI=true  checks=success instrumented=skipped -> 0
SKIP_UI=true  checks=failure instrumented=skipped -> 1
SKIP_UI=true  checks=success instrumented=success -> 1
SKIP_UI=      checks=success instrumented=success -> 0
SKIP_UI=      checks=success instrumented=skipped -> 1
SKIP_UI=false checks=success instrumented=success -> 0
SKIP_UI=      checks=failure instrumented=success -> 1
```

## Proof: `test/test_ui_schedule.py`

`nightly_ui_problems(gate, release, nightly)` parses the three committed workflows (stdlib, no YAML parser) and
names each way a nightly could run a UI test or pass with red unit tests. `CommittedWorkflowsTest
.test_nightlies_run_no_ui_suite_and_fail_on_unit_tests` asserts `[]`; `NightlyCheckerRefusesBrokenConfigTest`
mutates the committed text (if-line deleted, default flipped, `workflow_call: {}` restored, `with: skip-ui` dropped
or false, `SKIP_UI` removed, the old all-success assertion restored, a `connectedDebugAndroidTest` in `checks`, an
emulator job in the nightly, an `if:` on `checks`, `checks` not running the gate) and asserts each named problem.
The file matches `test_ui_*.py`, so root `uiScheduleCheck` runs it in every `./gradlew check`.

### Pre-fix red (unchanged workflows)

`python3 .claude/hooks/test_lifecycle.py run ... --phase msgr-17-10-pre-fix-red -- python3 -m unittest discover -s test -p test_ui_schedule.py -v`

```
test_nightlies_run_no_ui_suite_and_fail_on_unit_tests ... FAIL
test_a_build_that_ignores_skip_ui_is_red ... FAIL
test_a_caller_without_skip_ui_is_red ... FAIL
test_an_undeclared_or_true_by_default_input_is_red ... FAIL
test_an_ungated_instrumented_job_is_red ... FAIL
AssertionError: Lists differ: [...] != []
- ['gate workflow_call does not declare boolean input skip-ui defaulting to '
-  'false',
-  'instrumented is not gated by if: ${{ !inputs.skip-ui }}',
-  'build does not read inputs.skip-ui as SKIP_UI',
-  'build does not require checks success and instrumented skipped exactly under '
-  'skip-ui',
-  'android-release.yml regression does not call the gate with skip-ui: true',
-  'ui-regression-nightly.yml full does not call the gate with skip-ui: true']
Ran 17 tests in 0.018s
FAILED (failures=5)
```

(The four mutant cases fail on the base because the anchors they mutate do not exist yet.)

### Post-fix green

Phase `msgr-17-10-post-fix`, same command: `Ran 17 tests ... OK`.

Phase `msgr-17-10-nightly-release`, `python3 -m unittest discover -s test -p test_nightly_release.py -v`:
`Ran 6 tests ... OK` (the release step bodies it extracts are unmoved).

## Pending

The observation of a completed nightly run on main (`full / instrumented` skipped, `checks`/`build` success, no
receipt or instrumented-results artifact) is a post-merge step in `docs/manual-tests.md`, section
"MSGR-17.10-ANDROID — nightly runs no UI suite (pending)".
