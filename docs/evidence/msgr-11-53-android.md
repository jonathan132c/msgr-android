# MSGR-11.53-ANDROID — implementation evidence

Ticket: three review nits left from MSGR-3.15-ANDROID (the folder chip menu). Acceptance: each nit is addressed in
the diff or declined in the PR description with a reason, the gate passes, and nothing beyond the nits changes. All
three are addressed; nothing is declined.

## The nits and what changed

| # | Nit | Change |
| --- | --- | --- |
| 1 | The scrim and the TalkBack modality stopped at ChatListScreen's edge, so the "New message" FAB and the tab bar (MsgrShell's Scaffold slots) stayed undimmed and reachable | `ChatListRoute` takes `onFolderMenuChange`. It reports the controller's `dismiss` while `openMenuFolder(ui)` holds (the same rule the screen's scrim uses) and null otherwise, including in `onDispose`. While it is set, `MsgrShell` does not compose the FAB, which sits under the screen's scrim. The tab bar stays composed, so Scaffold's inner padding and the list do not jump. It sits inside `ModalUnderFolderMenu`, in the new `ui/nav/ShellTabBar.kt` next to `ShellTabBar`, the full-screen-route check moved out of `MsgrShell`. That file exists so `MsgrNavHost.kt` stays under detekt's TooManyFunctions and LongMethod limits, and it makes `MsgrTabBar` and `FULL_SCREEN_ROUTES` internal. That wrapper hides it from accessibility and overlays a `MsgrColors.menuScrim` box (`ChatListTags.SHELL_MENU_SCRIM`) whose indication-free tap calls dismiss. A tap on the tab bar closes the menu instead of switching tabs |
| 2 | `FolderMenuLayer` drew `FolderChipMenu` (scrim + card) first and `ChatListUndoBar` after it, so a bar still on screen was drawn over the scrim, undimmed, tappable and TalkBack-reachable | `FolderMenuLayer` and `openMenuFolder` moved to the new `ChatListMenuLayer.kt`, and `ChipLayout` stays in `ChatListScreen.kt`, now internal. `ChatListScreen.kt` drops from 530 to 488 lines. It now emits the bar first, so the scrim is drawn over it and takes its taps. While a menu is open the bar gets `hideFromAccessibility()`, like the rest of the screen behind the scrim |
| 3 | The list's bottom padding while the bar shows was `chatListUndoBottom + undoBarHeight` (a fixed 52dp), but the chat list's bar is `heightIn(min = 52dp)` with `maxLines = 2` | The bar reports its measured height (`onSizeChanged`) to `ChatListScreen`, and the padding is `chatListUndoBottom + measured.coerceAtLeast(undoBarHeight)`. A one-line bar keeps exactly the old padding |

Not changed: the screen scrim's extent, tag and semantics; `FolderUndoBar`'s shared defaults and the Folders screen's
fixed bar and `undoBarReserved`; every token value; the return-to-call banner (top bar), which the nit does not name.

Files: `app/.../ui/chatlist/ChatListScreen.kt`, `app/.../ui/chatlist/ChatListMenuLayer.kt` (new),
`app/.../ui/chatlist/ChatListRoute.kt`, `app/.../ui/chatlist/ChatListTags.kt`, `app/.../ui/nav/MsgrNavHost.kt`,
`app/.../ui/nav/ShellTabBar.kt` (new), `app/src/androidTest/.../ChatListMenuModalityTest.kt` (new),
`app/src/androidTest/.../ChatListUndoBarPaddingTest.kt` (new), `CLAUDE.md`, this file.

## Tests

| Test | Pins |
| --- | --- |
| `ChatListMenuModalityTest.anOpenMenuTakesTheFabAwayAndDimsHidesAndGuardsTheTabBar` | Closed (the boundary): the FAB is shown and no tab is hidden. Open: the FAB node is absent, and all four tabs match `HideFromAccessibility` (on the node or an ancestor). Measured: every tab's bounds lie inside the shell scrim, and there is no undimmed band between the screen scrim and the shell scrim. A tap at "Calls" closes the menu, stays on Chats, and leaves folders, chats, the selected chip and the stored chip unchanged. Closed again: the FAB is back and the tabs are reachable |
| `ChatListMenuModalityTest.anUndoBarUnderAnOpenMenuIsHiddenAndItsUndoTapClosesTheMenuOnly` | Work deleted, with the pinned window open. Family's menu opened. The bar is hidden from accessibility. A tap at Undo's centre closes the menu, and the bar is still shown: the controller drops it synchronously on Undo, so Undo never ran. Work stays deleted. After the menu closes, the bar is reachable and Undo restores Work. The window is held by the pinned `FolderUndoClock`, so this case never depends on the window expiring. The 4,999 / 5,001 ms boundaries in `ChatListFolderMenuTest` remain the expiry proofs |
| `ChatListUndoBarPaddingTest.aTwoLineUndoBarAtALargeFontStillLetsTheLastRowClearIt` | The stateless screen at font scale 1.5 (a `LocalDensity` override; no system setting is touched), with 20 chats and the bar for "Weekend plans with the whole extended family". Premise pin: the bar measures more than 52dp + 1dp, so the check cannot pass vacuously. Then, scrolled to the end, the last row's measured bottom is at or above the bar's top |
| `ChatListUndoBarPaddingTest.atTheDefaultFontTheBarStaysAtFiftyTwoAndTheLastRowStillClearsIt` | The boundary: at the default font the two-line text still fits in 52dp, the bar measures 52dp, and the last row clears it, so the padding is unchanged |

Nit 3's fixture moved during implementation. It was first a third case in `ChatListMenuModalityTest` at the default
font, and its premise pin failed on the pre-fix code: the bar measured 52.19dp, because at the default font size the
two lines fit inside the 52dp minimum. The bar only outgrows 52dp at larger font sizes, so the case moved to the
stateless screen with a font-scale override. This is the font-scale fallback the plan allowed.

## Commands and results

Every command went through
`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode mutate --phase <phase> --timeout <s> --resource <build|device> -- <command>`.

Device runs used the Gradle managed device `mediumPhoneApi35`. Reports are under
`app/build/reports/androidTests/managedDevice/debug/` and `app/build/outputs/androidTest-results/managedDevice/`.

### Pre-fix reds

For these runs the new tests (and the `SHELL_MENU_SCRIM` tag constant, which has no behavior) were in place, and the
production files were the base versions.

1. Phase `compile-11-53` (`--resource build`), post-fix sources:
   `./gradlew :app:compileDebugKotlin :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin --continue`.
   Result: `BUILD SUCCESSFUL`, with `allWarningsAsErrors` on.
2. Phase `nits-11-53-prefix-red` (`--resource device`):
   `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ChatListMenuModalityTest`.
   Result: 3 tests, 3 failed, `BUILD FAILED`, exit 1:
   - `anOpenMenuTakesTheFabAwayAndDimsHidesAndGuardsTheTabBar`: `ComposeTimeoutException: Condition still not
     satisfied after 10000 ms` at line 147, `awaitNoNode(hasContentDescription("New message"))`. The FAB stayed
     composed under the open menu.
   - `anUndoBarUnderAnOpenMenuIsHiddenAndItsUndoTapClosesTheMenuOnly`: `Failed to assert the following:
     ((HideFromAccessibility is defined) || (hasAnyAncestorThat(HideFromAccessibility is defined)))` at line 193. The
     bar stayed reachable under the open menu.
   - The original default-font nit 3 case failed its premise (`undo bar … is 52.19049.dp tall: '…' did not wrap to
     two lines`). That run proves no padding defect. It is what led to the fixture move above.
3. Phase `nit3-11-53-prefix-red` (`--resource device`):
   `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ChatListUndoBarPaddingTest`.
   Result: 2 tests, 1 failed, `BUILD FAILED`, exit 1. `aTwoLineUndoBarAtALargeFontStillLetsTheLastRowClearIt` passed
   its premise: the bar measured 58.67dp. It then failed with `last row DpRect(… top=710.0952.dp, … bottom=778.2857.dp)
   runs under the undo bar DpRect(… top=771.4286.dp, … bottom=830.0952.dp)`, an overlap of 6.9dp. The default-font
   boundary case passed.

### Post-fix

1. Phase `nits-11-53-postfix` (`--resource device`):
   `./gradlew :app:compileDebugUnitTestKotlin :app:ktlintCheck :app:detekt mediumPhoneApi35DebugAndroidTest
   -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ChatListMenuModalityTest,app.msgr.android.ChatListUndoBarPaddingTest,app.msgr.android.ChatListFolderMenuTest,app.msgr.android.FolderChipHapticTest,app.msgr.android.ChatFoldersScreenTest,app.msgr.android.NavShellTest,app.msgr.android.ChatListScreenTest --continue`.
   Result: 46 tests, 0 failed. The style tasks failed, and the build failed on style only:
   - detekt: LongMethod in `ChatListRoute` (61) and `MsgrShell` (62), MatchingDeclarationName on
     `ChatListMenuLayer.kt`, and NoNameShadowing on `{ folderMenuDismiss = it }` inside the NavHost destination.
   - ktlint, in the new test: two body-expression wraps and one multiline-condition wrap.

   The fixes: the route's report moved to a `ReportFolderMenu` composable. The tab bar slot became `ShellTabBar`.
   `ChipLayout` stayed in `ChatListScreen.kt`. The lambda parameter was named. The test lines were rewrapped.
2. Phase `nits-11-53-postfix-b` (`--resource device`), the same command plus `:app:lintDebug`. Result: 46 tests,
   0 failed. ktlint and `lintDebug` passed. detekt reported one remaining issue, TooManyFunctions in `MsgrNavHost.kt`
   (11 functions). That led to moving `ShellTabBar` and `ModalUnderFolderMenu`, unchanged, into `ui/nav/ShellTabBar.kt`.
3. Phase `style-11-53` (`--resource device`), on the final sources:
   `./gradlew :app:ktlintCheck :app:detekt :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin --continue`.
   Result: `BUILD SUCCESSFUL`, exit 0.

The last instrumented run (step 2) ran on sources where `ShellTabBar` and `ModalUnderFolderMenu` were still in
`MsgrNavHost.kt`. The final move changed their file and nothing else: the bodies are byte-identical, and the only
other edits are `MsgrTabBar` and `FULL_SCREEN_ROUTES` going from private to internal. The instrumented tests were not
re-run after that move.

The 46 tests are the 4 new cases plus these regressions, each green: ChatListFolderMenuTest (scrim and card bounds,
dismiss invariants, delete/undo including the bar-above-FAB measurement and the 4,999/5,001 ms boundaries),
FolderChipHapticTest (the screen scrim itself is not hidden), ChatFoldersScreenTest (the Folders screen's own
fixed-bar reservation), NavShellTest and ChatListScreenTest.

The full gate, `./gradlew build check`, is the lane's Gate step and was not run here.
