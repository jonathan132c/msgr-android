# MSGR-3.20-ANDROID — implementation evidence

Bug: "Note to Self does not work on Android". The reporter did not say which step fails. The steps are: register,
open the pinned Note to Self from the chat list, send a text, relaunch.

## Diagnosis: two separate breaks, both shown red before the fix

1. **No Note to Self row ever existed.** `ConversationKind.Self` (`'self'`, allowed by migration 0002's CHECK) was
   read in three places: `ChatListFormat.displayTitle`, `AddMembersRules` and the `verified` derivation. Nothing
   created such a row. `ConversationDao` created only direct rows (`directConversationNow`) and group rows
   (`groupConversationNow`). A content grep of app/src and core/src for `ConversationKind.Self`, `NOTE_TO_SELF`, `'self'`
   and `"self"` found only readers and test fixtures. So a registered account had nothing to open, which is the
   instrumented red at the first step.
2. **A self-addressed send failed every attempt.** `MessageSender.send(ownAci, …)` had no session with the own aci, so
   it fetched GET /keys/{ownAci}/*. That built at most a session with THIS device, and `devices()` excludes this
   device for the own aci (MSGR-7.2). The batch was empty, so `attempt()` returned `SendFailure.InvalidResponse`, and
   the outbox retried five times, then marked the row Failed ("Not sent · tap to retry").

Pre-fix JVM red (SelfNoteSendTest added, `MessageSender.send` unmodified):

```
python3 <kit>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode mutate \
  --phase prefix-red --timeout 1800 --resource build -- ./gradlew :core:test --tests app.msgr.core.messaging.SelfNoteSendTest
# -> BUILD FAILED, 5 tests completed, 5 failed:
#   single device:   self send result (requests: [GET /keys/<own>/*]) ==> expected: <Sent> but was: <InvalidResponse>
#   outbox:          stored row after attempt 1 (log: [msgr.send send_failed]) ==> expected: <Sent> but was: <Sending>
#   linked sibling:  device 2 decrypted Text(...)   (a raw Text to the own aci, not a sentSync)
#   typing/receipts: PUTs ==> expected: <[]> but was: <[/messages/<own>, /messages/<own>]>
```

The failure is `InvalidResponse` from the empty-batch guard, not `Rejected`/`NetworkUnavailable`. That separates the
defect from a relay or session failure.

## Change

- `core/.../messaging/MessageSender.kt`: `sendToSelf`. A document to the own aci is `Sent` with no request when the
  account has no other device (`send_self_local`). With siblings, a synced kind goes out as the ordinary sentSync
  batch naming the own aci; as for any sentSync, a failed sync is logged and does not fail the message. Typing and
  receipts to oneself send nothing. `syncToOwnDevices` keeps its own-aci skip, so nothing is synced twice.
- `core/.../messaging/Outbox.kt`: no profile key is attached to, or recorded as shared with, the own aci
  (`profileKeyFor`). Without this, `markKeyShared(ownAci)` would write a contacts row for this account.
- `app/.../db/ConversationDao.kt`:
  - `selfConversationNow(selfAci)` returns the one kind-self row. It adopts a peerless one (as a restore may leave)
    by setting its peer. With none, it creates one: pinned, not a request, no stored title, no last_message_at until
    its first message, and default_timer_s.
  - `findDirectNow(ownAci)` returns that row, so a sibling's sentSync naming the own aci lands in Note to Self rather
    than in a second direct row.
  - `isEmptyNow` ignores an untouched seeded row, so a runtime built before the restore offer never makes the restore
    refuse with StoreNotEmpty. `importNow` replaces that row with an archived self row.
  - `verified` stays `kind = 'direct'` only, so Note to Self is never verified.
- `app/.../messaging/Messaging.kt`: `build` seeds the row on every runtime build. `app/.../ui/chatlist/ChatListRoute.kt`
  asks for the runtime, so the Chats tab seeds it even before a foreground trigger built one.

## Tests

| Test | Proves | Pre-fix | Post-fix |
|---|---|---|---|
| `SelfNoteSendTest` (JVM, FakeRelay + Party, 5 cases) | single device: Sent with no request; outbox row Sending → Sent on attempt 1 and no profile-key share; linked sibling: exactly one PUT /messages/{own} for device 2 only, which decrypts to a sentSync naming the own aci; typing/receipts send nothing | RED (above) | green |
| `NoteToSelfFlowTest.aTextSentToNoteToSelfIsSentSurvivesARestartAndIsTheChatListPreview` (instrumented) | a "Note to Self" row appears on the chat list (pinned, peer = own aci, not verified, not a request); open it, type, Send; stored row reaches Sent; bubble meta line `HH:mm · Sent`; then the activity is closed and msgr.db closed and reopened; the chat-list row's preview text equals the body; reopening shows the same bubble, still Sent | not executed (see below) | green |
| `NoteToSelfForceStopTest` `stage`/`verify` (host-driven, `am force-stop` between two processes) | AC1's persistence across a real app restart: new pid, chat-list preview, bubble and stored row still Sent, nothing re-sent | — (new) | green (below) |
| `NoteToSelfFlowTest` DAO cases | seeded once; peerless row adopted, not duplicated; own aci's direct lookup = Note to Self; seeded empty row keeps the store "empty" for a restore | not executed | green |
| `ChatListScreenTest` (edited) | empty state shows once the seeded Note to Self is deleted; New message on another account's aci still opens a direct row | — | green |
| `SafetyNumberScreenTest` (edited) | Mara's row picked by kind, since the runtime now also seeds Note to Self | — | green |

## Instrumented runs (Gradle-managed `mediumPhoneApi35`, API 35, macOS host)

```
python3 <kit>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode mutate \
  --phase instrumented --timeout 3600 --resource device -- ./gradlew :app:mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.NoteToSelfFlowTest,app.msgr.android.ChatListScreenTest,app.msgr.android.SafetyNumberScreenTest
# run 1 (post-fix code): 22 tests, 1 failed. NoteToSelfFlowTest.kt:100: the bubble matcher asked for the body on
#   the message row's own node, which is a plain Column; the text lives in descendant nodes. That was a TEST defect.
#   The steps before it had already passed on the device: the "Note to Self" row appeared, it opened, the text was
#   sent, and the stored row reached MessageStatus.Sent. ChatListScreenTest (11) and SafetyNumberScreenTest (8),
#   both adjusted for the seeded row, were green.
# run 2 (matcher fixed to hasAnyDescendant): ... -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.NoteToSelfFlowTest
#   -> 3/3 green (app/build/outputs/androidTest-results/managedDevice/debug/mediumPhoneApi35/TEST-mediumPhoneApi35-_app-.xml)
```

The pre-fix instrumented red was **not executed**: this class calls `ConversationDao.selfConversationNow`, which does
not exist pre-fix, so it would not compile against the old tree. The pre-fix absence of any kind-self creator is
proven by source reading (above). The executed pre-fix red for this ticket is the JVM one.

Other suites that the seeded row touches were adjusted, and the two above were run green. Not run here: any other
instrumented suite that composes the chat list or builds the runtime. They now see one more pinned row ("Note to
Self", no last_message_at, so it sorts below pinned chats that have messages). The full instrumented suite belongs to
the gate.

## AC1 across a real app (process) restart — executed

NoteToSelfFlowTest's "restart" is an activity relaunch over a reopened msgr.db in the SAME instrumentation process, so
Messaging, OutboxRunner and every other singleton survive it. The real restart is `NoteToSelfForceStopTest`, run by
the existing MSGR-3.17 host driver, which now holds a list of proofs (`PROOFS` in scripts/device/force_stop_relaunch.py)
and runs each with `pm clear` before and after:

1. `am instrument -e msgr.forceStop stage -e class app.msgr.android.NoteToSelfForceStopTest#stage` (background):
   registered + onboarded account, fresh msgr.db; open Note to Self from Chats, send
   `Pick up the dry cleaning before Friday`, wait for the stored row's status Sent and the `HH:mm · Sent` bubble,
   publish the pid to `no_backup/msgr-3-20-force-stop.pid`, hold the conversation open.
2. Host: `pidof` lists that pid, `am force-stop app.msgr.android`, wait (bounded) until `pidof` is empty. The stage
   run must end as status `1` only with "Process crashed." — killed mid-test, never passed or failed.
3. `am instrument -e msgr.forceStop verify …#verify` in a NEW process: pid differs from the staged one; Chats shows
   the one kind-self row whose node carries the body, and its stored `previewText` equals the body (read from disk
   by this process); the stored message is Sent from the own aci; opening the row shows the same bubble with
   `HH:mm · Sent`; and this process's relay recorded no PUT /messages (nothing re-sent).

The halves are assumption-skipped unless `-e msgr.forceStop <half>` names them, so the gate's managed-device run skips
them; `:app:forceStopRelaunch` finalizes the gate's `instrumented` phase, so every gate run executes both proofs. The
phase/cleanup/relay rules and the pid publish moved from OnboardingForceStopTest into androidTest
`ForceStopSupport.kt` (behavior unchanged; the onboarding proof re-ran green below).

```
python3 <kit>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode mutate \
  --phase force-stop-relaunch --timeout 3000 --resource device -- ./gradlew :app:forceStopRelaunch --console=plain
# run 1: MSGR-3.17 stage "Process crashed." + verify "OK (1 test)"; MSGR-3.20 stage FAILED before publishing its
#   pid: NoteToSelfForceStopTest.kt:112 ComposeTimeoutException — the Sent wait was bounded at ASYNC_TIMEOUT_MS
#   (10 s) in the first process on a cold-booted, cleared AVD. That bound was the test's; it is now SEND_TIMEOUT_MS
#   (60 s), still a wait on the stored row's own status, and a timeout now prints the stored rows.
# run 2: BUILD SUCCESSFUL (3m 7s), force_stop_relaunch: green
#   MSGR-3.17-ANDROID stage: INSTRUMENTATION_STATUS_CODE: 1, shortMsg=Process crashed.; verify: OK (1 test)
#   MSGR-3.20-ANDROID stage: INSTRUMENTATION_STATUS_CODE: 1, shortMsg=Process crashed.; verify: OK (1 test)
# receipt: build/force-stop-relaunch.json (regenerated by every run; every adb step under `steps`). Its `proofs`
#   block from run 2, verbatim:
#   {"ticket": "MSGR-3.17-ANDROID", "criterion": "AC5", "testClass": "app.msgr.android.OnboardingForceStopTest",
#    "result": "green", "stagedPid": "3056", "pidBeforeForceStop": "3056", "pidAfterForceStop": null}
#   {"ticket": "MSGR-3.20-ANDROID", "criterion": "AC1", "testClass": "app.msgr.android.NoteToSelfForceStopTest",
#    "result": "green", "stagedPid": "4606", "pidBeforeForceStop": "4606", "pidAfterForceStop": null}
# Driver unit test: python3 test/test_force_stop_shutdown.py -> Ran 5 tests, OK
```

## Deferred original observations — PENDING

- The same restart against a REAL relay on a physical device (part A of the manual step) stays in
  docs/manual-tests.md; the automated proof above runs against a local TLS relay answering 404.
- A linked sibling filing the synced copy under its own Note to Self has a JVM pin on the send side only. The
  receive-side routing goes through `findDirectNow`, and the two-device observation is pending in docs/manual-tests.md.
