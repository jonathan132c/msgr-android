# MSGR-17.3-ANDROID — implementation evidence

Ticket: UI regression incident `3fd4241b407d41bd83b47dcc`. The scheduled Android Release run
[40179513911](https://github.com/jonathan132c/msgr-android/actions/runs/40179513911) (run #20, `schedule`, head
`b9fdd63bd6b7c2b36c88fb7e35fccc611df61956`, the MSGR-3.15 merge) failed in `regression / instrumented` and in the
`regression / build` aggregator that depends on it. `regression / checks` passed, and `bundle` was skipped.

## Evidence pulled

Every command went through
`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode read --phase evidence --timeout <s> --resource device -- <command>`.

1. `gh api repos/jonathan132c/msgr-android/actions/runs/40179513911/jobs`. Failing steps:
   - `regression / instrumented`: `Run reactivecircus/android-emulator-runner@v2`, conclusion failure.
   - `regression / build`: `Every required gate passed`, conclusion failure. It is downstream only:
     `AssertionError: {'checks': {'result': 'success'}, 'instrumented': {'result': 'failure'}}`.
2. `gh run view 40179513911 --repo jonathan132c/msgr-android --log-failed`. The log shows the following:
   - The emulator booted (`Emulator booted.` at 09:12:14). The runner reached Gradle in full mode (`UI_TEST_MODE: full`).
   - `Finished 413 tests on emulator-5554 - 15`, `There was 1 failure(s)`, and the receipt
     `ui-regression-receipt-1` was uploaded. So this was neither a runner refusal nor an emulator/infrastructure failure.
   - The one red:

     ```
     app.msgr.android.ChatListFolderMenuTest > longPressOnWorkOpensItsMenuUnderTheChipWithoutSelectingIt[emulator-5554 - 15] FAILED
     java.lang.AssertionError: menu DpRect(left=68.0.dp, top=186.0.dp, right=300.0.dp, bottom=391.0.dp) does not start at the Work chip DpRect(left=78.0.dp, top=144.0.dp, right=147.0.dp, bottom=180.0.dp)
     ```

   - The emulator geometry: `avdmanager create avd --force -n test --package 'system-images;android-35;default;x86_64'`
     with no hardware profile, then `androidboot.qemu.skin=320x640` and
     `Setting display: 0 configuration to: 320x640, dpi: 160x160`. The screen is **320dp wide**.

## Classification: test defect (device-geometry assumption), not an app or runner failure

`FolderChipMenu` places the 232dp card at the chip's left edge, clamped into `[20dp, width − 232dp − 20dp]`. The
MSGR-3.15 spec and its own boundary test (`aMenuForAChipAtTheRowsRightEdgeIsKeptInsideTheScreen`) require that clamp.
On CI's 320dp screen the right limit is 320 − 232 − 20 = **68dp**. The Work chip starts at 78dp, so the card is
clamped to exactly 68..300dp, which is the measured `menu` in the failure. The app did what the rule says.

The test asserted `menu.left == work.left` (±1dp) without that clamp. This only holds where 78 + 232 ≤ width − 20,
i.e. on screens at least 330dp wide. MSGR-3.15 was verified only on the Gradle managed device `mediumPhoneApi35`
(Medium Phone, 411dp; see `msgr-3-15-android.md`). No PR CI run showed the failure. `claude-quality-gate.yml` is
`disabled_manually`; see "Follow-ups". The first full run on the 320dp default emulator, the scheduled Android
Release, did show it.

The sibling incident `7e4102db` (MSGR-17.2, nightly at `2ac38144`, before this merge) and the iOS one `2baace8f`
are separate runs on other commits. This failure needs only the MSGR-3.15 test, so no shared cause is assumed.

## Repair

| File | Change |
| --- | --- |
| `app/src/androidTest/.../ChatListFolderMenuTest.kt` | `longPressOnWorkOpensItsMenuUnderTheChipWithoutSelectingIt` now expects the card's left edge at `expectedMenuLeft(work.left, screen)` = the chip's left coerced into the screen's 20dp sides (±1dp). The test computes it from the measured scrim bounds and `MsgrDimens`; it does not read the product's code. On a screen where the card fits at the chip, the expected value *is* the chip's left, so the original pin is unchanged there. The test also gains a check that the card spans the chip horizontally (`menu.left ≤ work.left + 1dp`, `menu.right ≥ work.right`). Every other assertion is unchanged: below the chip, 232dp wide, inside the screen, selection, and stored chip. The signal is kept: no test is deleted, skipped or softened, and the gate is still exactly `./gradlew build check` |
| `app/build.gradle.kts` | A second managed device, `narrowPhoneApi35` (Nexus One, 320dp wide, API 35 google), so CI's width can be reproduced locally: `./gradlew narrowPhoneApi35DebugAndroidTest`. It is not wired into `build`/`check`; that task set is unchanged |
| `Makefile` | `make ui-narrow`: `./gradlew narrowPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ChatListFolderMenuTest --console=plain`, an optional local reproduction on the 320dp device. It is **not** a gate phase (see "AC repair round 2") |
| `app/src/androidTest/.../ChatListFolderMenuNarrowTest.kt` (AC repair round 2) | The narrow regression assertion as an engine-run test. It lays the stateless `ChatListScreen` out 320dp wide (CI's emulator width) inside a `Box`, on whatever device runs it, so the gate's `instrumented` phase on `mediumPhoneApi35` (411dp) sees the clamped card. `FolderChipMenu` clamps against its own `BoxWithConstraints`, so a 320dp parent is a 320dp screen to it. From one set of measured bounds the test (1) checks the precondition loudly: the layout is 320dp wide and a 232dp card does not fit at the Work chip; (2) runs the fork point's assertion verbatim and requires it to throw `AssertionError` (the red CI saw); (3) runs the repaired assertion and requires the card at the clamp, 320 − 232 − 20 = 68dp (the green). The name matches `ui-policy.json`'s `app.msgr.android.Chat*`, and as a changed test file the focused selector runs it |
| root `build.gradle.kts` (AC repair round 2) | New `uiScheduleCheck` Exec task, `python3 -m unittest discover -s test -p 'test_ui_*.py' -v`, attached to every subproject's `check` the same way as the existing `coverageCheck`. It has no outputs, so it is never up to date. `./gradlew build check`, the gate's `check` phase, therefore runs `test/test_ui_schedule.py` every time |
| `app/src/androidTest/.../ChatListFolderMenuTest.kt` (acceptance repair round) | `aScrimTapClosesTheMenuAndChangesNothingElse` placed its dismiss tap at a fixed 0.9 of the scrim's height. On `narrowPhoneApi35` (320x533dp) the scrim is 24..428dp and the card 186..391dp, so that point (y ≈ 388dp) lands on "Delete folder" and the delete sheet opens (red, below). The tap now lands in the middle of the wider scrim band beside the card, at the card's vertical middle, from measured bounds. MSGR-3.15's rule keeps the card 20dp inside both sides, so that band always exists, and the test asserts it does before tapping. All other assertions in the test are unchanged. CI's 320x640 emulator did not hit this, because its scrim is taller |
| `test/test_ui_schedule.py` (recovery round) | This round adds a pure-stdlib unittest, run by `./gradlew check` (root `uiScheduleCheck`, so the gate's `check` phase). It pins the configuration AC1/AC2 depend on and that can be seen locally: `android-release.yml` and `ui-regression-nightly.yml` each have a five-field cron and `workflow_dispatch`, and each reuses `claude-quality-gate.yml`. That gate selects `full` for non-PR events, runs `ui-tests.py --receipt build/ui-selection.json -- ./gradlew connectedDebugAndroidTest`, uploads `ui-regression-receipt-${{ github.run_attempt }}`, and `build` aggregates `checks` + `instrumented`. Its bad fixtures go red on each check: no schedule, a commented-out cron, a four-field cron, no dispatch, a job that does not reuse the gate, a focused-only gate, an un-receipted gate |
| `.claude/gate-plan.json`, `.claude/skills/quality-gate/SKILL.md` (AC repair round 2) | **Restored byte for byte to the base commit.** Earlier rounds replaced the plan's rows with `gate`/`narrow-ui`. That change never ran: the engine's trusted plan (`gate_plan.trusted_plan`) is the PRIMARY checkout's committed `.claude/gate-plan.json`, not the ticket's, so this ticket's Gate always runs `check`, `detekt-fixture` and `instrumented`. The proofs now live inside those phases (the two rows above), and the diff no longer touches the gate-plan interface |

No app source changed. No gantry-generated file was touched (`scripts/ci/ui-tests.py`, `ui-policy.json`,
`ui-regression-nightly.yml`).

## Narrow regression assertion (AC3)

The assertion is `ChatListFolderMenuTest#longPressOnWorkOpensItsMenuUnderTheChipWithoutSelectingIt` on a 320dp-wide
screen.

- **Pre-fix red.** CI run 40179513911 on the 320dp default emulator (output quoted above). Locally:
  `./gradlew narrowPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ChatListFolderMenuTest#longPressOnWorkOpensItsMenuUnderTheChipWithoutSelectingIt`
  with the pre-fix test.
- **Post-fix green.** The same command with the repaired test. Then the full `android-release.yml` run at the repair
  commit (AC1), on the same 320dp CI emulator.

Both halves were executed locally on `narrowPhoneApi35` (320dp wide) in the acceptance repair round: red in item 8 and
green in item 7 of "Commands and results". Those are prose. The engine-recorded proof is
`ChatListFolderMenuNarrowTest#onA320dpScreenTheForkPointPinIsRedAndTheRepairedPinIsGreen`, in the gate's
`instrumented` phase on `mediumPhoneApi35`. It lays the screen out 320dp wide, runs the fork point's assertion verbatim
and requires the `AssertionError` (red), then runs the repaired assertion and requires the 68dp clamp (green). Both run
in one test, against the same measured bounds. A failing precondition (the layout is not 320dp, or the card fits at
the chip) fails the test loudly, so it cannot pass without discriminating.

GitHub recorded the same pre-fix red on CI's 320dp emulator five times. Each failure prints the same `left=68.0.dp`
vs `left=78.0.dp`:
- runs 40179513911 and 40298619309 at `b9fdd63`;
- run 40479078287 at `586cb46`;
- runs 40662032990 and 40649904284 at `2778921`, the most recent Android Release and nightly.

Each failure is in the `instrumented-results` artifact and has a receipt that is `complete`, with `exitCode` 1.

## Commands and results

1. Phase `evidence`: the two `gh` calls above. Their output is quoted in "Evidence pulled".
2. Phase `compile-17-3`:
   `./gradlew :app:compileDebugAndroidTestKotlin :app:compileDebugUnitTestKotlin`. The device queue deferred it
   (`waiting-for-capacity: queue deadline reached; no command started`, exit 125).
3. Phase `compile-17-3b`, the same command: `BUILD SUCCESSFUL`, with `:app:compileDebugAndroidTestKotlin` executed
   under `allWarningsAsErrors`. This also configured the build with the new `narrowPhoneApi35` device declared.
4. First round: the local red/green on `narrowPhoneApi35` was not run, because the device queue stayed saturated.
   It ran in the acceptance repair round (items 5-8).

Acceptance repair round. Every command went through
`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode read --phase <phase> --timeout 5400 --resource device -- <command>`.
AGP accepted `Nexus One` as the managed-device profile, and `:app:narrowPhoneApi35Setup` ran.

5. Phase `ac3-narrow-green`, at the first round's test:
   `./gradlew narrowPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ChatListFolderMenuTest --console=plain`.
   Result: 13 tests, 12 passed, including the repaired `longPressOnWorkOpensItsMenuUnderTheChipWithoutSelectingIt`.
   One failed:
   `aScrimTapClosesTheMenuAndChangesNothingElse ... AssertionError: Failed: assertDoesNotExist. Reason: Did not expect any node but found '1' node that satisfies: (TestTag = 'folders.deleteSheet')`.
   The fixed-fraction dismiss tap had hit "Delete folder". `BUILD FAILED`, exit 1.
6. Phase `ac3-narrow-green-2`, an intermediate fix (tap below the card, needing 44dp of scrim there). It failed with a
   red that gave the geometry:
   `no scrim band below the menu DpRect(left=68.0.dp, top=186.0.dp, right=300.0.dp, bottom=390.66666.dp) on the scrim DpRect(left=0.0.dp, top=24.0.dp, right=320.0.dp, bottom=428.0.dp)`.
   That geometry confirmed the cause in item 5: 24 + 0.9 × 404 ≈ 388dp falls inside the card's Delete row. The fix
   was replaced by the side-band tap above.
7. Phase `ac3-narrow-green-3`, the same class command at the repaired test (the committed content):
   `Starting 13 tests on narrowPhoneApi35_0` → `13/13 completed. (0 skipped) (0 failed)`, `BUILD SUCCESSFUL`, exit 0.
   **This is the post-fix green of AC3 on a 320dp screen.**
8. Phase `ac3-narrow-prefix-red-2` (`ac3-narrow-prefix-red` was deferred, `waiting-for-capacity`, exit 125, and no
   command started). The test's card-left check was temporarily put back to the pre-fix
   `assertTrue("menu $menu does not start at the Work chip $work", (menu.left - work.left).value in -1f..1f)`,
   then run alone:
   `./gradlew narrowPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ChatListFolderMenuTest#longPressOnWorkOpensItsMenuUnderTheChipWithoutSelectingIt --console=plain`.
   Result: `FAILED java.lang.AssertionError: menu DpRect(left=68.0.dp, top=186.0.dp, right=300.0.dp, bottom=390.66666.dp) does not start at the Work chip DpRect(left=78.0.dp, top=144.0.dp, right=146.0.dp, bottom=180.0.dp)`,
   `BUILD FAILED`, exit 1. This is the same left (68dp vs 78dp) as CI run 40179513911. **This is the pre-fix red of
   AC3 on the same device as item 7.** The repaired assertion was then restored. The file is byte-for-byte the
   content item 7 ran green.

Recovery round (same wrapper):

9. Phase `schedule-test` was deferred: `waiting-for-capacity: queue deadline reached; no command started`, exit 125.
   Phase `schedule-test-2`: `python3 -m unittest discover -s test -p test_ui_schedule.py -v` gave `Ran 10 tests`,
   `OK`, exit 0. Three tests ran on the committed workflows; seven were good/bad fixture checks.
10. Phase `compile-17-3-recovery` (`--resource build`):
    `./gradlew :app:compileDebugAndroidTestKotlin :app:compileDebugUnitTestKotlin -q` exited 0.

Not run locally: the class on `mediumPhoneApi35` after the scrim-tap change. On Medium Phone (411dp) the card sits
at the chip (78..310dp), and the tap lands in the wider right band (310..411dp) at the card's vertical middle.

## Recovery round: the red persists on main, and the repair still applies

Pulled 2026-10-28 through the lifecycle wrapper (phase `evidence`):
- `gh run list` for both workflows. Android Release has been red on every scheduled run since `b9fdd63`:
  40179513911 and 40298619309 at `b9fdd63`, 40479078287 at `586cb46`, and 40662032990 at `2778921`. The last
  green was 40080870283 at `2ac38144`.
- The nightly was red on all four of its scheduled runs at the same commits (40173011618, 40287858395,
  40468348943, 40649904284). Its scheduled run 40074293735 at `2ac38144` was red too: that is incident `7e4102db`
  (MSGR-17.2), a separate cause.
- `gh run view 40662032990 --log-failed` and `gh run view 40649904284 --log-failed` show the same single red:
  `ChatListFolderMenuTest > longPressOnWorkOpensItsMenuUnderTheChipWithoutSelectingIt ... menu DpRect(left=68.0.dp, top=186.0.dp, right=300.0.dp, bottom=391.0.dp) does not start at the Work chip DpRect(left=78.0.dp, top=144.0.dp, right=147.0.dp, bottom=180.0.dp)`,
  and `There was 1 failure(s)`. So the cause is unchanged on today's main.
- `git diff HEAD origin/main` (`8109bfc`) on the files this ticket touches:
  - `ChatListFolderMenuTest.kt`, `FolderChipMenu.kt`, `Makefile`, `.claude/gate-plan.json` and
    `app/build.gradle.kts` are not changed on main, so the repair applies unchanged.
  - Main changed `android-release.yml` (#55: the `bundle` job also distributes to Firebase testers) and
    `docs/manual-tests.md` (another ticket's section). AC1's manual step notes the Firebase side effect.
  - Main's diff leaves the `on:` triggers and the `regression` job's `uses:` line unchanged. Only the trailing comment
    on the cron line changes, and `test/test_ui_schedule.py` does not read comments. This was checked by reading
    the diff, not by a run on main.

## Contract applicability (AC4), against this diff

The diff changes:
- one instrumented test file;
- a Gradle managed-device declaration;
- the `Makefile` (an optional `ui-narrow` target);
- the root `build.gradle.kts` (a `uiScheduleCheck` task on `check`);
- a new instrumented test (`ChatListFolderMenuNarrowTest`);
- a new stdlib unittest;
- docs and evidence.

`.claude/gate-plan.json` and `.claude/skills/quality-gate/SKILL.md` are identical to the base commit (AC repair
round 2).

It changes none of the boundaries AC4 names:
- **Serialized request/response, decoder/codec, stored/archive format, auth/privacy boundary.** None is touched.
  There is no change under `app/src/main`, `core/` or `contracts/`, and no `contracts/msgr-17-3-android.yaml`
  is declared or needed.
- **Producer receipt.** Unchanged. The producer is `scripts/ci/ui-tests.py` with its policy
  `scripts/ci/ui-policy.json`, uploaded by `claude-quality-gate.yml` as `ui-regression-receipt-<run_attempt>`.
  Its consumers are the board's ui-regression observer and the acceptance steps. None of these three files is in
  the diff. The receipt shape quoted above (run 40179513911) is what the next run produces too.
  `test/test_ui_schedule.py` now pins the upload name, the receipt path and the full-mode selection, so a later
  change to them goes red in `./gradlew check`.
- **Gate plan.** Unchanged. The producer is this repo's `.claude/gate-plan.json`, and its file is byte-identical
  to the base commit. The consumer is the lane's gate engine (`gate_advisory.py --manifest-plan COMMITTED`), which
  builds from the primary checkout's committed plan, so it runs the same `check`, `detekt-fixture` and
  `instrumented` rows as before. The commands those rows run still pass through, with two additions: `check` runs
  one more task (`uiScheduleCheck`), and `instrumented` sees one more test class. Neither adds a phase, a kind, an
  argv or a receipt field.

So the N/A disposition holds against this diff: no boundary AC4 names is changed, and there is no
`contracts/msgr-17-3-android.yaml` to declare. The existing boundary behaviour is checked by the unchanged phases
themselves, by name, in this ticket's Gate.

## Producer proofs (AC1/AC2): pending

None has run yet. They need the pushed repair commit. The exact procedure, the expected observations and where to
record them are in `docs/manual-tests.md` under "MSGR-17.3-ANDROID — AC1" and "MSGR-17.3-ANDROID — AC2". Record
the run URL, `headSha`, the jobs JSON and the receipt JSON here once they are executed.

## Follow-ups outside this repo (not edited here)

- `claude-quality-gate.yml` is `disabled_manually` on GitHub (readback 2026-10-28). Its own `pull_request` and
  `push` triggers therefore do not fire. This is a likely reason PR #61 shipped the red without CI showing it.
  Under `ui-policy.json`, #61's `ui/chatlist/**` change maps to `app.msgr.android.Chat*`, so a focused PR run on
  CI's 320dp emulator would have selected `ChatListFolderMenuTest`. This is inferred from the policy and the
  workflow state, not from a run. Re-enabling it is a repository-setting decision for the owner, not a file change.

- The board registry `impl/ui-regression.json` names `receiptArtifact: ui-regression-receipt`. The gate uploads
  `ui-regression-receipt-<run_attempt>` from the nested `regression / instrumented` (or `full / instrumented`) job,
  and `android-release.yml` is registered with `jobs=['bundle']`. Check that the observer prefix-matches these names
  before trusting silent recovery. If it does not, the fix belongs in gantry `tools/ui-regression`.
- AC1/AC2 producer proofs need a pushed branch: `gh workflow run android-release.yml --ref <branch>` and
  `gh workflow run ui-regression-nightly.yml --ref <branch>`. Those are lane steps after the commit. The implementer
  cannot push or dispatch, and no repo file can stand in for a producer receipt at a commit that does not exist yet.
  AC2's "default-branch schedule configured and enabled" is a repository setting. This diff does not change it
  (no workflow file was touched). Its committed half (cron + dispatch + the full-suite reuse) is pinned by
  `test/test_ui_schedule.py`. Its enabled half was read back as `active` on 2026-10-28
  (`msgr-17-3-android-nightly-config.json`).
