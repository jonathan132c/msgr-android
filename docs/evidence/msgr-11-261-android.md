# MSGR-11.261-ANDROID — implementation evidence

Fast follow: the one review nit from MSGR-31.21-ANDROID, addressed (not declined). Its full text is in
`subprojects/boards/MSGR/impl/verify/msgr-31-21-android/findings.json` (stories.yaml cuts it off at "One is while
msgr.db open").

## Nit

"Conversation-mode Send bar shows nothing when the conversation row is gone (or still loading): Send stays disabled with
no explanation." Suggested fix: reuse the sheet's loading line (`camera_send_loading`, `CameraTags.SEND_LOADING`), and
once the DAO answers null show a "this chat is no longer available" line, or leave the review.

## Cause

`rememberDirectChat` returned `DirectSend(row = null, failed = false)` in two different situations: msgr.db still
opening or the row's first read pending, and — for good — once `ConversationDao.conversation(id)` emitted null because the
chat was deleted (expiry job, a linked device, anything). `CameraDirectSendBar` branched only on `direct.failed` and
`state.problem`, so the user saw just a grey, disabled Send in both.

## Decision

Addressed in the diff. The loading line and the gone line are both added. The nit's alternative, leaving the review
automatically, is declined with its reason in the KDoc of `ChatGoneLine` in `CameraDirectSend.kt`: leaving would drop the
user's capture without being asked, and Retake, Back and Discard remain available.

## Change

- `ui/camera/CameraDirectSend.kt`: `DirectSend` gained `gone` and a derived `loading`; `RowRead` + the pure
  `directSendOf(opened, read, onRetry)` tell the three not-ready states apart on the signal (a pending read is never
  "gone"; a failed open ignores a stale read; a read only counts once msgr.db is Ready); `rememberDirectChat` collects
  `RowRead?`; the bar draws `LoadFailedLine` / `ChatGoneLine` / `LoadingLine`. Send's enabled/filled rule is untouched.
- `ui/camera/CameraTags.kt`: `SEND_CHAT_GONE`. `res/values/strings_camera_send.xml`: `camera_send_direct_gone`.
- Not edited: `CameraReviewScreen.kt` (`Opened` reused; already over the 500-line warning), `CameraSendSheet.kt`,
  `ConversationDao`, navigation, `CaptureSender`, `:core`.
- Tests: app JVM `DirectSendStatusTest` (6); instrumented `CameraConversationReviewScreenTest`
  (`whileTheConversationIsReadTheBarSaysLoadingAndSendStaysDisabled`,
  `aConversationThatIsGoneSaysSoWithNoTryAgainAndSendStaysDisabled`, count-0 checks added to the unreadable-database and
  no-sheet tests) and `CameraConversationSendFlowTest`
  (`aConversationDeletedWhileTheReviewIsOpenSaysSoAndSendStaysDisabled`: over the real msgr.db, the chat deleted under
  the open review, bounded waits on the node and on an enabled Send).

## Test-ordering change

`theConversationReviewHasNoSheetAndItsCaptureEndsWhereTheSendBarStarts` now waits (bounded) for an ENABLED Send BEFORE it
measures the bar and the capture, where it used to measure first. The bar carries the loading line until the row
resolves, so measuring first would flake. Ordering only; the assertions are unchanged, plus count-0 checks for
`SEND_LOADING` and `SEND_CHAT_GONE`.

## Pre-fix red

NOT PROVEN. The lifecycle wrapper (phase `prefix-pin`, `mediumPhoneApi35DebugAndroidTest` over the two classes) queued
behind another lane's android unit ("1/1 android units held") and was stopped after about a minute with nothing
executed, so no pre-fix failure line is recorded. The expected reds are: the loading test (no `camera.send.loading`
node) and the deletion test (awaitNode timeout on `SEND_CHAT_GONE`).

## Mutant reds and post-fix results

NOT RUN locally. The wrapper phases `postfix-unit` (DirectSendStatusTest + CameraSendStateTest, ktlintCheck, detekt,
compileDebugAndroidTestKotlin) stayed queued behind the same android unit and were stopped without executing, so no
mutant red, JVM result, lint result or instrumented result is recorded here. The mutants planned: (i) `directSendOf`
treating a pending read as gone (DirectSendStatusTest case 2 must go red), (ii) the `direct.gone ->` branch deleted
(the stateless gone test and the route deletion test must go red), (iii) the `direct.loading ->` branch deleted (the
loading test must go red). The lane's Gate receipts are the only proof of the post-fix state.

## Gate repair: CameraChatListEntryTest (not in the diff)

Attempts 2 and 3 of the lane's instrumented phase failed
`CameraChatListEntryTest.sendAsksWhoUntilAChatIsPickedThenSendsToItAndReturnsToTheChatList` at line 96
(`awaitNode(heading("Chats"))`, ComposeTimeoutException after 10000 ms). The test is the chat list's sheet path, where
`direct` is null, so nothing this diff changes runs there. The test's logcat shows `msgr.keys: prekey_refresh_failed`
at 20:40:41.7, after teardown. So the launch's pre-key refresh, which holds `PreKeySync.mutex`, was still running
for the whole 10 s wait. `CaptureSend`'s enqueue, whose "Enqueued" answer closes the review, runs under
`Messaging.protocolWork`, which is the same mutex. The send waiting on it is inferred from the code: no log line
records the wait itself. Alone on the emulator the class passed 2/2. The test now settles the refresh before tapping
Send with `awaitSharePreKeyRefresh()`, as ShareFlowTest/ShareDirectFlowTest already do for the same race
(docs/evidence/msgr-28-3-android.md).

## Gate

The full gate (every phase of `.claude/gate-plan.json`, instrumented included because the diff touches `app/src/main` and
`app/src/androidTest`) is run by the lane's Gate phase; its receipts are authoritative.
