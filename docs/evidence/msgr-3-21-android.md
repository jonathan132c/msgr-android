# MSGR-3.21-ANDROID — implementation evidence

Bug: a peer's typing alone made Android post a system notification, with no message received — including with the
app in the background (FCM wake).

## Diagnosis

Client receive side (read, then pinned below): every typing envelope, 1:1 or in a group, ends as
`ReceiveResult.TypingUpdated` (MessageReceiver `onTyping`; GroupReceiver's in-envelope and 1:1 group-typing paths), and
both delivery paths — the live socket and the FCM-wake mailbox drain — reach the notifier through ONE door,
`LiveDelivery.bridge` → `MessageNotifier.onOutcome` → `NotificationGate.candidate`, which admits only
`EnvelopeOutcome.Ack(ReceiveResult.Stored)`. So no client path classifies a typing signal as notifiable.

Send side (the defect found): `GroupSender.envelope` hard-coded `EnvelopeType.CIPHERTEXT` for every item of a PUT
/v1/groups/{id}/messages batch, typing included. MSGR-3.19-ANDROID proved that the relay's push decision reads ONLY the
item `type` and wakes no one for `typing` — and fixed the tag on the 1:1 route (`MessageSender.fixedTag`) only. Since
MSGR-22.1-ANDROID a group composer sends typing through GroupSender, so every keystroke in a group reached each
member's relay queue as an ordinary, notifiable message: the MSGR-3.19 alert-push mechanism on the group route.

Honest limit (rubrics/fix-cause.md): the user-visible symptom — a notification posted from typing — cannot be made red
on this machine, because no local relay sends alert pushes. The red that CAN be shown is the wire tag. The symptom
clause is fixed on best reading; the live observation is a pending step in docs/manual-tests.md. If the report's
repro was 1:1 typing against a pre-MSGR-3.19 relay or client build, the client was already correct there and this
ticket reduces to the group-route tag plus the regression pins.

## Change

- `core/.../groups/GroupSender.kt`: `envelopeType(content)` — `Content.Typing` → `typing`, anything else →
  `ciphertext` — computed once in `send` and threaded through `attempt` → `envelope`. The GroupCipher ciphertext is
  unchanged. No receiver change: MessageReceiver routes an envelope with a groupId to the group half before reading
  its type, so the new tag is receive-compatible (asserted end to end below, on this build).
- Contract record `contracts/msgr-3-21-android.yaml` (group item `type` enum: ciphertext | typing).

## Tests

| Test | AC | Pre-change | Post-change |
|---|---|---|---|
| core `GroupTypingTest` › `group typing started and stopped carry type typing on every item, while a group text stays ciphertext` (FakeGroupServer, three members, real libsignal, pinned clock) | AC1, AC2 | **RED**: `started item types ==> expected: <[typing, typing]> but was: <[ciphertext, ciphertext]>` (GroupTypingTest.kt:173) | green; C processes both typing envelopes to TypingUpdated, no row |
| app JVM `NotificationGateTest` › `a typing start or stop, an ignored envelope or an unsupported document is never a candidate` | AC2 | green (gate already correct); **RED against a mutant** gate admitting TypingUpdated: `candidate for Ack(result=TypingUpdated) ==> expected: <null> but was: <m1>` | green |
| app JVM `MessageNotifierTypingTest` (Robolectric, the real MessageNotifier.onOutcome, no activity resumed) — typing started, typing stopped, an undecryptable typing envelope post nothing and never look up a row | AC1, AC2 | green; **RED against the mutant**: `notifications after a typing started expected:<0> but was:<1>` | green |
| same › a stored text after typing posts exactly one on messages_v2 (positive control) | AC2 | green; **RED against the mutant**: `notifications after typing alone expected:<0> but was:<1>` | green |
| same › the 15 s typing expiry emits no signal (TypingState onChange stays 1 across the clock advance; nothing posted) — an explicit stop is an envelope, asserted above | AC2 | green | green |
| instrumented `TypingNotificationTest` (TLS MailboxServer + Peer, content-free wake through the real MsgrMessagingService, backgrounded): typing started then stopped, each `typing`-tagged, decoded (runtime typing map true, then false) and acked with an empty shade, no conversation opened; a text through the same wake posts exactly one | AC1, AC2 | new | see Commands |

The mutant (`if (result == ReceiveResult.TypingUpdated) return "m1"` in NotificationGate.candidate) was run once and
reverted; the gate source is unchanged by this ticket.

## Commands

All through the kit wrapper `python3 .claude/hooks/test_lifecycle.py run --workspace android-msgr-3-21-android --cwd
<worktree> --mode mutate ...`:

- `--phase core-test --resource build -- ./gradlew :core:test --tests app.msgr.core.groups.GroupTypingTest` — red
  before the GroupSender edit (above), then `:core:test --tests 'app.msgr.core.groups.*' --tests
  'app.msgr.core.messaging.Typing*'` green after.
- `--phase app-jvm --resource build -- ./gradlew :app:testDebugUnitTest --tests
  app.msgr.android.notify.MessageNotifierTypingTest --tests app.msgr.android.notify.NotificationGateTest` — 3 + 5
  tests green; the same command against the mutant: 3 failed (quoted above).
- `--phase lint-compile --resource build -- ./gradlew :core:compileTestKotlin :app:compileDebugUnitTestKotlin
  :app:compileDebugAndroidTestKotlin :core:detekt :app:detekt :core:ktlintCheck :app:ktlintCheck` — green.
- `--phase instrumented --resource device -- python3 scripts/ci/ui-tests.py --mode focused --receipt
  build/ui-selection.json -- ./gradlew mediumPhoneApi35DebugAndroidTest` — TypingNotificationTest is mapped in
  scripts/ci/ui-policy.json's notify feature; result: 31 classes selected, 177 tests, 0 failures, 0 skipped on mediumPhoneApi35 (BUILD SUCCESSFUL in 9m 23s);
  `TypingNotificationTest.typingStartAndStopThroughAWakePostNothingWhileARealMessageThroughTheSameWakePostsOne` passed
  (1.3 s); NotificationPreviewTest unchanged and green.

## Pending

The deployed relay sending no alert push for a `typing` item on the GROUP route (relay behavior) — docs/manual-tests.md,
"MSGR-3.21-ANDROID". No release or distribution is part of this ticket.
