# MSGR-3.13-ANDROID — implementation evidence

Ticket: keep retained conversation messages reachable through scrolling and row updates. Android coverage
counterpart to MSGR-4.13-IOS; the ticket audit had reproduced no Android data-loss or rendering defect. AC3 asks for
the emulator command, the OS and the pre-change behaviour, and for a regression that fails before any fix.

## What the tests do

- `ConversationRetentionTest` (screen level, `createComposeRule`): the production `ConversationScreen` over 96
  `retentionMessages` rows. The mix is mixed-height text, every fifth text row quoting the one before, timer rows
  ("disappearing messages off") and safety-number notices, and view-once, voice and photo placeholders. The rows are
  re-emitted from a test-held state, the way msgr.db's Flow re-emits on the route.
- `ConversationRetentionRouteTest` (route level, `ActivityScenario<MainActivity>`): 120 rows written into msgr.db
  through `ConversationDao`/`MessageDao` on `MsgrDb.dispatcher`, opened from the chat list. 120 is more than one
  `MESSAGE_PAGE` (100), so the seeded first message (`h0`) can only be reached through the route's own window policy:
  the oldest loaded row scrolls into view and the window widens.
- Expiry is disabled in both: the conversation timer is 0, no row carries a timer or `expire_at`, and every row is
  already read. Under `ExpiryRules` nothing can legitimately disappear, so any missing row is a retention defect,
  never timer expiry. The conversation screen has no "stop" path that removes rows. Placeholders have no attachment
  row in msgr.db, so nothing downloads, decrypts or consumes them. Only the screen test has photo rows with a Pending
  attachment, using filler pointers.
- The ledgers are kept apart (`ConversationRetentionSupport`):
  - STORED ids: msgr.db through `MessageDao.messages`, or the screen's input.
  - PRESENTED ids: the message-row semantics nodes the list composed, by their `ConversationTags.message(id)` tag.
  - VISIBLE bounds: each presented row's measured window span against the list's span.
- The checks are all measured geometry, never node presence alone:
  - A "non-blank viewport" means the widest band of the list no message row covers is at most 120dp.
  - "Reachable" means the list scrolled to the id by the LazyColumn's own key (`performScrollToKey`) and the row is on
    screen, presented exactly once.
  - A sweep does this for every stored id.
  - Every wait is bounded and waits on its own signal. No test waits a fixed time.

## Emulator

| Property | Value |
| --- | --- |
| AVD | Medium_Phone_API_35 (`emulator-5554`, `sdk_gphone64_arm64`), booted headless (`emulator -avd Medium_Phone_API_35 -no-window -no-snapshot-save -no-boot-anim -no-audio`) |
| OS | Android 15, API 35 (`ro.build.version.release=15`, `ro.build.version.sdk=35`) |
| ABI | arm64-v8a |
| Build fingerprint | `google/sdk_gphone64_arm64/emu64a:15/AE3A.240806.036/12592187:user/release-keys` |

## Commands

Both runs went through the canonical lifecycle runner, phase `connected-retention-pre`
(`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode read --phase <phase> --timeout <s> --resource device -- <command>`).
They ran in one emulator boot on 2026-10-20, from base `origin/main` with no production source changed. Gradle's
exit status was 0 for each run. The lifecycle itself reported 125 only because the emulator was still shutting down
when the command ended.

1. Pre-change, with production code untouched:

   ```
   ./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationRetentionTest,app.msgr.android.ConversationRetentionRouteTest
   ```

2. Preservation: the same classes, plus the ones that pin expiry, view-once consumption, FLAG_SECURE and the
   MSGR-3.10/3.12 conversation behaviour:

   ```
   ./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationRetentionTest,app.msgr.android.ConversationRetentionRouteTest,app.msgr.android.ConversationScreenTest,app.msgr.android.ConversationKeyboardTest,app.msgr.android.ConversationKeyboardRouteTest,app.msgr.android.FlagSecureTest,app.msgr.android.ViewOnceViewerTest,app.msgr.android.SqlMessageExpiryContractTest
   ```

## Pre-change result: exit 0, 6 tests, 0 failed, 0 skipped — no defect reproduced

| Test | Result | Time |
| --- | --- | --- |
| ConversationRetentionTest.repeatedFastBoundaryScrollingAndDirectionReversalKeepEveryRowReachable | passed | 18.3 s |
| ConversationRetentionTest.theTypingRowAppearingAndExpiringDuringScrollingShiftsAndLosesNoRow | passed | 57.6 s |
| ConversationRetentionTest.receiptChangesDuringScrollingLoseNoRowAndDuplicateNone | passed | 19.4 s |
| ConversationRetentionTest.attachmentHeightChangesDuringScrollingKeepNeighboursReachable | passed | 17.4 s |
| ConversationRetentionRouteTest.everySeededMessageStaysStoredAndReachableThroughFastBoundaryScrolling | passed | 28.8 s |
| ConversationRetentionRouteTest.receiptsMidScrollAndLeavingAndReturningKeepTheConversationWhole | passed | 26.3 s |

Every new test passed against the unchanged production code. No candidate defect reproduced:

- the typing-row offset in the pinned-banner `scrollTo` (`index + if (peerTyping) 1 else 0`);
- the `onReachedOldest` window widening (the route test reaches `h0`, 20 rows past the first 100-row window);
- the `NewestArrival` baseline on leaving and returning (the newest row is fully visible on return);
- duplicate rows under re-emission (`key = it.id`);
- a blank viewport after fast reversal.

So this ticket changes NO production code. As the ticket requires, it reports the honest pre-change outcome and keeps
the new tests as coverage. Without a fix there is no fix-specific regression to show red.

## Preservation result: exit 0, 47 tests, 0 failed, 0 skipped

- ConversationRetentionTest 4/4 and ConversationRetentionRouteTest 2/2 passed. The route test also asserts FLAG_SECURE
  in the conversation, before and after returning to it.
- ConversationScreenTest 17/17 passed, including the MSGR-3.10-ANDROID send/receive auto-scroll rows.
  ConversationRouteTest is in the same file but was not in this class list.
- ConversationKeyboardTest 6/6 and ConversationKeyboardRouteTest 3/3 passed (MSGR-3.12-ANDROID).
- FlagSecureTest 1/1 passed.
- ViewOnceViewerTest 2/2 passed (view-once consumption).
- SqlMessageExpiryContractTest 12/12 passed (expiry over msgr.db).
