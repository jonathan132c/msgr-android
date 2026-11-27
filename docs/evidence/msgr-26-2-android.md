# MSGR-26.2-ANDROID — Firebase release notes list what changed

## Change

- `scripts/ci/release_notes.py` (new, stdlib): writes the notes file. It keeps the three header lines the workflow
  always wrote (`msgr Android nightly` / `Build: N` / `Commit: SHA`), then adds one `- <subject>` bullet per
  `git log --first-parent --format=%s <prev>..<head>` entry. A first-parent subject is the merged PR's title under
  squash or merge commits. Each failure has its own sentence in the notes plus a `::warning::release notes:` line:
  - no marker (none given / `null`, a commit missing from the checkout, or not an ancestor of this build):
    `Change list unavailable: no previously distributed build was found to compare against (<reason>).`
  - empty range: `No changes since the previously distributed build (<sha>).`
  - store limit: bullets dropped from the oldest end, then `…and N more changes (truncated to fit the <limit>-byte
    release-notes limit).`. The whole file stays within `--max-bytes`, which defaults to 4,000 (below every reported
    Firebase ceiling).
  - git failure: `Change list unavailable: git could not list the changes since <sha> (<stderr>).`
  The file is never empty, and the script prints `Release notes set for this build:` followed by the notes, so the run
  log shows exactly what Firebase received.
- `.github/workflows/android-release.yml`, bundle job only:
  - checkout uses `fetch-depth: 0`, because a depth-1 clone would make every range empty without any error.
  - `actions: read` permission.
  - a new step, "Derive release notes since the previous distributed build", before the distribute step. It takes
    the marker from the previous successful run of this workflow (`gh api …/runs?status=success&per_page=1`,
    `head_sha`). A run only succeeds once it has distributed, so that commit is the previous distributed build. If
    the API read fails, the marker is empty and the script states the no-marker case.
  - the distribute step drops its static `printf`, and its `--release-notes-file "$RUNNER_TEMP/release-notes.txt"` is
    byte-identical.
  - crons, `regression`/`skip-ui`, OIDC auth, the firebase-tools pin, artifacts and Scrub are unchanged.

## Decisions

- The marker comes from GitHub run history, not Firebase's release list. The App Distribution-only service account
  has not been verified to have list permission. Run history needs no new secret.
- No branch filter is applied to the marker. The previous distribution may have come from a dispatched branch. If
  that commit is not an ancestor of this build, the notes say so (no-marker case) instead of listing an unrelated
  range.

## Pre-fix red (pins run before the workflow edit)

`python3 -m unittest discover -s test -p test_nightly_release.py -v` (through the forge test lifecycle wrapper):
13 tests. 12 passed (the existing preflight cases and the script behavior cases).
`test_release_workflow_sets_the_derived_notes` FAILED with `AssertionError: 'fetch-depth: 0' not found in …` against
the untouched workflow.

## Post-change results

- `python3 -m unittest discover -s test -p test_nightly_release.py -v`: 13 tests, OK.
- `python3 -m unittest discover -s test -p 'test_ui_*.py'`: 17 tests, OK. The android-release pins in
  test_ui_schedule.py are unchanged.

## Pending

The live AC1/AC2 read-backs (the step log and Firebase console notes of real runs) are pending in
`docs/manual-tests.md` ("MSGR-26.2-ANDROID"). The workflow ships an APK to testers, so it is never dispatched for a
check.
