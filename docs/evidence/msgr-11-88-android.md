# MSGR-11.88-ANDROID — implementation evidence

Fast follow: one review nit from MSGR-3.20-ANDROID. "Deleting Note to Self from the chat list is undone on the next
launch, because every runtime build re-seeds it: Messaging.build now calls db.conversations.selfConversationNow(selfAci)
every time it builds a runtime. When no kind-self …" The ticket text is cut off at that point, and it cites
`Messaging.kt:803`, but the file has 559 lines. The seed it describes is `Messaging.kt:145-149`. This change fixes the
behavior the nit reproduces: a deletion now persists. The ticket does not say how the reviewer wanted it fixed, so the
mechanism below is an interpretation. The PR description states that.

## Cause (read from the source at HEAD 73d66554)

- The chat list's long-press Delete calls `DaoRowActions.delete` → `ConversationDao.delete(id)`. That was a bare
  `DELETE FROM conversations WHERE id = ?`, and it recorded nothing.
- `Messaging.build` (`Messaging.kt:147-149`) calls `selfConversationNow(selfAci)` on every runtime build. It creates a
  kind-self row whenever none exists. ChatListRoute asks for the runtime on every composition of the Chats tab, and a
  reopened msgr.db (a new process) always builds a new runtime. So after a deletion, the next launch created the row
  again.

## Change

- :core `SettingKeys.NOTE_TO_SELF_DELETED` (`note_to_self_deleted`). It lives in msgr.db's settings table, which
  migration 0003 created, so no migration is needed. The value is the aci whose Note to Self the user deleted, and ""
  (or no row) means none.
- `ConversationDao.delete`: when the row is kind-self, the key is written in the same transaction as the DELETE. The
  write goes through `SettingsDao.putNow`, which `MsgrDb` wires in as `ConversationDao.putSetting`, so SettingsDao
  stays the table's only writer and its `values` Flow re-reads.
- `ConversationDao.seedSelfConversationNow(selfAci)`: the runtime's seed. It returns the existing kind-self row, and
  still adopts a peerless one even when the key is set. With no row and the key set, it returns null and creates
  nothing. `Messaging.build` now calls it.
- `selfConversationNow` stays the explicit-intent creator. When it creates a row, it clears the key.
  `directConversationNow` for the deleted aci recreates the kind-self row through it, rather than creating a direct row
  whose peer is the own aci. Both a sentSync naming the own aci (`MessageReceiver.onSentSync` →
  `directConversation(destinationAci)`) and a New-message open of the own account (`createOrOpenDirect`) take that
  path.

Unchanged: the schema, the wire format and contracts, the manifest and permissions, and dependencies. `importNow` and
`isEmptyNow` are untouched. A restore still lands an archived Note to Self, and an untouched seeded row still counts as
empty.

## Pre-fix red (the new test, production code at HEAD 73d66554)

`NoteToSelfFlowTest.aNoteToSelfDeletedFromTheChatListStaysDeletedAfterARelaunch` was added using only existing APIs.
It launches MainActivity and waits for the Note to Self row, then deletes it through the row's long-press menu ("Delete"
→ DaoRowActions.delete) and waits until the stored row is gone. It then calls closeMsgrDb() and relaunches. After the
relaunch it calls `runBlocking { Messaging.get(context) }`, which returns only once the runtime for the reopened msgr.db
is built, seed included. Only then does it assert that no kind-self row exists and that no "Note to Self" node is
shown. Absence is never asserted at an arbitrary moment.

```
python3 <kit>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode mutate \
  --phase note-to-self-delete-red --timeout 3600 --resource device -- ./gradlew :app:mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.NoteToSelfFlowTest#aNoteToSelfDeletedFromTheChatListStaysDeletedAfterARelaunch
# :app:compileDebugKotlin FROM-CACHE (HEAD's production classes; no production file was edited before it ran)
# Starting 1 tests on mediumPhoneApi35
# NoteToSelfFlowTest > aNoteToSelfDeletedFromTheChatListStaysDeletedAfterARelaunch[mediumPhoneApi35] FAILED
#   java.lang.AssertionError: kind-self rows after the relaunch: [ConversationRow(id=31b8fe95-…)] expected:<0> but was:<1>
# mediumPhoneApi35 Tests 1/1 completed. (0 skipped) (1 failed)
```

The delete itself worked: the wait for the stored row to disappear passed. The relaunch's runtime build then created a
new kind-self row with a new id. That is the nit, reproduced.

## Post-fix

New DAO cases in `NoteToSelfFlowTest`:

- `deletingNoteToSelfStopsTheSeedUntilItIsExplicitlyRecreated`: deleting another chat records no marker. Deleting Note
  to Self records the own aci. The seed then returns null and leaves no kind-self row. An explicit
  `selfConversationNow` recreates the row and clears the marker to "", and the seed then returns that row.
- `theSeedStillAdoptsAPeerlessRowAfterADeletion`: with the marker set, a peerless kind-self row is still adopted and
  given the own aci as its peer.
- `theOwnAcisConversationAfterADeletionIsARecreatedNoteToSelf`: after a deletion, `MessageDao.directConversation(ownAci)`
  (the sentSync path) recreates a kind-self row that is not a request, and clears the marker. Only one row has the own
  aci as its peer. `createOrOpenDirect(ownAci)` (New message) opens that same row.

Run 1: lint, :core tests, then the classes this change touches, plus SettingsDaoTest for the `putNow` refactor.

```
python3 <kit>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode mutate \
  --phase lint-and-note-to-self-green --timeout 5400 --resource device -- ./gradlew --continue :core:detekt \
  :core:ktlintCheck :core:test :app:detekt :app:ktlintCheck :app:lintDebug :app:compileDebugUnitTestKotlin \
  :app:mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.NoteToSelfFlowTest,app.msgr.android.ChatListScreenTest,app.msgr.android.SettingsDaoTest
# :core:detekt, :core:ktlintCheck, :core:test, :app:ktlintCheck, :app:lintDebug, :app:compileDebugUnitTestKotlin,
#   :app:compileDebugAndroidTestKotlin: passed
# :app:detektDebug FAILED: ConversationDao.kt:225 MaxLineLength (a KDoc line of seedSelfConversationNow) -> rewrapped
# NoteToSelfFlowTest: 7/7 green, including the step-2 red test
#   aNoteToSelfDeletedFromTheChatListStaysDeletedAfterARelaunch and the three DAO cases above
# ChatListScreenTest: 7 passed (anEmptyDatabaseShowsNoChatsYet among them, which deletes the seeded row through the
#   DAO); oneRequestShowsTheRequestBanner crashed the instrumentation process inside Compose's draw
#   ("IllegalArgumentException: performMeasureAndLayout called during measure layout", AndroidComposeView.dispatchDraw).
#   That test never deletes anything, so it never reaches the changed code. The crash ended the run before the last
#   3 ChatListScreenTest cases and SettingsDaoTest ran. They were re-run in run 2.
# :app:forceStopRelaunch (finalizer): green. MSGR-3.17 stage "Process crashed." + verify OK; MSGR-3.20 stage
#   "Process crashed." + verify OK (NoteToSelfForceStopTest: a real process kill, Note to Self still seeded and Sent)
```

Run 2: after the KDoc rewrap, detekt and the same three classes again.

```
python3 <kit>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode mutate \
  --phase detekt-and-rerun --timeout 5400 --resource device -- ./gradlew --continue :app:detekt :app:ktlintCheck \
  :app:mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ChatListScreenTest,app.msgr.android.SettingsDaoTest,app.msgr.android.NoteToSelfFlowTest
# :app:detektDebug, :app:detektRelease, :app:detekt, :app:ktlintCheck: passed
# Starting 21 tests on mediumPhoneApi35 -> 21/21 completed (0 skipped) (0 failed)
#   NoteToSelfFlowTest 7/7, ChatListScreenTest 11/11 (oneRequestShowsTheRequestBanner included), SettingsDaoTest 3/3
# :app:forceStopRelaunch: green (MSGR-3.17 and MSGR-3.20 stage "Process crashed." + verify "OK (1 test)")
# BUILD SUCCESSFUL in 3m 35s
```

## Not run here (the lane's gate)

- `./gradlew build check`: compile, `:core` JUnit 5 including SelfNoteSendTest, lint with warnings as errors,
  uiScheduleCheck, and the debug and release APKs. The pieces this change touches did run above: `:core:test`, both
  modules' detekt and ktlint, `:app:lintDebug`, and the compile of every source set.
- The full instrumented suite, `./gradlew :app:mediumPhoneApi35DebugAndroidTest` with no class filter. That includes
  SqlBackupRowStoreContractTest and the other store contracts, which cover `importNow` and `isEmptyNow`. Their code is
  unchanged.

## Deferred observations — PENDING

MSGR-3.20-ANDROID's real-relay and linked-sibling observations stay pending in docs/manual-tests.md. This ticket does
not claim them.
