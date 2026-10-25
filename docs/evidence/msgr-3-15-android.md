# MSGR-3.15-ANDROID — implementation evidence

Ticket: the folder chip menu. A long press on a user folder chip (or TalkBack's "Folder options" action) opens the
FolderMenu artboard's menu — header with the folder name and "N chats", Edit folder, Reorder folders, the destructive
Delete folder — without selecting the chip. Delete goes through MSGR-3.14's confirm sheet and `FolderRepository`, then
the chat list shows 'Deleted "<name>". Chats kept in All.' with a 5 s Undo.

Design of record: `subprojects/boards/MSGR/design/msgr/FolderMenu.dc.html` (read in full). Every visual value it draws
is a named token in `ui/theme/Tokens.kt` (MSGR-3.15 block): the 232dp card with 20dp corners, the 12/16/8 header,
48dp items, the rgba(5,7,8,0.6) scrim (`MsgrColors.menuScrim` — 3.14's `sheetScrim` is 0.7, so it is not reused),
the 4dp accent ring at 45 % (`MsgrColors.chipMenuRing`), the 0.94 / 160ms press, the destructive #FFB199 (`warn`)
and the #1F262A card (`surface2`).

## What changed

| File | Change |
| --- | --- |
| `ui/chatlist/FolderChip.kt` | `selectable()` is replaced by a `detectTapGestures` layer: a tap selects, a long press only opens the menu (a long press never also reports a tap). Tab role, selected state and the click action are set in `semantics`. What `selectable()` also gave every chip is kept by `chipFocus`: `focusable()` for keyboard/D-pad focus, Enter / numpad Enter / D-pad centre / Space selecting on release, and `indication()` over the interaction source the gesture layer emits its presses into (review round 1). User folders get `ChipMenuHooks`: a LongPress haptic on touch open, the animated 0.94 press scale, the ring while open, the "Folder options" custom action, and the drawn pill's root bounds for anchoring. All/Unread get none of these |
| `ui/chatlist/FolderChipMenu.kt` (new) | `FolderChipMenu`: a scrim that leaves the chip row clear (the artboard draws the row above it at z-index 3), labelled "Close folder options". The card hangs 6dp under the pressed chip's measured bounds and is clamped inside the screen's 20dp sides; vertically (`FolderMenuPlacement`, review round 1) it opens above the chip when its measured height does not fit below, and otherwise stays inside the screen. The header leaves the count out while it is unknown (review round 1). `ChatListUndoBar`: the ticket's longer copy (two lines) over 3.14's bar, now the shared internal `FolderUndoBar` (new `ui/chatlist/FolderUndoBar.kt`), with the artboard's `0 8px 24px` shadow as an 8dp elevation (`MsgrDimens.chatListUndoElevation`, review round 1) |
| `ui/chatlist/FolderMenuController.kt` (new) | The route's state and writes. It follows 3.14's `FoldersController`: `FolderRepository(SqlFolderStore(dao))` on `FolderUndoClock`, delete on `MsgrDb.dispatcher` under `NonCancellable`, then `moveSelectedChip(…, null)`. The bar hides on `canUndo`, polled every `UNDO_POLL_MS`. Undo also runs under `NonCancellable` |
| `ui/chatlist/ChatListScreen.kt` | `ChatListUi` gains `folderCounts`, `folderMenu`, `confirmDelete` and `undoName` (all defaulted). New `FolderMenuActions` with a `None` object; `ChatListActions.folderMenu` defaults to `None`. The screen is a `Box`: the list, then the menu layer (with `BackHandler`) and the undo bar, plus 3.14's public `DeleteFolderSheet`. Review round 1: while the menu is open the content behind it is `hideFromAccessibility()`, so TalkBack reaches only the card and the scrim; chip bounds go to a plain map, and only the open menu's chip publishes its bounds as snapshot state, so a scrolling chip row writes no state per frame; `folderCounts` is nullable (null = not read yet) |
| `ui/chatlist/ChatListRoute.kt` | Collects `ConversationDao.folderCounts` only while a folder menu is open (its header is the only reader, so closed, no write re-runs the GROUP BY on the single writer — review round 1). Closing it resets the counts to null, so a menu shows no count until its own first read — neither "0 chats" nor an earlier opening's count. Wires the controller |
| `ui/chatlist/ChatFoldersScreen.kt`, `ui/chatlist/FolderUndoBar.kt` (new) | The Folders screen's undo bar body moves to the internal `FolderUndoBar(text, tag, onUndo, modifier, maxLines)` the chat list reuses (review round 1); the Folders bar keeps its fixed 52dp height and one line |
| `ui/chatlist/ChatFoldersRoute.kt` | `moveSelectedChip` and `UNDO_POLL_MS` go from private to internal so both routes share them. Behavior is unchanged |
| `ui/chatlist/ChatListTags.kt`, `res/values/strings.xml`, `ui/theme/Tokens.kt` | Tags for the menu, scrim, items, bar and chips (`chip(key)`). The artboard's strings. The tokens above |

`:core` is unchanged: `FolderRepository`, `SqlFolderStore` and `FolderStore` are reused as 3.14 shipped them.

### Deviations from the artboard, and why

- **Undo bar position.** The artboard has no FAB and puts the bar 12dp above the tab bar. The shell's "New message"
  FAB sits there, so the bar is lifted above it (`MsgrDimens.chatListUndoBottom` = `fabClearance` + 12dp).
  `deleteFolderRemovesTheChipKeepsTheSixChatsUnderAllAndOffersUndo` measures the bar's bottom against the FAB's top.
- **Scrim extent.** The menu is drawn in the chat list's own layout, not a `Popup`, so the screen, chip and card
  share one coordinate space and the anchoring can be measured. As a result the scrim covers the chat list screen
  but not the shell's tab bar or FAB.
- **Undo window per screen.** As in 3.14, each route owns its `FolderRepository`. An undo window opened on the chat
  list is not offered on the Chat folders screen, and the reverse is also true. The ticket does not ask for a
  cross-screen undo.
- **Haptic for the TalkBack action.** The tick is only for the touch long press. The custom action opens the menu
  without one, because TalkBack gives its own feedback.

## Tests

| Test | AC | Pins |
| --- | --- | --- |
| `ChatListFolderMenuTest.longPressOnWorkOpensItsMenuUnderTheChipWithoutSelectingIt` | AC1 | each of "Work", "6 chats", Edit folder, Reorder folders, Delete folder (tagged) in the card. All stays selected, Work stays unselected, and the stored chip is unchanged. Measured: card top ≥ chip bottom, card left = chip left (±1dp), width 232dp, inside the screen |
| `…aMenuForAChipAtTheRowsRightEdgeIsKeptInsideTheScreen` | AC1 boundary | 6 extra folders. The last one, scrolled to the right edge, would put an unclamped card past the screen; the card's right edge stays ≤ screen − 20dp |
| `…aTapOnFamilySelectsItAndOpensNoMenu` | AC2 (guard) | the persisted chip becomes Family, the semantic selection moves, and there is no menu or scrim |
| `…aLongPressOnAllOrUnreadDoesNothingAndTheyOfferNoFolderOptions` | AC3 + task | a long press on a built-in chip does nothing: no menu, and the shown and stored selection are unchanged — long presses on All and Unread with All selected, then on All with Unread selected. Neither offers "Folder options". A control long press on Work then opens its menu |
| `…aScrimTapClosesTheMenuAndChangesNothingElse`, `…backClosesTheMenuAndChangesNothingElse` | AC4 | each close path in its own test. Folder records, Work's six ids, the four chips, the selection and the stored chip are all unchanged, with no sheet and no bar |
| `…deleteFolderRemovesTheChipKeepsTheSixChatsUnderAllAndOffersUndo` | AC5 | the chip is gone. The exact text 'Deleted "Work". Chats kept in All.' shows with a 44dp Undo above the FAB. The DB holds only Family, and the six chats survive un-filed. All nine rows are listed under All |
| `…undoAtFourThousandNineHundredNinetyNineMillisecondsPutsWorkBackInItsOldPlace` | AC5 | pinned clock at 4,999 ms, then Undo. The records are back to Work 0 / Family 1 with the same ids, and the chip order measured left to right is All, Work, Family, Unread |
| `…atFiveThousandAndOneMillisecondsTheBarHidesAndTheDeletionStands` | AC5 | at 5,001 ms with no tap, the bar hides on the repository's signal and the folder stays deleted |
| `…deletingTheSelectedWorkChipSelectsAndPersistsAll` | AC5 | the stored chip moves to All |
| `…cancelOnTheSheetDeletesNothing` | AC5 | Cancel writes nothing |
| `…talkBacksFolderOptionsActionOpensTheSameMenu` | AC6 | Work has exactly one "Folder options" action. Invoking it shows the same tagged menu nodes, and Work is not selected |
| `…editFolderAndReorderFoldersOpenChatFolders` | task | both items open "Chat folders" |
| `FolderChipHapticTest` (7 tests) | task | through a recording `LocalHapticFeedback` over the stateless screen: one LongPress when the menu opens by touch, none for a tap or a long press on All/Unread, and none for the custom action. `aLongPressOnABuiltInChipSelectsNothingOnRelease` records `onFilterSelect`: long presses on Unread and All call it zero times, and a control tap on Unread calls it once. `everyChipTakesKeyboardFocusAndEnterOrDpadCentreSelectsItWithoutAMenu` (review round 1): Unread and Work take focus, Enter selects Unread and D-pad centre selects Work, with no menu and no tick. `anOpenMenuHidesTheChatListBehindItFromAccessibility` (review round 1): with the menu open the chips and search field sit under a `HideFromAccessibility` node and the card and scrim do not; closed, nothing is hidden. `aCountNotYetReadIsLeftOutOfTheMenuHeader` (review round 1): with `folderCounts = null` the header shows "Work" and no "chat" text |
| `FolderMenuPlacementTest` (JVM, 5 tests) | review round 1 | the card's top: under the chip when it fits (also exactly at the bottom inset), above it when one pixel too tall for below, inside the screen when neither fits, at the top inset when taller than the screen |

The physical buzz, the visible 0.94 scale (a `graphicsLayer` scale moves no semantics bounds), what TalkBack says and
the real-clock undo are covered by the MSGR-3.15 step in `docs/manual-tests.md`.

## Commands and results

Every command went through
`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode read --phase <phase> --timeout <s> --resource device -- <command>`.
Instrumented runs used the Gradle managed device `mediumPhoneApi35` (Medium Phone, API 35, google image). Gradle boots
and tears it down itself. Reports are written to `app/build/reports/androidTests/managedDevice/debug/`.

1. Phase `compile-3-15b`:
   `./gradlew :app:compileDebugKotlin :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin -q`.
   Exit 0 with `allWarningsAsErrors`.
2. Phase `style-3-15`: `./gradlew :app:ktlintCheck :app:detekt --continue`. It reported four findings:
   `MatchingDeclarationName` (FolderMenuAnchor moved to FolderMenuController.kt), two `MaxLineLength`, and one ktlint
   body-expression wrap. All four were fixed. The style tasks were then green in the runs below.
3. Phase `connected-3-15-postfix`: `./gradlew :app:ktlintCheck :app:detekt mediumPhoneApi35DebugAndroidTest
   -Pandroid.testInstrumentationRunnerArguments.class=…ChatListFolderMenuTest,…FolderChipHapticTest,…ChatFoldersScreenTest,…ChatListScreenTest,…ChatListBannerTest,…SqlFolderStoreContractTest --continue`.
   Result: 46 tests, 1 failed. The failure was in `aLongPressOnAllOrUnreadOpensNoMenuAndTheyOfferNoFolderOptions`,
   which asserted that All stays selected: a built-in chip had no long-press branch, so a held press selected it on
   release. The selection lines were removed at the time. Source-readiness review then held that against the task
   ("a long press on a built-in chip does nothing"), so the gesture layer now always installs a long-press branch —
   a no-op on All/Unread, which `detectTapGestures` then reports as no tap — and the renamed
   `aLongPressOnAllOrUnreadDoesNothingAndTheyOfferNoFolderOptions` asserts the unchanged shown and stored selection
   again. That repair has not yet been run on a device here; the lane's gate runs it.
4. Phase `connected-3-15-postfix-c`: `./gradlew :app:ktlintCheck mediumPhoneApi35DebugAndroidTest
   -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ChatListFolderMenuTest,app.msgr.android.FolderChipHapticTest`.
   Result: 16 tests, 0 failed, `BUILD SUCCESSFUL`.
5. Phase `connected-3-15-prefix-red`. The fixed sources were copied aside to the gitignored `build/msgr-3-15/fixed/`.
   `FolderChip.kt`, `ChatListScreen.kt` and `ChatListRoute.kt` were put back to their base content, and
   `FolderChipMenu.kt`, `FolderMenuController.kt` and `FolderChipHapticTest.kt` were removed. A probe
   `ChatListFolderMenuTest` was installed (`build/msgr-3-15/probe/`, text and semantics matchers only). Command:
   `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ChatListFolderMenuTest`.
   Result: 4 tests, 2 failed, `BUILD FAILED`:

   | Probe test | Pre-change result |
   | --- | --- |
   | ac1LongPressOnWorkOpensItsMenu | failed: `ComposeTimeoutException: Condition still not satisfied after 10000 ms` waiting for "Edit folder" after a long click on Work |
   | ac6WorkOffersAFolderOptionsAction | failed: `AssertionError: Work's custom actions expected:<[Folder options]> but was:<[]>` |
   | ac2GuardATapOnFamilySelectsItWithNoMenu | passed, by design: a regression guard for the gesture refactor |
   | ac3GuardALongPressOnAllOrUnreadOpensNoMenu | passed, by design: a guard against wiring the menu to every chip |

   AC4 and AC5 have no pre-change form of their own: nothing could open the menu, so the AC1 red is their red. The
   fixed files were then copied back.
6. Phase `connected-3-15-final`, on the restored sources: `./gradlew :app:compileDebugUnitTestKotlin :app:ktlintCheck
   :app:detekt :app:lintDebug mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=<the six
   classes of step 3> --continue`. `:app:compileDebugKotlin` was FROM-CACHE under the key of the tested sources,
   which shows the restore is byte-identical. ktlint, detekt and `lintDebug` (warnings as errors) passed, and so did
   the unit-test compile. Instrumented result: 46 tests, 1 failed.
   `ChatListScreenTest.aDebugBuildOpensADirectConversationFromAnAci` timed out. That test types an ACI into the New
   message sheet and touches no chip or folder code, and it passed against the same sources in step 3. It is recorded
   here as an unrelated timing flake. Two re-runs of `ChatListScreenTest` alone were deferred by the device queue
   (`waiting-for-capacity`, exit 125) before they started, so the flake is unconfirmed by a rerun.

The full gate, `./gradlew build check`, is the lane's Gate step and was not run here.
