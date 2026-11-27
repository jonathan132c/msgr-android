# MSGR-11.194-ANDROID — implementation evidence

Ticket: one review nit left from MSGR-26.2-ANDROID (release notes from history). Acceptance: the nit is addressed in
the diff or declined with a reason, the gate passes, and nothing beyond the nit changes. The nit is addressed; nothing
is declined.

## The nit and what changed

| # | Nit | Change |
| --- | --- | --- |
| 1a | `scripts/ci/release_notes.py:96` ran `git log --first-parent --format=%s previous..head` with no `--max-count`, so every subject in the range was read into memory and split into lines | The log call carries `--max-count=<read_bound(max_bytes)>`, `read_bound = max_bytes // 4 + 1`: a bullet line (`- <subject>` plus its newline) costs at least 4 bytes, so no kept set can ever hold more bullets than that. When the read returns the whole bound, one `git rev-list --count --first-parent previous..head` gives the exact total; a failure of either call is the existing `GIT_FAILED` sentence and `::warning::` line |
| 1b | the truncation loop (`fit`) popped one bullet and re-joined and re-encoded every kept line each round — quadratic in the bullet count | `fit` computes each line's byte cost (`len(line.encode('utf-8')) + 1`) once, keeps a running total and subtracts one tail bullet per round, formatting only the trailer. It takes the range's `total`, so "…and N more changes" counts commits that were never read |

The stored nit text is cut off after "…split into lines (line 100). Onl"; both defects it names (unbounded read,
quadratic trim) are addressed. The full sentence is on MSGR-26.2-ANDROID's PR review thread and should be checked for
any further expectation before shipping.

### Why the notes are byte-identical

`len('\n'.join(lines).encode()) + 1` equals the sum of `len(line.encode()) + 1` over the lines, so the new running
total is the old `size()` exactly, and the stopping condition (`fits or no bullet left`) is unchanged. A range that
fits in full is never capped: the bound is more bullets than any fitting notes can hold, so a range within the bound
is read whole and `total == len(bullets)` as before. Unchanged: the CLI, every sentence, headers, warnings, exit code,
`clip`, and `.github/workflows/android-release.yml`.

## Fix-cause signal

- 1a (unbounded read) has a deterministic red: `test_the_range_read_is_bounded_and_the_rest_only_counted` runs the
  script with `GIT_TRACE` over a 120-commit range at `--max-bytes 400` and asserts the one `git log` carries
  `--max-count=101` and a `git rev-list --count --first-parent previous..head` ran.
- 1b (quadratic trim) has no deterministic red: the old and new loops produce the same bytes, and a timing assertion
  would be flaky. It is proven by the byte pins below, not by a red/green pair.

## Tests

| Test | Pins |
| --- | --- |
| `ReleaseNotesTests.test_the_range_read_is_bounded_and_the_rest_only_counted` (new) | the bounded `git log` and the `rev-list --count` call (red pre-fix) |
| `ReleaseNotesTests.test_changes_past_the_read_bound_are_counted_exactly` (new) | 120 commits at 400 bytes: within the limit, headers, newest subject first, the exact trailer `…and {120 - shown} more changes (truncated to fit the 400-byte release-notes limit).` and its `::warning::` line |
| the six earlier `ReleaseNotesTests` + `NightlyReleaseTests` (unchanged) | headers, bullet order, every failure sentence, warnings, the 1000-byte truncation, the workflow wiring |

## Commands and results

Command (cwd = the ticket worktree), through
`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace android-msgr-11-194-android --cwd <worktree> --mode read --phase unit --timeout <s> --resource device -- <command>`:

`python3 -m unittest discover -v -s test -p test_nightly_release.py`

Pre-fix (new tests, unmodified script) — 15 run, 1 failure:

```
FAIL: test_the_range_read_is_bounded_and_the_rest_only_counted (test_nightly_release.ReleaseNotesTests...)
    self.assertIn('--max-count=101', logs[0].split(), logs)
AssertionError: '--max-count=101' not found in ['log', '--first-parent', "'--format=%s'", 'fd2c392ce55d..5e948b908868...']
Ran 15 tests in 177.240s
FAILED (failures=1)
```

`test_changes_past_the_read_bound_are_counted_exactly` was green pre-fix, as expected: it pins equivalence, not the
defect.

Post-fix — `Ran 15 tests in 20.536s`, `OK`.

## Gate (AC2)

The four gate-plan phases (`./gradlew build check --console=plain`, `python3 scripts/gate/r8-store-proxies.py`,
`bash scripts/gate/detekt-fixture.sh`, the focused instrumented run) are the lane's Gate step and were not run in the
Implement phase. The diff touches only `scripts/ci/release_notes.py`, `test/test_nightly_release.py`, this file and
`CLAUDE.md`.
