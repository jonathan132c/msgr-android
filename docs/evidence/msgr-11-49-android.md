# MSGR-11.49-ANDROID — implementation evidence

Ticket: four review nits left from MSGR-3.14-ANDROID (Chat folders). Acceptance: each nit is addressed in the diff or
declined with a reason, the gate passes, and nothing beyond the nits changes.

## The nits and what changed

| # | Nit | Change |
| --- | --- | --- |
| 1 | `FolderRepository.canUndo` is polled on the main thread, but it waited on the lock that `delete()` / `undo()` hold for their whole SQLCipher transaction | `open` is `@Volatile` and `canUndo` no longer takes the lock. `delete`, `undo` and `commit` stay serialized on it. Both writers clear `open` before their store call, so a poll during a write answers `false`, the same answer the locked version gave once it got the lock. `undo()` still checks the window again under the lock |
| 2 | The undo bar was the last child of the scrolling column, so with enough folders it was below the fold | `ChatFoldersScreen` is now a `Box` (tagged `ChatFoldersTags.SCREEN`). The scroll column holds header, intro, card and Create folder. The `UndoBar` is aligned `BottomCenter` outside it, with a 16dp bottom inset (`MsgrDimens.undoBarBottomInset`). The shell's Scaffold already pads the system bars, so there is no extra inset handling. While the bar shows, the column ends with `MsgrDimens.undoBarReserved` (bar + inset + one gap), so Create folder is never covered. The bar's tag, polite live region, 44dp Undo and tokens are unchanged |
| 3 | The name-sheet refusal (Blank / Taken) was a detached `Text` under the field: not tied to it, not announced | `FolderNameSheet` passes it as the `OutlinedTextField`'s `isError` + `supportingText`, sets the field's `error(...)` semantics, and gives the supporting text a polite live region. The detached `Text` is gone, and `FolderNameSheet`'s signature is unchanged (MSGR-3.15 reuses it) |
| 4 | The intro said "Drag to reorder." and every row had a focusable 44dp "Reorder <name>" node, but no drag exists | The fix stops offering the drag. Drag-to-reorder itself is **declined**: MSGR-3.14 has no task or criterion for it, and this ticket's AC2 rules out behavior beyond the nits. `folders_intro` now reads "Deleting a folder never deletes the chats in it.", and the unused `folders_reorder` string is removed (lint `UnusedResources` runs with warnings as errors). The glyph stays drawn in its 44dp slot so the row keeps the artboard's layout, but `clearAndSetSemantics {}` leaves it with no accessibility node, name or focus. MSGR-3.14's recorded deviation ("drawn and named but has no drag") is resolved this way |

Files: `core/.../chatlist/FolderRepository.kt`, `app/.../ui/chatlist/ChatFoldersScreen.kt`,
`app/.../ui/chatlist/FolderSheets.kt`, `app/.../ui/theme/Tokens.kt` (two new undo-bar dimensions),
`app/src/main/res/values/strings.xml` (there are no translated `values-*` directories), and the tests below.

## Tests

| Test | Layer | Pins |
| --- | --- | --- |
| `FolderRepositoryTest.canUndo answers while a delete still holds the store` | :core JVM | `GatedFolderStore` parks `deleteFolder` on a latch, so the writer holds the repository lock inside its store call. `canUndo` on another thread must answer within 10 s while the store is still held. It answers `false`, because the first window was superseded |
| `FolderRepositoryTest.canUndo answers while an undo still holds the store` | :core JVM | the same for `restoreFolder`. The answer is `false`, and the released undo is `Restored` with Work's six chats |
| `ChatFoldersScreenTest.theUndoBarIsOnScreenWithoutScrollingWhenFoldersOverflowTheViewport` | instrumented | 20 extra folders through `ConversationDao.createFolderNow`, then Delete Work with no `performScrollTo`. The bar `assertIsDisplayed`, its measured `getBoundsInRoot` lies inside the screen node at its full 52dp, and Undo is 44dp. After a ScrollBy to the column's end, Create folder's bottom is above the bar's top |
| `ChatFoldersScreenTest.aRefusedNameIsTheFieldsOwnAnnouncedError` | instrumented | a blank Save in Create folder. `NAME_FIELD` carries `SemanticsProperties.Error`. "Enter a name for the folder" is a displayed descendant of the field with `LiveRegion = Polite`. No folder is written |
| `ChatFoldersScreenTest.nothingOffersADragToReorderThatDoesNothing` | instrumented | the intro has no "Drag to reorder", no node (merged or unmerged) has a "Reorder" description, and each user row has exactly two click actions (Edit, Delete) |
| `ChatFoldersScreenTest.editFoldersShowsEveryRowAndOnlyUserFoldersHaveActionsAtFortyFourDp` (updated) | instrumented | the "Reorder <name>" entries leave the measured 44dp action list, because they are no longer actions. Every other assertion is unchanged |

The other `FolderRepositoryTest` cases and the other five `ChatFoldersScreenTest` cases are not edited. Those cases
pin: one window at a time, Expired vs Stopped, the exclusive 5,000 ms deadline, the no-network structural check,
Cancel writes nothing, delete un-files the six chats, the selected chip persisted as All, undo at 4,999 ms, and expiry
hiding the bar on the repository's own signal under the pinned `FolderUndoClock`.

## Commands and results

Every command went through
`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode read --phase <phase> --timeout <s> --resource <build|device> -- <command>`.
Device runs used the Gradle managed device `mediumPhoneApi35` (Medium Phone, API 35, google image), which Gradle boots
and tears down itself.

### Nit 1, JVM

1. Phase `nit1-prefix-red`. The two new tests were in place, and `FolderRepository` was unchanged:
   `./gradlew :core:test --tests app.msgr.core.chatlist.FolderRepositoryTest`. Result: 12 tests, 2 failed, Gradle
   exit 1. Both new tests failed with
   `AssertionFailedError: canUndo did not answer within 10 s while the store held the write`. The other 10 passed.
2. Phase `nit1-postfix`, after the fix:
   `./gradlew :core:test --tests app.msgr.core.chatlist.FolderRepositoryTest --tests app.msgr.core.chatlist.InMemoryFolderStoreContractTest`.
   Result: `BUILD SUCCESSFUL`.

### Nits 2–4, instrumented

Both runs used the same command:

```
./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ChatFoldersScreenTest
```

1. Phase `connected-folders-postfix`, with the fixed code. Result: 9 tests, 0 failed, `BUILD SUCCESSFUL`, lifecycle
   exit 0.
2. Phase `connected-folders-prefix-red`. The fixed `ChatFoldersScreen.kt`, `FolderSheets.kt` and `strings.xml` were
   copied aside to the gitignored `build/msgr-11-49/`. Their production code was then put back to the base version
   (scrolling column with the bar as its last child, the detached refusal `Text`, the named reorder handle, and the
   old intro and `folders_reorder`), and the new tests were left in place. Result: 9 tests, 3 failed, `BUILD FAILED`,
   Gradle exit 1:

   | Test | Pre-fix result |
   | --- | --- |
   | theUndoBarIsOnScreenWithoutScrollingWhenFoldersOverflowTheViewport | failed: `AssertionError: Assert failed: The component is not displayed!` (the bar, below the fold) |
   | aRefusedNameIsTheFieldsOwnAnnouncedError | failed: `AssertionError: Failed to assert the following: (Error is defined)` on `NAME_FIELD` |
   | nothingOffersADragToReorderThatDoesNothing | failed: `ComposeTimeoutException` waiting for the drag-free intro "Deleting a folder never deletes the chats in it." (the base intro still begins "Drag to reorder.") |
   | the six existing tests, incl. the updated 44dp one | passed |

   The fixed files were then copied back. Phase `lint-core-11-49` ran
   `./gradlew :core:test :app:compileDebugAndroidTestKotlin :app:lintDebug`, and `:app:compileDebugKotlin` came
   FROM-CACHE with the post-fix run's key, which shows the restored sources are the same as the ones tested. Its
   result: `BUILD SUCCESSFUL` (every :core test, and lint with warnings as errors, so the removed `folders_reorder`
   leaves no unused or missing resource).

The bar's announcement is asserted structurally: the live region and the error semantics. TalkBack's spoken output is
not observable from a test. The bottom inset was not checked by eye on a gesture-navigation device. It relies on the
shell Scaffold's `contentWindowInsets` (MsgrNavHost), which already pads the system bars for `chats/folders`.

### Compile and static checks

- Phase `compile-11-49`, with `--resource build`:
  `./gradlew :core:compileTestKotlin :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin`.
  Result: `BUILD SUCCESSFUL`, with `allWarningsAsErrors` on.
- Phase `style-11-49`, with `--resource device`:
  `./gradlew :core:ktlintCheck :app:ktlintCheck :core:detekt :app:detekt`. Result: one `MaxLineLength` in the new
  test, which was wrapped. Re-run in phase `style-11-49b`: `BUILD SUCCESSFUL`.

The full gate, `./gradlew build check`, is the lane's Gate step and was not run here.
