# MSGR-21.4-ANDROID — "New messages" pill for arrivals while reading history

## Environment

- Host: macOS (Darwin 25.6.0), JDK in the 17-23 toolchain range, Android SDK with the emulator.
- Device: Gradle Managed Device `mediumPhoneApi35` (Medium Phone, API 35), the conversation harness the AC names.
- Every run went through the kit's build-queue lifecycle wrapper (`test_lifecycle.py run ... --resource device`).

## Design reference

`design/msgr/MessageMotion.dc.html`, artboard "Message send and receive motion", left 390pt pane. The pane draws the
header, the message list (16/16/12/16 inset, 10px gaps) and the composer (44px controls, 15px corners, 8/12/24/12
inset); the right pane is prototype controls. The pill itself is NOT drawn: the artboard only names it ("Not animated:
... messages arriving while scrolled up (a "New messages" pill shows instead)"). Its values are therefore the ticket's
(44dp, accent fill, on-accent ink, the existing plural) plus existing house tokens, all in MsgrDimens' "New messages
pill" block: `MinTouchTarget / 2` corners (fully rounded at 44dp), `chipHorizontalPadding` (16dp) side inset, and the
list's own `messageListBottomPadding` (12dp) above the composer. No shadow: the artboard specifies none.

## Pre-fix red (production code unchanged)

The new and changed tests were written first and run against the fork point's ConversationScreen/NewestArrival (only
the `ConversationTags.NEW_MESSAGES` constant added so the tests compile; Gradle reported `:app:compileDebugKotlin
UP-TO-DATE` against the unchanged sources):

```
python3 .claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode mutate --phase prefix-red \
  --timeout 3600 --resource device -- ./gradlew :app:mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationNewestArrivalTest,app.msgr.android.ConversationKeyboardTest
```

15 tests, 4 failed — exactly the received-while-away cases, each on the pill being absent (the old code scrolled):

| Test | Pre-fix |
| --- | --- |
| ConversationNewestArrivalTest.receivingWhileScrolledAwayKeepsThePlaceAndShowsTheNewMessagesPill | RED: `conversation.newMessages pill reading "1 new message" shown expected:<true> but was:<false>` |
| ConversationNewestArrivalTest.scrollingToTheBottomHidesTheNewMessagesPill | RED: same |
| ConversationNewestArrivalTest.receivingWhilePeerTypesShowsThePillThenItsTapKeepsTheNewMessageAboveTheTypingRow | RED: same |
| ConversationKeyboardTest.sendingOrReceivingWithTheKeyboardUpAndAGrownDraftStillScrollsToTheNewMessageAboveTheComposer | RED: no node `conversation.newMessages` with "1 new message" |
| sendingWhileScrolledAway…, anOlderPageOrAStatusChange…, theNewestRowExpiring…, reEnteringComposition…, receivingAtTheBottom…, openingAConversationNeverShowsThePill, the other five ConversationKeyboardTest cases | green (the no-overreach guards: green before and after) |

## Post-fix results

1. First post-fix run (same wrapper, `--phase postfix`), classes ConversationNewestArrivalTest, ConversationKeyboardTest,
   ConversationScreenTest, ConversationRouteTest, ConversationTypingTest, ConversationRetentionTest plus
   `:app:testDebugUnitTest --tests …NewestArrivalTest :app:detekt :app:ktlintCheck :app:lintDebug`: 36 instrumented
   tests, 35 green, 1 red — `receivingAtTheBottomScrollsTheNewMessageIntoViewWithoutAPill` (`message in0 fully visible
   in the list expected:<true> but was:<false>`), the guard that a receipt AT the bottom still scrolls. Cause: the
   at-bottom check was read inside the arrival effect, which can start after LazyColumn has laid out the new row and
   re-anchored by key, leaving the new row a partly visible item 0 at a non-zero offset ("not at bottom"). Fix: the
   check (`NewMessages.isAtBottom`, item 0 at offset 0) is now read during the composition that receives the rows,
   under `Snapshot.withoutReadObservation`, i.e. against the layout from before the arrival. detekt also reported two
   over-long lines in NewestArrivalTest; split. `:app:lintDebug` and `:app:forceStopRelaunch` were green.
2. Second post-fix run (`--phase postfix2`), ConversationNewestArrivalTest + ConversationKeyboardTest, the JVM
   NewestArrivalTest, detekt, ktlintCheck and lintDebug: 15/15 instrumented green, JVM green, detekt/ktlint/lint green.
   The phase's finalizer `:app:forceStopRelaunch` went red in this run only ("stage published no pid within 240s",
   preceded by "emulator group 30349 unsignalable (EPERM probing after SIGTERM)"): the MSGR-3.17 onboarding stage never
   started. It was green in the pre-fix run and in post-fix run 1, and it drives onboarding and Note to Self, not the
   reading-history path changed here. It is recorded as an unexplained red for the gate's rerun, not a pass.

The retention, typing, screen and route classes ran green against the pill overlay in run 1; the change since then is
confined to when the at-bottom value is read.

## Acceptance repair round (AC1 directness, AC2 proof)

- **AC1, "the list's first visible item is unchanged", now read from the list itself.** ConversationScreen's
  MessageList takes its `LazyListState` from the test-only `LocalConversationListState` (null in production = the
  list remembers its own, as `LocalAddMembersListState` does for the add-members tabs). ConversationNewestArrivalTest
  provides one and, in the two received-while-away cases, asserts after each arrival (`assertFirstVisibleHeld`):
  the first visible item's KEY and `firstVisibleItemScrollOffset` are unchanged, `firstVisibleItemIndex` moved up by
  exactly the rows added below it (item 0 is the bottom of the reversed list, so a held row's index grows by one per
  arrival while its key and offset stay), and `layoutInfo.totalItemsCount` grew by the same number ("the new row is
  added", directly). After the pill tap it asserts index 0, offset 0, key `in1` ("the list is at the newest row").
  The measured anchor check (`assertAnchorHeld`) stays alongside.
- **AC2, typing-indicator tests unchanged, proven against the FORK POINT.** The worktree's HEAD is the fork point
  (`git rev-parse HEAD` = `git merge-base HEAD origin/main` = `9e2ad80337ab0e8994369c581e44bfefb0c59057`; nothing is
  committed on the branch), and the index-vs-fork-point diff of the two typing-indicator test files is empty:

  ```
  git diff --cached --stat 9e2ad80337ab0e8994369c581e44bfefb0c59057 -- \
    app/src/androidTest/kotlin/app/msgr/android/ConversationTypingTest.kt \
    app/src/test/kotlin/app/msgr/android/ui/conversation/TypingAnimationTest.kt
  (no output)
  ```

  The reviewer should rerun it as `git diff <merge-base> -- <those two files>` once the branch carries commits.
- **Run:** `test_lifecycle.py run ... --mode mutate --phase ac-repair --resource device -- ./gradlew :app:ktlintCheck
  :app:detekt :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationNewestArrivalTest`:
  ktlint and detekt green, 9/9 ConversationNewestArrivalTest green on mediumPhoneApi35 (0 skipped), the
  `:app:forceStopRelaunch` finalizer green, BUILD SUCCESSFUL. The new list-state assertions were not separately run
  against the fork point's ConversationScreen (it has no seam to provide the state); the measured pre-fix red above
  stands for the held-position claim.
- **AC2, the typing-row variant.** Kept as a deliberate judgment (below): it is a received-from-far-up case, so its
  old scroll assertion is exactly the behaviour AC1 removes; "the typing-indicator tests" are the typing indicator's
  own suites, which are byte-identical to the fork point.

## Judgment calls for the reviewer

- **File split.** ConversationScreenTest was 766 lines; the MSGR-3.10 newest-arrival block moved, unchanged in its kept
  cases, to `ConversationNewestArrivalTest` (same package, same harness) so neither file passes the 800-line gate.
- **"A received message scrolls from far up"** is MSGR-3.10's `receivingWhileScrolledAwayScrollsTheNewMessageFullyIntoView`;
  it is now `receivingWhileScrolledAwayKeepsThePlaceAndShowsTheNewMessagesPill`.
- **The typing-row variant** (`receivingWhilePeerTypesKeepsTheNewMessageFullyVisibleAboveTheTypingRow`) was also a
  received-from-far-up case, so it could not keep asserting a scroll. It now asserts the pill and the held anchor, and
  reaches its original expectation (newest fully visible above "Mara is typing") through the pill tap. "Leave the
  typing-indicator tests unchanged" is read as ConversationTypingTest and TypingAnimationTest, which have no edits.
- **ConversationKeyboardTest's receive half** asserted the superseded scroll; it now asserts the pill and the held
  reference row (within the 8dp band). Its send half — auto-scroll above the grown composer and keyboard — is unchanged
  and additionally asserts the pill is gone after the send.

## Pending (not established by these runs)

- The send MOTION (lift out of the composer, 380 ms) belongs to the motion ticket that follows; only the plain
  scroll-to-bottom regression is in scope here.
- Real-device feel and a side-by-side with the artboard are a manual step in docs/manual-tests.md.
