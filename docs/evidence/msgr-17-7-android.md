# MSGR-17.7-ANDROID — implementation evidence

Ticket: UI regression incident `9094a759bae5c195fa7ac747`. The scheduled Android Release run
[41031314070](https://github.com/jonathan132c/msgr-android/actions/runs/41031314070) (`schedule`, 2026-10-30, head
`c917ef3f6670e27c369e6912cd97f0d745ca2702`, the MSGR-11.62 merge) failed in `regression / instrumented` and in the
`regression / build` aggregator that depends on it. `regression / checks` passed, and `bundle` was skipped. The
nightly at the same commit, [41019905554](https://github.com/jonathan132c/msgr-android/actions/runs/41019905554),
failed the same way. The day before, both were green at `36d6c92` (MSGR-17.3's repair: Android Release 40847404212,
nightly 40835324215). Between the two, main took `c3ea81e` (MSGR-6.4, Add members, #71) and `c917ef3`
(MSGR-11.62, #70). This worktree's base is `c917ef3`.

## Evidence pulled

Every command went through
`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode read --phase evidence --timeout <s> --resource device -- <command>`.

1. `gh run list --repo jonathan132c/msgr-android --workflow android-release.yml -L 12 --json databaseId,headSha,event,conclusion,createdAt,url,headBranch`
   and `gh run list --repo jonathan132c/msgr-android -L 15 ...`: the reds and greens above.
2. `gh api repos/jonathan132c/msgr-android/actions/runs/41031314070/jobs`. Failing steps:
   - `regression / instrumented`: `Run reactivecircus/android-emulator-runner@v2`, conclusion failure.
   - `regression / build`: `Every required gate passed`, conclusion failure. It is downstream only:
     `AssertionError: {'checks': {'result': 'success', 'outputs': {}}, 'instrumented': {'result': 'failure', 'outputs': {}}}`.
   - `bundle`: skipped (it needs `regression`).
3. `gh run view 41031314070 --repo jonathan132c/msgr-android --log-failed`:
   - The emulator booted (`Emulator booted.` at 09:11:56), `androidboot.qemu.skin=320x640`,
     `Setting display: 0 configuration to: 320x640, dpi: 160x160`. The screen is **320x640dp**.
   - `Starting 456 tests on emulator-5554 - 15` … `Finished 456 tests`, `There was 2 failure(s)`, and the receipt
     `ui-regression-receipt-1` was uploaded. Not a runner refusal, an emulator failure or an artifact failure: a
     content red.
   - Red 1:

     ```
     app.msgr.android.AddMembersScreenTest > jonasSelectedUnderRecentChatsIsAlreadyCheckedUnderContacts[emulator-5554 - 15] FAILED
     java.lang.AssertionError: Failed to retrieve bounds of the node.
     Reason: Expected exactly '1' node but could not find any node that satisfies: (TestTag = 'add_members_row_05000000-0000-4000-8000-000000000005')
     ```

   - Red 2:

     ```
     app.msgr.android.LinkPreviewRoundTripTest > aGeneratedPreviewIsSentEncryptedAndTheReceivedCardRendersAfterARestart[emulator-5554 - 15] FAILED
     java.lang.AssertionError: Assert failed: The component is not displayed!
     at androidx.compose.ui.test.AssertionsKt.assertIsDisplayed(Assertions.kt:34)
     ```
4. `gh run view 41019905554 --repo jonathan132c/msgr-android --log-failed` (nightly, same commit, same 320x640
   emulator): `Finished 456 tests`, `There was 1 failure(s)` — red 1 only, the same text byte for byte.
   `LinkPreviewRoundTripTest` passed there.
5. `gh run download 41031314070 --repo jonathan132c/msgr-android -D /tmp/msgr-17-7-41031314070` (outside the repo,
   never committed). The HTML reports give the lines:
   - red 1 at `AddMembersScreenTest.kt:59` (`top`), called from `:159`
     (`val order = listOf(AMIR, BEA, CHEN, JONAS, MARA, PRIYA).map(::top)`); `05000000-…` is `AddMembersFixture.AMIR`.
   - red 2 at `LinkPreviewRoundTripTest.kt:196`: the body text `assertIsDisplayed()` after the card assertions.

## Classification

**Red 1: app defect (shared list scroll state across tabs), exposed by CI's short screen.** `AddMembersScreen`'s
`PeopleList` was one `LazyColumn` with one remembered `LazyListState` for both tabs, and keyed items. A LazyColumn
keeps its first visible item in place **by key** when its items change. With Jonas selected, the chips row takes
56dp, Recent chats shows Mara first, and switching to Contacts (Amir, Bea, Chen, Jonas, Mara, Priya, footnote)
re-anchors the list at Mara (index 4), clamped to the end of the content. On 320x640dp the list viewport is about
four rows, so Amir and Bea are scrolled out and not composed: Amir has no node, which is exactly CI's
`Failed to retrieve bounds ... add_members_row_05000000-...`. On Medium Phone (411x914dp), where MSGR-6.4 was
verified, all six rows fit, the clamp brings the offset back to 0, and the red cannot show. A user with more
contacts than fit sees it on any phone: Contacts opens in the middle of the list. The test was right to expect Amir
at the top; it was not right to expect all six rows composed at once on any screen (after the repair, Priya is below
the fold on 320x640), so it also gets scroll-aware row access.

**Red 2: test defect (intermittent), not reproduced locally.** Line 196 asserts the message body is displayed after
`scrollListToNode` brought the message row into view and the card's thumbnail loaded. The body sits ABOVE the
card in `MessageBubble`; the row grows when the thumbnail arrives, so on a short viewport the card can be in view and
the body not. It passed in nightly 41019905554 at the same commit and in every run at `36d6c92`, so it depends on
timing (when the thumbnail arrives relative to the scroll). This classification is a best reading of the code and
the one CI failure: no local run has reproduced it (see "Commands and results").

Neither red touches the runner, the release configuration or the bundle job: `regression / checks` passed, the
emulator booted, the receipt is complete, and `bundle` was skipped only because `regression` failed.

## Repair

| File | Change |
| --- | --- |
| `app/src/main/kotlin/app/msgr/android/ui/group/AddMembersScreen.kt` | `PeopleList` is wrapped in `key(ui.tab)`, so each tab gets its own fresh `LazyListState` and opens at its top. KDoc states why. No other behavior changes: selection, search, the footnote and the rows are the same |
| `app/src/androidTest/.../AddMembersScreenTest.kt` | Every assertion is kept. `jonasSelectedUnderRecentChatsIsAlreadyCheckedUnderContacts` gains the regression check (Amir's measured top == the list's measured top, ±1dp) right after the tab switch. Rows that can be below the fold on a short screen are scrolled into view first (`shown`). The two top-to-bottom order checks (`recentChats…` and `jonas…`) check order by the LazyColumn's own keys (`SemanticsProperties.IndexForKey`, so off-screen rows count) and by measured tops among the composed rows (at least two required). The footnote is scrolled to before its `assertExists` |
| `app/src/androidTest/.../GroupAddMembersNarrowTest.kt` (new) | The narrow regression assertion as an engine-run test: the stateless screen over `AddMembersFixture` laid out 320x640dp (CI's emulator) inside a `Box` on any device. Loud preconditions: the layout is 320x640dp, and the Contacts list is shorter than six rows (otherwise it would not discriminate). Then measured: Recent chats has Mara at the list top after selecting Jonas; Contacts opens with Amir at the list top and Bea a row below; after scrolling Contacts to Priya, Recent chats reopens with Mara at the top. The name matches `ui-policy.json`'s `app.msgr.android.*Group*` (the selector for `ui/group/**`, which this diff changes) |
| `app/src/androidTest/.../LinkPreviewRoundTripTest.kt` | Line 196's body assertion first brings the body text itself into view (`performScrollTo()`), then asserts `assertIsDisplayed()` as before. The card assertions and every other check are unchanged |

The signal is kept: no test is deleted, skipped or softened. The gate is still exactly `./gradlew build check`.
Not touched: `.claude/gate-plan.json`, `.claude/skills/quality-gate/SKILL.md`, the workflows, and the
gantry-generated `scripts/ci/ui-tests.py`, `scripts/ci/ui-policy.json`, `ui-regression-nightly.yml`.

## Narrow regression assertion (AC3)

The assertion: after a selection in Recent chats, Contacts opens with Amir's row at the list's measured top, on a
320x640dp screen.

- **Pre-fix red.** CI runs 41031314070 and 41019905554 (quoted above). Locally, before any edit, on the 320dp
  managed device `narrowPhoneApi35` (Nexus One, 320x533dp): item 2 below.
- **Pre-fix red of the carrier.** Item 6: `GroupAddMembersNarrowTest` (and the repaired class test) against the
  reverted screen fail with CI's exact `add_members_row_05000000-...` text.
- **Post-fix green.** Items 5 and 7: the same tests pass at the committed content.
- **Engine-run carrier.** `GroupAddMembersNarrowTest#onA320x640dpScreenEachTabOpensAtItsTopAfterASelectionShrinksTheList`,
  in the gate's `instrumented` phase on `mediumPhoneApi35`. It lays out 320x640dp itself, so it still discriminates
  at 411x914dp.

## Commands and results

Every command went through the lifecycle wrapper above, with the phase named.

1. Phase `evidence`: the `gh` and `git log` calls in "Evidence pulled". `git log --oneline -12 HEAD origin/main`:
   `HEAD` == `origin/main` == `c917ef3`.
2. Phase `ac3-prefix-red` (`--resource device`), before any edit:
   `./gradlew narrowPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.AddMembersScreenTest#jonasSelectedUnderRecentChatsIsAlreadyCheckedUnderContacts --console=plain`.
   Result: `Starting 1 tests on narrowPhoneApi35_0`,
   `AddMembersScreenTest > jonasSelectedUnderRecentChatsIsAlreadyCheckedUnderContacts[narrowPhoneApi35_0] FAILED`,
   `java.lang.AssertionError: Failed to assert the following: (ToggleableState = 'On')`,
   `Reason: Expected exactly '1' node but could not find any node that satisfies: (TestTag = 'add_members_row_0e000000-0000-4000-8000-00000000000e')`,
   `BUILD FAILED`, exit 1. Same cause on a shorter screen (533dp): the list is scrolled even further, so already
   Jonas (line 155, before CI's line 159) has no node.
3. Phases `compile-17-7` and `compile-17-7b` (`--resource build`,
   `./gradlew :app:compileDebugAndroidTestKotlin :app:compileDebugUnitTestKotlin -q`): both deferred,
   `waiting-for-capacity: queue deadline reached; no command started`, exit 125.
4. Phase `ac3-green` (`--resource device`):
   `./gradlew :app:compileDebugUnitTestKotlin narrowPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.AddMembersScreenTest,app.msgr.android.GroupAddMembersNarrowTest --console=plain`.
   `:app:compileDebugKotlin`, `:app:compileDebugAndroidTestKotlin` and `:app:compileDebugUnitTestKotlin` executed
   under `allWarningsAsErrors` without error. 7 tests: the six `AddMembersScreenTest` tests passed on 320x533dp.
   The carrier failed on its own precondition:
   `screen DpRect(left=0.0.dp, top=0.0.dp, right=320.0.dp, bottom=533.3333.dp) is not 320.0x640.0dp`, because a
   plain `size` is clamped by the shorter window. The carrier now uses `wrapContentSize(TopStart, unbounded = true)`
   + `requiredSize`, so it is 320x640dp on any window. Exit 1.
5. Phase `ac3-green-2`: `./gradlew narrowPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.GroupAddMembersNarrowTest --console=plain`.
   `Starting 1 tests` → `Finished 1 tests`, `BUILD SUCCESSFUL`, exit 0. **Post-fix green of the carrier.**
6. Phase `ac3-prefix-red-replay`: the repair was temporarily reverted in `AddMembersScreen.kt` (`= key(ui.tab) {`
   back to `{`, and the `key` import removed so `allWarningsAsErrors` compiles), then
   `./gradlew narrowPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.GroupAddMembersNarrowTest,app.msgr.android.AddMembersScreenTest#jonasSelectedUnderRecentChatsIsAlreadyCheckedUnderContacts --console=plain`.
   Both FAILED with CI's text byte for byte:
   `java.lang.AssertionError: Failed to retrieve bounds of the node.`
   `Reason: Expected exactly '1' node but could not find any node that satisfies: (TestTag = 'add_members_row_05000000-0000-4000-8000-000000000005')`.
   `There was 2 failure(s)`, `BUILD FAILED`, exit 1. **Pre-fix red of AC3**, on the carrier (320x640dp) and the
   repaired class test. The repair was then restored.
7. Phase `ac3-green-3`, at the restored content (`:app:compileDebugKotlin FROM-CACHE`: the same source hash as
   item 5's build):
   `./gradlew narrowPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.GroupAddMembersNarrowTest,app.msgr.android.AddMembersScreenTest,app.msgr.android.LinkPreviewRoundTripTest --console=plain`.
   `Starting 10 tests` → `10/10 completed. (0 skipped) (0 failed)`, `BUILD SUCCESSFUL`, exit 0. This includes both
   `LinkPreviewRoundTripTest` tests on 320x533dp. Red 2 was never reproduced locally, so this green does not prove
   its repair. It only shows the changed assertion still passes.
8. Phase `schedule-test` (`--resource device`; `--resource build` refused the interpreter):
   `python3 -m unittest discover -s test -p test_ui_schedule.py -v` → `Ran 10 tests`, `OK`, exit 0.
9. Phase `evidence-readback` deferred (exit 125). Phase `evidence-readback-2`:
   `gh api repos/jonathan132c/msgr-android/actions/workflows --jq '[.workflows[] | {id,name,path,state}]'` →
   `android-release.yml` and `ui-regression-nightly.yml` `active`, `claude-quality-gate.yml` `disabled_manually`.
   Recorded in `msgr-17-7-android-nightly-config.json`.

Not run here: the full gate (`./gradlew build check`, `detekt-fixture.sh`, the focused `mediumPhoneApi35` instrumented
phase). The lane's Gate step owns that. In that phase the carrier is selected by `ui-policy.json`'s `*Group*` for the
changed `ui/group/AddMembersScreen.kt`, and the changed test files as themselves. Confirm the selection in
`build/ui-selection.json`.

## Contract applicability, against this diff

The diff changes:
- one `:app` composable (`PeopleList`'s scroll state);
- three instrumented test files, one of them new;
- docs and evidence.

None of these changes a serialized request/response, codec, stored format or auth/privacy boundary. No producer
receipt or gate plan changes either: `scripts/ci/ui-tests.py`, `ui-policy.json`, the workflows and
`.claude/gate-plan.json` are untouched. No `contracts/msgr-17-7-android.yaml` is declared or needed.

## Producer proofs (AC1/AC2): pending

None has run yet. They need the pushed repair commit. The procedure, the expected observations and where to record
them are in `docs/manual-tests.md` under "MSGR-17.7-ANDROID — AC1" and "MSGR-17.7-ANDROID — AC2". Record the run
URL, `headSha`, the jobs JSON and the receipt JSON here once they have been executed. AC2's committed half (schedule
configured) is pinned by `test/test_ui_schedule.py` in every `./gradlew check`. Its enabled half was read back
`active` on 2026-10-30. That readback is not the canary.

## Follow-ups outside this repo (not edited here)

- `claude-quality-gate.yml` is still `disabled_manually`, so PR #71 (MSGR-6.4) merged without a PR run. Its focused
  selection would have run `AddMembersScreenTest` (a changed test file) on CI's 320x640 emulator and shown red 1.
  Re-enabling it is the owner's repository-setting decision.
- Red 2 (`LinkPreviewRoundTripTest:196`) is intermittent and repaired on best reading. If it recurs after this
  merge, rerun `bash test/flake_hunt.sh` against the class on `narrowPhoneApi35`.
