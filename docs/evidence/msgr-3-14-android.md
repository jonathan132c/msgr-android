# MSGR-3.14-ANDROID — implementation evidence

Ticket: manage chat folders. "Edit folders" on the chip row opens a Chat folders screen, where a folder can be
deleted (with a confirmation and a 5 s undo), renamed and created. The delete and undo logic lives in :core's
`FolderRepository` so that MSGR-3.15-ANDROID can reuse it. Design of record: `design/msgr/Folders.dc.html`.

## What changed

- :core `chatlist/FolderRepository.kt`: `FolderStore` seam, `FolderRepository(store, clock)`, `PendingUndo`,
  `UndoResult` (Restored / Expired / Stopped / NameTaken) and `FolderNameResult`. `InMemoryFolderStore.kt` backs the
  JVM tests.
- :app `db/FolderRows.kt`: the folder SQL. `ConversationDao` adds `folderCounts` and the blocking `…FolderNow`
  functions. Each write is one transaction followed by one change bump. `db/SqlFolderStore.kt` is the `FolderStore`
  over them. No migration was needed, because 0002's `folders(name, position)` already exists.
- :app `ui/chatlist/`: `EditFoldersButton` replaces `NewFolderChip`, `ChatListActions.onNewFolder` became
  `onEditFolders`, and `chat_list_new_folder` was removed. New files: `ChatFoldersRoute`, `ChatFoldersScreen`,
  `FolderSheets` (`DeleteFolderSheet`, `FolderNameSheet`) and `ChatFoldersTags`. `ChatListRoute` drops an in-session
  chip whose folder is gone. `ui/nav/ChatFoldersWiring.kt` adds the `chats/folders` route, which is full screen.
- Deviations from the artboard and ticket:
  - The reorder handle is 44 dp wide, where the artboard draws it 36 dp; the AC requires 44 dp in both dimensions.
    It is drawn and named but has no drag (no task or AC asks for one).
  - The undo "snackbar" is the artboard's in-screen `role=status` bar.
  - The "existing" name sheet did not exist, so `FolderNameSheet` is new.

## Tests

| Test | Layer | Pins |
| --- | --- | --- |
| `FolderRepositoryTest` | :core JVM, pinned clock | AC5: undo at 4,999 ms restores Work at position 0 with the same 6 ids; 5,000 / 5,001 ms refuse (Expired); a second delete or `commit()` stops a window early (Stopped); name rules. AC6: no HTTP/WebSocket seam in the constructor or fields, and no request recorded across delete, undo and expiry |
| `InMemoryFolderStoreContractTest` / `SqlFolderStoreContractTest` | :core JVM / device SQLCipher | the `FolderStoreContractTest` contract: atomic delete, capture and compact; restore at the old position with exactly the captured ids; refusal when the name is taken; rename re-files; create appends |
| `ChatFoldersScreenTest` | instrumented, from "Edit folders" | AC1: nodes, no built-in actions, measured 44 dp. AC2: Cancel writes nothing. AC3: delete un-files the 6 chats, drops the row and chip, shows `Deleted "Work"`. AC4: persisted All. AC5: Undo restores, and expiry hides Undo, on a pinned `FolderUndoClock` |
| `ChatListScreenTest` (updated) | instrumented | "Edit folders" is at least 44 dp; "New folder" is gone |

## Commands and results

Every command went through `python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd
<worktree> --mode mutate --phase implement --timeout <s> --resource build -- <command>`.

1. `./gradlew :core:test --tests 'app.msgr.core.chatlist.*'`: `BUILD SUCCESSFUL`. This covers FolderRepositoryTest,
   InMemoryFolderStoreContractTest and the existing chatlist tests.
2. `./gradlew :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin`: `BUILD SUCCESSFUL`. This
   compiles :app's main, unit-test and androidTest sources, including the new instrumented tests.
3. `./gradlew --continue :core:test --tests 'app.msgr.core.chatlist.*' :app:compileDebugUnitTestKotlin
   :app:compileDebugAndroidTestKotlin :app:lintDebug`, re-run after the final edits: `BUILD SUCCESSFUL`. The
   chatlist tests passed, every :app source set compiled, and lint (warnings as errors) found nothing.

Not run in this implementation step:

- The instrumented suites (`ChatFoldersScreenTest`, `SqlFolderStoreContractTest`, `ChatListScreenTest`). They need a
  device reservation, and the lane's gate and acceptance steps own that.
- The pre-change red for `ChatFoldersScreenTest` on a device. It is red against the base code by construction: no
  node with content description "Edit folders" exists there, and `ChatFoldersTags` / `FolderUndoClock` do not
  compile against it.
- The full `./gradlew build check`, which is the lane's Gate step.
