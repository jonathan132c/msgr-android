# MSGR-17.5-ANDROID — implementation evidence

Ticket: UI regression incident `18fc7ff06ba3b94633dc2a83`. The scheduled nightly
[41019905554](https://github.com/jonathan132c/msgr-android/actions/runs/41019905554) (`schedule`, 2026-10-30T07:24:32Z,
head `c917ef3f6670e27c369e6912cd97f0d745ca2702`) failed in `full / instrumented` and in the `full / build` aggregator
that depends on it. `full / checks` passed. The previous nightly, 40835324215 at `36d6c92` (the MSGR-17.3 repair),
was green. Between the two, main gained MSGR-6.4-ANDROID (#71, Add members) and MSGR-11.62 (#70).

## Evidence pulled

Every command went through
`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <forge> --cwd <worktree> --mode read --phase evidence --timeout <s> --resource device -- <command>`.
Artifacts were downloaded outside the repository, to `/tmp/msgr-17-5-41019905554`.

1. `gh run list --repo jonathan132c/msgr-android --workflow ui-regression-nightly.yml -L 15 --json databaseId,event,conclusion,headSha,createdAt,headBranch`:
   41019905554 `failure` at `c917ef3` (2026-10-30), 40835324215 `success` at `36d6c92` (2026-10-29). The earlier reds
   (40649904284 and before) are MSGR-17.3's and MSGR-17.2's incidents.
2. `gh api repos/jonathan132c/msgr-android/actions/runs/41019905554/jobs` (failing steps only):

   ```
   {"conclusion":"failure","name":"full / instrumented","steps":[{"conclusion":"failure","name":"Run reactivecircus/android-emulator-runner@v2"}]}
   {"conclusion":"success","name":"full / checks","steps":[]}
   {"conclusion":"failure","name":"full / build","steps":[{"conclusion":"failure","name":"Every required gate passed"}]}
   ```

3. `gh run download 41019905554 --repo jonathan132c/msgr-android -D /tmp/msgr-17-5-41019905554`: artifacts
   `instrumented-results`, `ui-regression-receipt-1`, `unit-coverage`. The receipt:

   ```
   {"mode": "full", "reason": "explicit-full", "inventoryCount": 94, "head": "c917ef3f6670e27c369e6912cd97f0d745ca2702",
    "dirty": false, "workflowRun": "41019905554", "workflowAttempt": "1", "job": "instrumented",
    "command": ["./gradlew", "connectedDebugAndroidTest", "--console=plain"], "complete": true, "exitCode": 1,
    "executionState": "completed", "environment": {"RUNNER_OS": "Linux", "RUNNER_ARCH": "X64"}}
   ```

   `instrumented-results/connected/debug/index.html`: 456 tests, 1 failure, 0 ignored. The one red, from
   `app.msgr.android.AddMembersScreenTest.html` (device `emulator-5554 - 15`):

   ```
   jonasSelectedUnderRecentChatsIsAlreadyCheckedUnderContacts  failed (0.911s)
   java.lang.AssertionError: Failed to retrieve bounds of the node.
   Reason: Expected exactly '1' node but could not find any node that satisfies: (TestTag = 'add_members_row_05000000-0000-4000-8000-000000000005')
   at app.msgr.android.AddMembersScreenTest.top-u2uoSUM(AddMembersScreenTest.kt:59)
   at app.msgr.android.AddMembersScreenTest.jonasSelectedUnderRecentChatsIsAlreadyCheckedUnderContacts(AddMembersScreenTest.kt:159)
   ```

   `05000000-…-0005` is `AddMembersFixture.AMIR`, the first row of the Contacts tab. Line 159 is the order check
   `listOf(AMIR, BEA, CHEN, JONAS, MARA, PRIYA).map(::top)`. The assertions before it (Jonas on, Mara off, Priya on
   and disabled) had passed, so the rows near the END of Contacts were composed and its first row was not.

## Classification: app defect, made visible by CI's short screen; the test also assumed every row fits

The run is not a runner or infrastructure failure. The emulator booted, the full suite finished (456 tests), the
receipt is `complete` with `executionState` `completed`, and exactly one assertion failed. CI's default emulator is
320x640 at 160dpi (see `msgr-17-3-android.md`), so the screen is 640dp tall.

**App.** `AddMembersScreen` draws both tabs through ONE `PeopleList` call site, so both share one remembered
`LazyListState`. A `LazyListState` keeps its place by the KEY of its first visible item. Under Recent chats the first
row is Mara (key = her aci). In Contacts, Mara is the fifth row, so switching tabs scrolls Contacts to Mara. The scroll
is then clamped to the end of the list. On a 640dp screen the list viewport, below the header, search, chips, tabs and
bottom bar, holds about four 64dp rows (estimated from the `MsgrDimens` tokens, not measured on CI), so the clamp
leaves at least Amir above the viewport. That is what CI saw: no Amir node, while Jonas, Mara and Priya were found.
The user opens Contacts and sees it start partway down, with no sign that contacts are hidden above. On Medium Phone (411x914dp) the whole Contacts
list fits, so the clamp scrolls back to the top. This is why MSGR-6.4's gate on `mediumPhoneApi35` never saw it.

**Test.** `jonasSelectedUnderRecentChatsIsAlreadyCheckedUnderContacts` also measured all six Contacts rows at once.
That needs every row composed together, which is false wherever the list is shorter than six rows. With the app fixed,
the unchanged test is still red on the 320x533dp `narrowPhoneApi35` (item 4 below). So the test needed repair too:
it now checks the same order row by row, at each row's scrolled-to position.

## Repair

| File | Change |
| --- | --- |
| `app/src/main/kotlin/app/msgr/android/ui/group/AddMembersScreen.kt` | The per-tab behavior itself landed on main first (#76, `d6f1fed`: `remember(ui.tab) { LazyListState() }`); this ticket's own copy of that change was dropped when the branch was synced. This diff turns the rule into a named, swappable unit so the gate can prove it against the fork point: `rememberAddMembersListState(tab)` (the per-tab state, unchanged behavior) is the default of the internal `LocalAddMembersListState` composition local, which `PeopleList` reads. The app never provides that local, so production always runs the per-tab rule |
| `app/src/androidTest/.../GroupAddMembersTabScrollTest.kt` (new) | The narrow regression assertion, reproducible on any device. It lays `AddMembersFixture.Content` out 320x640dp (CI's emulator) in a `Box`, picks Jonas under Recent chats and opens Contacts, and checks a precondition loudly: the measured list is shorter than five 64dp rows, so a scroll anchored at Mara would hide Amir. The assertion: Amir exists and his measured top equals the list's top (±1dp). Two methods, both in every gate run, following `ChatListFolderMenuNarrowTest`: `theRegressionAssertionIsRedAgainstTheSharedScrollState` provides the fork point's rule (`c3ea81e`, one `rememberLazyListState()` for both tabs) through `LocalAddMembersListState` and requires the assertion to fail with an `AssertionError` naming Amir's row tag (CI's error). `afterAPickUnderRecentChatsTheContactsTabOpensAtItsFirstContactAndRecentChatsAtItsOwn` runs the app's rule and requires it to pass, and also requires Mara at the top of Recent chats after switching back. Its name matches `ui-policy.json`'s ui/group selector `app.msgr.android.*Group*` |
| `app/src/androidTest/.../AddMembersScreenTest.kt` | Superseded by main's own repair of the same method (scroll to each row, then `IndexForKey` order); main's version is kept. This ticket's version, described next, was dropped at the sync: `jonasSelectedUnderRecentChatsIsAlreadyCheckedUnderContacts` keeps every assertion, at a scroll position where the row is composed. Amir is the first row at the list's top. Each consecutive pair (Amir→Bea→…→Priya) is checked as directly adjacent (`below.top == above.bottom` ±1dp), after `performScrollToKey(above)`. This is stricter than the old "tops are sorted" check. Jonas on + "In your contacts", Mara off, Priya on and disabled. The list's `IndexForKey` gives 0..5 for the six contacts and −1 for Blocked Bob. The footnote is checked after scrolling to it. `assertNoNumbers()` runs at every scroll position, not only the first screen. Nothing is deleted, skipped or loosened |
| `docs/manual-tests.md` | "MSGR-17.5-ANDROID — AC2 (pending)": the nightly canary at the repair commit and the schedule readback |
| `docs/evidence/msgr-17-5-android-nightly-config.json` | The 2026-10-30 `gh api …/actions/workflows` readback (recorded observation) |
| `CLAUDE.md` | Evidence index entry and the Add members test inventory line |
| `app/src/main/kotlin/app/msgr/android/ui/theme/Tokens.kt` → `+ MsgrColors.kt`, `+ MsgrDimens.kt` | Superseded by main, which made the same split (`Colors.kt` + `MsgrDimens.kt`); main's files are kept and this ticket's split was dropped at the sync. Not part of the incident. The gate's engine-owned `file-size` phase scans the whole tree, and `Tokens.kt` was 826 lines at the base commit (an ERROR above 800). `MsgrColors` and `MsgrSwitchColors` moved verbatim to `MsgrColors.kt` (133 lines), and `MsgrDimens` moved verbatim to `MsgrDimens.kt` (659 lines), both in the same package, so every caller is unchanged. `Tokens.kt` (49 lines) keeps `MinTouchTarget`, the alpha constants and `MsgrTheme`. No value changed |

Not touched: `.claude/gate-plan.json`, the quality-gate skill, `scripts/ci/ui-tests.py`, `scripts/ci/ui-policy.json`,
the workflows, `Makefile`, the build scripts. The gate is still exactly `./gradlew build check` plus the trusted plan's
`detekt-fixture` and `instrumented` phases. No new lint or detekt suppression.

## Narrow regression assertion (AC3)

`GroupAddMembersTabScrollTest#afterAPickUnderRecentChatsTheContactsTabOpensAtItsFirstContactAndRecentChatsAtItsOwn`
(green, the per-tab rule) paired with
`GroupAddMembersTabScrollTest#theRegressionAssertionIsRedAgainstTheSharedScrollState` (the same assertion, run against
the fork point's shared state, required to be red).

Before main's #76 landed, the branch base was the fork point, so the pre-fix red could only be shown by reverting the
app (items 2 and 3 below, the implementer's local runs, which no engine receipt records). Main now carries the
behavior, so a red recorded by the lane must come from the gate's own run. The pre-fix rule is therefore swapped in
through `LocalAddMembersListState` in the red method. Both methods run in the trusted plan's `instrumented` phase
(`ui-tests.py --mode full`) at the repair commit, so the lane's receipt for that commit records the red against
the pre-fix rule and the green against the repair. A run where the red half passes fails the gate.

## Commands and results

Device runs used
`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <forge> --cwd <worktree> --mode read --phase <phase> --timeout 5400 --resource device -- <command>`.
Compiles used the same wrapper with `--mode mutate --resource build`.

1. Phase `compile-17-5` failed: a KDoc in the new test contained a glob with `/**`, which opened a nested comment
   ("Unclosed comment"). The wording was fixed. Phase `compile-17-5b`:
   `./gradlew :app:compileDebugAndroidTestKotlin -q` exited 0.
2. **Pre-fix red on the gate device.** Phase `ac3-prefix-red-medium`, with the app at the pre-fix `AddMembersScreen`:
   `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.GroupAddMembersTabScrollTest --console=plain`
   gave:

   ```
   Starting 1 tests on mediumPhoneApi35
   app.msgr.android.GroupAddMembersTabScrollTest > afterAPickUnderRecentChatsTheContactsTabOpensAtItsFirstContactAndRecentChatsAtItsOwn[mediumPhoneApi35] FAILED
   	java.lang.AssertionError: Failed: assertExists.
   	Reason: Expected exactly '1' node but could not find any node that satisfies: (TestTag = 'add_members_row_05000000-0000-4000-8000-000000000005')
   BUILD FAILED in 54s
   ```

   The precondition passed, and the red is the same missing Amir node CI reported. That run had two `row(JONAS).assertIsOn()`
   lines that were later removed (item 5). Both came after the failing line, so the assertion that went red is
   unchanged in the committed test.
3. **CI's red on a real short screen.** Phase `ac3-prefix-red-narrow`, pre-fix app and the original test:
   `make ui-narrow NARROW_UI_CLASS=app.msgr.android.AddMembersScreenTest#jonasSelectedUnderRecentChatsIsAlreadyCheckedUnderContacts`
   (320x533dp `narrowPhoneApi35`):

   ```
   app.msgr.android.AddMembersScreenTest > jonasSelectedUnderRecentChatsIsAlreadyCheckedUnderContacts[narrowPhoneApi35] FAILED
   	java.lang.AssertionError: Failed to assert the following: (ToggleableState = 'On')
   	Reason: Expected exactly '1' node but could not find any node that satisfies: (TestTag = 'add_members_row_0e000000-0000-4000-8000-00000000000e')
   ```

   This is the same cause one line earlier than on CI's taller 640dp screen. The viewport is shorter, so even Jonas
   (Contacts row 4) was scrolled out. Exit 2.
4. Phase `ac3-appfix-oldtest-narrow`: app repaired, original test unchanged, same command. Still red on the same line
   (Jonas missing). Contacts now opens at Amir, and on 533dp Jonas is below the viewport. This proves the test's
   all-rows-on-screen assumption is a second, independent problem. Exit 2.
5. Phase `ac3-postfix-green-narrow`: repaired app and test plus the new test, on `narrowPhoneApi35`. The repaired
   `AddMembersScreenTest` method passed. The new test failed on its own `row(JONAS).assertIsOn()` (Jonas below the
   viewport on 533dp, the same mistake), so those two checks were removed. The selection carrying across tabs is
   already asserted by `AddMembersScreenTest`.
6. **Post-fix green on a short screen.** Phase `ac3-postfix-green-narrow-2`:
   `make ui-narrow NARROW_UI_CLASS=app.msgr.android.AddMembersScreenTest#jonasSelectedUnderRecentChatsIsAlreadyCheckedUnderContacts,app.msgr.android.GroupAddMembersTabScrollTest`
   gave `narrowPhoneApi35 Tests 2/2 completed. (0 skipped) (0 failed)` and `BUILD SUCCESSFUL in 43s`.
7. Full gate: see "Full gate (AC1, local)".
8. 2026-11-03 round, at base `254087b` (main with #76/#77):
   - Phase `compile-17-5c` (`--mode mutate --resource build`): `./gradlew :app:compileDebugAndroidTestKotlin :app:compileDebugUnitTestKotlin -q`
     exited 0.
   - Phase `lint-17-5b` (`--mode mutate --resource device`): `./gradlew :app:detekt :app:ktlintCheck --console=plain`
     gave `BUILD SUCCESSFUL`, exit 0, with `:app:ktlintAndroidTestSourceSetCheck` executed over the new test.
   - Phase `ac3-green-medium-254087b` was stopped by the implementer, with no output recorded, so that the lint
     run could get queue capacity. It has no result. The full gate at this base is the lane's own Gate run.
9. 2026-11-04 round, same base `254087b`:
   - Phase `compile-17-5d` (`--mode mutate --resource build`): `./gradlew :app:compileDebugAndroidTestKotlin :app:compileDebugUnitTestKotlin -q`
     exited 0.
   - Phase `lint-17-5c` (`--mode mutate --resource device`): `./gradlew :app:detekt :app:ktlintCheck --console=plain`
     gave `BUILD SUCCESSFUL in 7s`, exit 0.
   - Phase `ac3-green-medium-254087b-2` (both Add members classes on `mediumPhoneApi35`) never got a queue slot. The
     implementer stopped it while it was still waiting, so it has no result. Neither class has a recorded green at
     this base outside the lane's own Gate run.
10. 2026-11-05 round, at base `73d6655` (main with #87/#88). The staged diff is unchanged from the 2026-11-04 round.
   - Phase `compile-17-5f` (`--mode mutate --resource build`): `./gradlew :app:compileDebugAndroidTestKotlin :app:compileDebugUnitTestKotlin -q`
     exited 0.
   - Phase `lint-17-5e` (`--mode mutate --resource device`): `./gradlew :app:detekt :app:ktlintCheck --console=plain`
     gave `BUILD SUCCESSFUL in 7s`, exit 0.
   - A fresh `gh api …/actions/workflows` readback (phase `evidence`) waited in the queue and was stopped before it ran,
     so that the lint run could get a slot. It has no result. The recorded readback is still the one from 2026-11-03.

## Full gate (AC1, local)

Phase `gate`: the ticket's named wrapper, `make gate UI_TEST_MODE=full`, through the lifecycle wrapper
(`--mode read --phase gate --timeout 7200 --resource device`, lifecycle run `3bdcdeba87fb4bfc90dbd56a8b4d277b`), run
on the final working tree (the repair above). It exited 0. Each of the trusted plan's three phases passed:
- `check`: `./gradlew build check --console=plain` gave `BUILD SUCCESSFUL in 3m 43s`. That covers lint, detekt,
  ktlint over androidTest/main, the :core and :app unit tests, coverageCheck, and `uiScheduleCheck`
  (`test/test_ui_schedule.py`: `Ran 10 tests`, `OK`).
- `detekt-fixture`: `bash scripts/gate/detekt-fixture.sh` gave `OK: detekt fails on the fixture, naming file and line`.
- `instrumented`: `python3 scripts/ci/ui-tests.py --mode full --receipt build/ui-selection.json -- ./gradlew mediumPhoneApi35DebugAndroidTest --console=plain`
  gave `Starting 457 tests on mediumPhoneApi35` … `Finished 457 tests on mediumPhoneApi35`, with
  `0 failed, 0 skipped` throughout, and `BUILD SUCCESSFUL in 9m 48s`. The suite is the whole inventory: 456 tests on CI
  plus the new `GroupAddMembersTabScrollTest`.

Receipt `build/ui-selection.json` (the key fields, verbatim):

```
{"mode": "full", "reason": "explicit-full", "inventoryCount": 95, "head": "c917ef3f6670e27c369e6912cd97f0d745ca2702",
 "dirty": true, "command": ["./gradlew", "mediumPhoneApi35DebugAndroidTest", "--console=plain"], "complete": true,
 "exitCode": 0, "runId": "ea8d88925eb34150b07de835a0314d79", "lifecycleRunId": "3bdcdeba87fb4bfc90dbd56a8b4d277b",
 "executionState": "completed"}
```

`head` is the base commit and `dirty` is true, because the lane makes the repair commit after this phase. This run
proves the repaired tree passes the full gate. The receipt that identifies the repair commit itself (AC1's
`head == <repair-sha>`) is produced by the lane's own Gate run at that commit, not by this one.

## Later nightly runs: different reds, not this incident's cause (pulled 2026-11-03)

The branch now sits on main `254087b`, which already carries the incident's repair (#76, #77). The nightly stayed red
after it, but each red is a different test, and none is the Add members one. Pulled through the lifecycle wrapper
(phase `evidence`, `--mode read --resource device`):

- `gh run list --repo jonathan132c/msgr-android -L 30 --json databaseId,workflowName,event,conclusion,headSha,createdAt,headBranch`:
  nightly 41180307427 at `c917ef3` (red, the incident's commit), 41284482323 at `50a2594` (red), 41406071740 at
  `254087b` (red), and 41595921954 at `d42875d` (`in_progress` at readback). Android Release 41418540351 at `254087b`
  was green.
- `gh api repos/jonathan132c/msgr-android/actions/runs/41406071740/jobs`: `full / checks` success;
  `full / instrumented` failed in `Run reactivecircus/android-emulator-runner@v2`; `full / build` failed in
  `Every required gate passed`.
- `gh run view 41406071740 --log-failed` (at `254087b`): the run stopped at `Tests 224/469 completed`, on
  `app.msgr.android.LinkPreviewRoundTripTest > aGeneratedPreviewIsSentEncryptedAndTheReceivedCardRendersAfterARestart ... java.lang.AssertionError: Assert failed: The component is not displayed!`.
  No `instrumented-results` were uploaded (`No files were found with the provided path: app/build/reports/androidTests/`).
- `gh run view 41284482323 --log-failed` (at `50a2594`): it stopped on
  `app.msgr.android.PrivacySettingsLoadTest > switchesStayDisabledUntilSettingsLoadThenATapIsApplied ... java.lang.ArrayIndexOutOfBoundsException: length=640; index=-41 at androidx.compose.runtime.SlotWriter.moveSlotGapTo(SlotTable.kt:4209)`.

These are two different tests on two nights. Neither is an Add members class. Both runs stopped at the first
failure, so neither log shows whether `AddMembersScreenTest` ran in them. The failure inside the Compose runtime's
slot table points to an intermittent failure, but that is a guess: neither run was reproduced here. Both reds are new failures that need their own investigation. Following the fix-cause rule, this
ticket does not patch them from a cause nobody has seen. Until they are fixed, they can turn AC2's canary red for
reasons unrelated to this repair. That canary stays pending (see below).

Re-read 2026-11-04 (same wrapper, phase `evidence`): nightly 41595921954 at `d42875d` concluded `success`. Nightly
41791907079 at `73d6655` (2026-11-04) is red: `gh api …/runs/41791907079/jobs` gives `full / checks` success,
`full / instrumented` failure (steps `Run reactivecircus/android-emulator-runner@v2` and `Run actions/upload-artifact@v4`),
`full / build` failure. Its `--log-failed` download failed with a network error (`connection reset by peer`), so the
failing test is not known here and no cause is attributed to it. Both commits are on main after this branch's base
`254087b`.

## Producer proofs (AC2): pending

The nightly canary has not run. It needs the pushed repair commit. The procedure, the expected observations and where
to record them are in `docs/manual-tests.md` under "MSGR-17.5-ANDROID — AC2 (pending)". Record the run URL,
`headSha`, the jobs JSON and the receipt JSON here once it has run. The schedule's committed half (cron
`17 7 * * *`, `workflow_dispatch`, the reused gate's full selection and receipt upload) is pinned by
`test/test_ui_schedule.py` in the gate's `check` phase. Its enabled half was read back as `active` on 2026-10-30 and
again on 2026-11-03 (`msgr-17-5-android-nightly-config.json`). That readback is an observation, not a live pass.

## Follow-ups (not edited here)

- `scripts/ci/ui-policy.json` maps `ui/group/**` to `app.msgr.android.*Group*`, which does not select the
  `AddMembers*` classes MSGR-6.4 added. A focused PR run touching `ui/group/AddMembersScreen.kt` would run the new
  `GroupAddMembersTabScrollTest` but not `AddMembersScreenTest`. The file is gantry-managed, so widening the mapping is
  left to its owner.
- The other `AddMembersScreenTest` methods passed on CI's 320x640 emulator. Some measure all of Recent chats' five rows
  at once, so they would not hold on the shorter 320x533 `narrowPhoneApi35`. That device is not a gate or CI target,
  and no run has failed on it, so they were left unchanged.
- `claude-quality-gate.yml` is still `disabled_manually` (readback 2026-10-30), so PR #71 shipped without a CI
  instrumented run on the 320dp emulator. Re-enabling it is the owner's repository-setting decision.
