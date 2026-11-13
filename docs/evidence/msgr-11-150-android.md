# MSGR-11.150-ANDROID — three MSGR-22.1-ANDROID review nits

Fast follow of MSGR-22.1-ANDROID (typing in the chat list). Only the three nits below change; no other behavior.

## Nit 1 — one animator-scale observer per chat list, not per row

Cause: `ChatRow.kt`'s `PreviewLine` called `rememberMotionEnabled()` (TypingIndicator.kt) for every composed row, and
each call registers a `ContentObserver` on `ANIMATOR_DURATION_SCALE` in a `DisposableEffect` — one register/unregister
pair per row as the LazyColumn composes and disposes rows.

Fix: `ChatListScreen` reads `rememberMotionEnabled()` once and passes it to every `ChatRow` through a new REQUIRED
`motionEnabled` parameter (no default, so no call site can silently fall back to a per-row read); `PreviewLine` feeds it
to `Modifier.swapIn` and `TypingPreview` as before. Every other `rememberMotionEnabled()` caller is unchanged.

Signal: the test-only `LocalMotionObserverProbe` (TypingIndicator.kt, null in production) is told of each registration
and unregistration. `ContentResolver.registerContentObserver` is final, so a counting resolver is not possible.

Test: instrumented `ChatListMotionObserverTest` (stateless `ChatListScreen`) —
`threeNonTypingRowsAndOneTypingRowShareOneObserver` (4 rows, one typing: 1 registered, 1 live) and
`scrollingRowsInAndOutRegistersNoFurtherObserver` (40 rows scrolled to the end and back: still 1).
The measured scale-0 behavior (static 90 % dots, no swap animation) stays pinned by the unchanged
`ChatListTypingDotsTest`.

Command (kit wrapper, `--resource device`):
`./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ChatListMotionObserverTest`

- Pre-fix red (mutant: `PreviewLine` again calling `rememberMotionEnabled()` per row, on top of the screen's read),
  Medium Phone API 35 managed device: both cases FAILED —
  `observers registered for a 4-row list expected:<1> but was:<5>` (the screen + 4 rows) and
  `observers registered across a full scroll down and back expected:<1> but was:<33>`.
- Post-fix green: `-Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ChatListMotionObserverTest,`
  `app.msgr.android.ChatListTypingDotsTest,app.msgr.android.ChatListTypingTest` -> 11/11 passed (incl. the
  animator-scale-0 static-dots case and the group copies), `:app:forceStopRelaunch` green, BUILD SUCCESSFUL.

## Nit 2 — an in-group typing envelope reads the group record once

Cause: `GroupReceiver.onGroupEnvelope` loads and validates the record in `memberRecord` (store.group + Left/active
check); a decoded `Content.Typing` then went `onEnvelopeTyping` -> `onGroupTyping`, which called `store.group` again
and repeated the check.

Fix: a private `applyGroupTyping` files the typing for an already-validated active member (typing map absent ->
`Ignored` + `group_typing_ignored`, else `TypingUpdated`). `onEnvelopeTyping` calls it directly; `onGroupTyping` (the
`GroupInbound` override MessageReceiver's 1:1 path reaches with no record loaded) keeps its own read and membership
check, then delegates.

Test: `core/src/test/kotlin/app/msgr/core/groups/GroupTypingStoreReadsTest.kt` — a delegating `CountingGroupStore`
around B's store; one in-group typing envelope from A gives `TypingUpdated`, A in B's group entry, and exactly 1
`store.group(groupId)` read.

- Pre-fix red (onEnvelopeTyping routed back through onGroupTyping):
  `./gradlew :core:test --tests app.msgr.core.groups.GroupTypingStoreReadsTest` -> FAILED,
  `store.group(<id>) reads on the typing path: {<id>=2}`.
- Post-fix green: `./gradlew :core:test --tests 'app.msgr.core.groups.*' --tests 'app.msgr.core.chatlist.*'
  --tests app.msgr.core.messaging.TypingTest --tests app.msgr.core.messaging.TypingEnvelopeTest` -> BUILD SUCCESSFUL
  (GroupTypingTest's existing cases incl. the unknown-groupId and 1:1-copy cases unchanged and green).

## Nit 3 — one row -> title mapping

Cause: `rememberChatListTyping` (ChatListTypingState.kt; the ticket's line 1191 is stale — the file is 95 lines, the
chain was at 87-91) copied `rememberContactTitles`' (GroupConversation.kt) filter/mapNotNull/toMap chain line for line.

Fix: :core `chatlist/ContactTitles.of(rows)` — direct rows only, a row without a peer ACI or title skipped — and both
composables call it.

Test: `core/src/test/kotlin/app/msgr/core/chatlist/ContactTitlesTest.kt` (mixed Direct/Group/Self rows, null peer and
null title; an empty map still labels a group member "Unknown"). Its pre-fix "red" is a compile failure (the symbol
did not exist) — an extraction pin, weaker than an assertion flip. The dedup itself is shown by the diff; the
consuming surfaces stay covered by TypingLabelTest, ChatListTypingTest's group copies and GroupInfoScreenTest.
Post-fix green in the :core run above.

## Gate

The full gate (`./gradlew build check`) is run by the lane's own Gate phase, not by the implementer; its receipt is
AC4's proof. Locally only targeted runs, detekt/ktlint/Android lint on the touched modules and the unit-test
compiles were run.
