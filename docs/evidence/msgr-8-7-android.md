# MSGR-8.7-ANDROID — implementation evidence

Ticket: browse call history in the Calls tab (incoming/outgoing, missed/declined/unanswered and completed voice/video
calls with the resolved peer, newest first, time and applicable duration, an empty state), open a row's conversation,
call back through the existing encrypted call runtime, return to a ringing or connected call from any shell screen
without a second offer, one history record per call, and the existing app-lock / FLAG_SECURE / blocked / message-request
/ call-permission behavior kept.

## What changed

- `core/calls/CallRecord.kt` — the record carries the `callId` (bodies without one still read) and two new outcomes:
  `declined` (an incoming call declined here; it used to be recorded as missed) and `unanswered` (an outgoing call that
  never connected; it used to be "ended, 0:00"). The row id is `call-<callId>`, so a second store of one call is a
  refused duplicate in both MessageStores whatever its startedAt. Only a missed incoming call counts as unread.
- `core/calls/CallState.kt` — `CallSnapshot.record()` derives those outcomes and the callId.
- `core/calls/CallHistory.kt` — CallHistoryEntry/CallHistoryItem, `CallHistory.item/label`, and `CallPolicy.canCall`
  (moved out of ConversationRoute; the header and the Calls tab now share it).
- `core/messaging/MessageStore.callHistory(limit)` + InMemoryMessageStore; `core/chatlist/MessagePreview` previews
  declined/unanswered as their summary text.
- `app/db/MessageDao` — `callHistory` (one query over `kind = 'call'`, newest first) and `observeCallHistory`.
- `app/ui/calls/` — CallsRoute, stateless CallsScreen, CallsActions, CallsTags; `app/ui/nav/ShellCallsWiring.kt` — the Calls
  destination and ReturnToCallBanner (the shell Scaffold's top bar; tap → `CallRequest.Show`).
- `app/ui/conversation/ConversationRoute` uses CallPolicy; `MsgrNavHost` hosts the banner and the Calls destination.
- `app/calls/CallPermissions` — one `check` (the package manager outside tests) read by every call path, and
  `RequestCallPermissions`, the system RequestMultiplePermissions whose "already granted" shortcut reads that check;
  CallRoute's permission launcher uses it. Behavior is unchanged in production; it lets CallsPermissionTest run the
  not-yet-granted path from the Calls tab in a process where the grant may already be held.

## Environment

- JVM tests: macOS host, the repo's Gradle wrapper, through
  `python3 .claude/hooks/test_lifecycle.py run … --mode read --phase implement --resource build -- ./gradlew …`.
- Instrumented tests: see "Instrumented runs" below.

## Pre-change red (the persistent-dedup rule)

Command (with `CallRecord.rowId` temporarily returning a random UUID, the pre-change behavior, every other change in
place):

```
./gradlew :core:test --tests app.msgr.core.calls.CallRecordTest --tests app.msgr.core.messaging.InMemoryMessageStoreContractTest
```

Result: `36 tests completed, 2 failed`, BUILD FAILED:

- `CallRecordTest > storing one callId twice with different start times keeps one row()` —
  `the second store of 8b0f3c2a-… was accepted ==> expected: <null> but was: <MessageRow(id=4ce4ef59-…)>`
- `InMemoryMessageStoreContractTest > aCallIdIsStoredOnceWhateverItsTerminalCallbacks()` —
  `a repeat was stored: again=null restart=MessageRow(id=f11cd3d6-…)` (the same-startedAt repeat was already refused
  by the old sentAt guard; the restart repeat with another startedAt was not).

The other behavior changes were pinned by updated assertions that fail against the old code by construction:
`CallStateMachineTest` "decline … records a declined call" (old: Missed), "an outgoing call that never connected
records an unanswered call" (old: Ended 0:00), every `record()` assertion now includes the callId (old: none).

## Post-change results (JVM)

Command:

```
./gradlew --continue :core:test --tests 'app.msgr.core.calls.*' --tests app.msgr.core.chatlist.MessagePreviewTest \
  --tests app.msgr.core.messaging.InMemoryMessageStoreContractTest \
  :app:testDebugUnitTest --tests 'app.msgr.android.ui.nav.*' :app:compileDebugAndroidTestKotlin
```

Result: BUILD SUCCESSFUL. Test-result XML retained in `core/build/test-results/test/` and
`app/build/test-results/testDebugUnitTest/` (all with failures="0" errors="0"):

| Suite | Tests | Covers |
| --- | --- | --- |
| `app.msgr.core.calls.CallRecordTest` | 6 | callId round trip for every outcome; legacy body; declined/unanswered wording; one row per callId across different startedAt (lifecycle/persistence) |
| `app.msgr.core.calls.CallHistoryTest` | 6 | resolved title, direction, duration only when connected, labels, newest-first order kept, CallPolicy for blocked / request / group / unaccepted safety number (security policy) |
| `app.msgr.core.calls.CallStateMachineTest` | 15 | incl. declined and unanswered records with callId; return-to-call rule after the ring timeout vs. after an explicit hangup on either side |
| `app.msgr.core.chatlist.MessagePreviewTest` | 9 | incl. declined / unanswered previews |
| `app.msgr.core.messaging.InMemoryMessageStoreContractTest` | 30 | incl. `aCallIdIsStoredOnceWhateverItsTerminalCallbacks`, `callHistoryIsEveryCallRowNewestFirstWithItsConversation`, `callHistoryIsEmptyWithoutCallRows`, `declinedAndUnansweredCallsAreNeverUnread` |
| `app.msgr.android.ui.nav.ReturnToCallTest` | 3 | banner visible on every shell route while ringing/connected, never on the call screen, gone once ended (timeout or hangup) |
| CallSignalingTwoPartyTest, TurnClientTest, IceCandidateBatcherTest, SpeakingDetectorTest | 5 / 6 / 3 / 3 | unchanged regressions, green |

Static checks run during implementation: `./gradlew detekt :app:lintDebug` — lintDebug green; detekt's findings
(MaxLineLength, MatchingDeclarationName on CallsScreen.kt) fixed and re-run. The full gate (`./gradlew build check`)
is the lane's own step.

## Instrumented runs

Repair verification on 2026-10-22 used the API 35 Gradle Managed Device (mediumPhoneApi35), with JDK 21.
The following command reproduced six failures across ten tests before the repair, then passed all ten after it:

```
./gradlew mediumPhoneApi35DebugAndroidTest --console=plain \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.CallsScreenTest,app.msgr.android.CallHistoryLifecycleTest,app.msgr.android.CallsPermissionTest
```

Three failures came from looking for tagged text inside merged clickable semantics. Assertions now inspect the
unmerged text nodes, and navigation clicks the tagged clickable row body. Three callback failures exposed a real
UI-thread defect: the request runner could resume on an I/O thread and construct a Toast without a Looper.
The runner now explicitly uses Main.immediate for its UI state and Toast operations while preserving its scope.
The targeted run passed with zero failures and zero skipped tests. `./gradlew build check --console=plain` also passed.

The final lane gate executes the complete, unfiltered managed-device suite. Per-case XML is retained at
`app/build/outputs/androidTest-results/managedDevice/debug/mediumPhoneApi35/`; supervisor receipts and the gate
manifest are retained alongside the ticket's local gate evidence. The named coverage below identifies the UI,
lifecycle, callback and security cases rather than treating compilation as execution evidence.

| Group (AC) | Test cases |
| --- | --- |
| Instrumented UI rendering | `CallsScreenTest#theHistoryShowsEveryOutcomeNewestFirstWithPeerTimeAndDuration`, `#noHistoryShowsTheEmptyStateAndNoRows` |
| Lifecycle / persistence | `CallHistoryLifecycleTest#repeatedTerminalCallbacksLeaveOneRecordThatSurvivesReopeningTheStore`, `#theCallsTabShowsTheRecordAfterAnAppRestartWithoutReseeding`; `SqlMessageStoreContractTest` (the four call-history contract methods over SQLCipher) |
| Callback / navigation | `CallsScreenTest#openingARowNavigatesToItsConversation`, `#theVoiceCallbackStartsTheRuntimeOnceForThatRowsPeer`, `#theVideoCallbackStartsTheRuntimeOnceForThatRowsPeer`; `ReturnToCallBannerTest#theBannerFollowsTabsAndBackgroundAndReturnsToTheSameCallWithoutANewOffer`, `#thePeersHangupRemovesTheBanner` |
| Security policy | `CallsPolicyTest#blockedAndRequestRowsCannotCallBackAndAnOrdinaryRowCan`, `#aCallbackToAPeerWithAnUnacceptedSafetyNumberOpensItsConversationInstead`, `#theCallsTabIsSecureWhileBlockScreenshotsIsOn`; call permissions from the Calls tab: `CallsPermissionTest#aDeniedMicrophoneStartsNoCallAndTheCallScreenClosesBackToTheCallsTab`, `#aDeniedVideoCallbackAsksForTheMicrophoneAndCameraAndStartsNoCall`, `#anAllowedPromptPlacesTheCallbackOnce` (over CallPermissionPromptRule: CallPermissions' check seam reads "not granted" and ActivityCompat's PermissionCompatDelegate answers the dialog, because a real grant cannot be revoked in-process); `ReturnToCallBannerTest#theAppLockHidesTheBannerAndTheCallsTab` (and the call screen's FLAG_SECURE in the first banner case); regressions `ConversationScreenTest#callButtonsAreDisabledWhenCallsAreNotAllowed`, `CallScreenTest`, `BlockScreenshotsTest`, `NavShellTest` |

The real process-kill procedure is `MSGR-8.7-ANDROID` in docs/manual-tests.md (not executed).
