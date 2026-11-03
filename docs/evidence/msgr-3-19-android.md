# MSGR-3.19-ANDROID — implementation evidence

Bug: typing indicators went out as prekey/ciphertext envelopes, so the relay sent an alert push while the sender was
only typing. This is MSGR-5.16-SERVER's report, and it kept reproducing after msgr-server PR #49 shipped.

## Root cause (proven in source)

msgr-server's no-wake decision for typing is keyed on the envelope `type` tag `typing` (`wakeKindOf`,
`WAKEABLE_TYPE_CODES`). The wire contract says that tag is the only thing the relay reads for push decisions. This
client never sent the tag. `MessageSender.encrypt` tagged `call` for call content and otherwise `prekey`/`ciphertext`
from libsignal's message type. `TypingSender` hands `Content.Typing` to the ordinary send, so every indicator reached
the relay as a message envelope and woke the recipient. `EnvelopeType.TYPING` was declared but never used on the send
path. On the receive side, `MessageReceiver.preKeyMessage` answered null (meaning "a SignalMessage") for every type
except `prekey` and `call`. So a `typing` envelope carrying a PreKeySignalMessage (the first contact) failed to
decrypt, which is the pre-fix red of test (b) below.

## Change

- `core/.../messaging/MessageReceiver.kt` (receive half, done first): `preKeyMessage` maps `EnvelopeType.TYPING` like
  `CALL`, through `preKeyMessageOrNull`, which tells a PreKeySignalMessage from a SignalMessage by parsing the bytes.
  The forged-sibling check (MSGR-7.2) already runs on every PreKeySignalMessage branch, so it covers typing as well.
  The `Content.Typing` dispatch to `TypingState` is unchanged, and an older peer's prekey/ciphertext typing envelope
  takes the same paths as before.
- `core/.../messaging/MessageSender.kt` (send half): `fixedTag(content)` maps `Content.Call` to `call`,
  `Content.Typing` to `typing`, and anything else to null. It is threaded through `deliver` → `attempt` → `encrypt` in
  place of the old `call: Boolean`. A non-null tag becomes the type of every device's envelope in the batch; null
  keeps libsignal's prekey/ciphertext. The sentSync batch stays untagged, and typing is never synced anyway
  (`isSynced`).
- `core/.../messaging/WireModels.kt`: `EnvelopeType` KDoc only.
- `Typing.kt` / `TypingTest.kt` are not edited. The Typing indicators privacy setting, Direct-only, muted, request and
  blocked rules, the 10 s window and stop-on-send all live in `TypingSender`, which is unchanged. `MessageSender.send`'s
  blocked guard still runs before any encrypt.

## Tests — `core/src/test/kotlin/app/msgr/core/messaging/TypingEnvelopeTest.kt`

The tests run on the FakeRelay + Party harness with real libsignal sessions and a pinned clock. Nothing sleeps.

| Test | AC | Pre-fix | Post-fix |
|---|---|---|---|
| (a) `typing started and stopped submit batches whose every item has type typing`: Bob on two devices sharing one identity; Started in the fresh-session (PreKeySignalMessage) form, Stopped in the established (SignalMessage) form; both devices apply each one | AC1 | **RED**: `fresh batch types ==> expected: <[typing, typing]> but was: <[prekey, prekey]>` (line 75) | green |
| (b) `a typing-typed prekey-form envelope applies the indicator`: a PreKeySignalMessage processed under type `typing`; must be `TypingUpdated`, not `DecryptFailed` | AC3 | **RED**: `expected: <[TypingUpdated]> but was: <[DecryptFailed(reason=Invalid)]>` (line 109) | green |
| (c) `a typing-typed ciphertext-form envelope applies the indicator`: a SignalMessage under type `typing` | AC3 | green (declared pin: the null branch already read a SignalMessage) | green |
| (d) `a typing document in a prekey or ciphertext envelope from an older peer still applies` | AC3 | green (compatibility pin) | green |
| (e) `a text sent after typing is still prekey or ciphertext, never typing`: the unanswered text is `prekey`, the answered one `ciphertext` | AC2 | green (no-regression pin) | green |

AC4 is pinned by the existing, unmodified `TypingTest` (setting off, muted/request/blocked, 10 s window, stop-on-send)
and `MessageRequestTest`. They run in the full `:core` suite, along with `TwoPartyMessagingTest` (texts still
prekey→ciphertext; a typing exchange still sets the flag), `SelfSyncSendTest` and the MSGR-8.2 call-tag tests
(`CallSignalingTwoPartyTest`).

## Commands (from the kit root, worktree as `--cwd`)

```
# pre-fix red: only TypingEnvelopeTest.kt added
python3 .claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode mutate \
  --phase core-test-prefix-red --timeout 1800 --resource build -- \
  ./gradlew :core:test --tests app.msgr.core.messaging.TypingEnvelopeTest
# -> BUILD FAILED, 5 tests completed, 2 failed: (a) at :75 and (b) at :109 as above; (c), (d), (e) passed

# post-fix
... --phase core-test-postfix --resource build -- ./gradlew :core:test --tests app.msgr.core.messaging.TypingEnvelopeTest
# -> BUILD SUCCESSFUL, 5/5
... --phase core-suite --resource build -- ./gradlew :core:test
# -> BUILD SUCCESSFUL (whole :core suite, incl. TypingTest, TwoPartyMessagingTest, SelfSyncSendTest, CallSignalingTwoPartyTest)
... --phase core-lint --resource device -- ./gradlew :core:detekt :core:ktlintCheck --continue
# -> BUILD SUCCESSFUL
```

## Cross-repo hand-off — contracts/msgr-3-19-android.yaml

AC1 crosses into msgr-server, so the producer half is declared as a contract proposal: `put-messages-envelope-type`
exposes `messages[].type` on PUT /v1/messages/{aci} with the exact wire enum `[prekey, ciphertext, typing, call]`, and
the record states which content maps to which tag (typing → `typing` on every item, call → `call`, everything else
prekey/ciphertext). The consumer half is cited there from msgr-server `origin/main` (read only, not edited):
`ENVELOPE_TYPING = 'typing'` in src/messages/envelope-type.ts, `wakeKindOf(request.body.messages[i])` returning
`'none'` for `typing` in src/messages/routes.ts (decided per device item, so every item must carry the tag), and
`WAKEABLE_TYPE_CODES` without typing in src/messages/message-store.ts. msgr-server publishes no messages contract record,
so `dependsOn` is empty (preflight refuses a dependency on an unpublished contract).

```
python3 .claude/skills/run-ticket-lane/engine/contract_gate.py subprojects/boards/MSGR MSGR-3.19-ANDROID \
  --worktree <worktree> --json
# -> severity safe, breaking false, error false ("no consumers in the store")
```

## Deferred observation — PENDING

AC1's end-user clause has not been observed: a backgrounded or closed recipient gets no alert push while the sender
only types. The local proof stops at the client-owned signal, which is the `typing` tag on every item of every typing
batch. The wake decision itself belongs to the deployed msgr-server (PR #49). The observation needs two registered
devices, push enabled, against the live relay. It is **not** reported as passed here. Likewise, AC3's "renders" is
proven at `TypingState.isTyping`, the observable that MSGR-3.16's `TypingIndicator` row composes from. That row's
instrumented pins (`ConversationTypingTest`) are outside `./gradlew build check`, and this change touches no UI.

## Rollout note

Until a peer updates, it reads a `typing`-typed envelope as a SignalMessage. For the session's first envelope that
fails to decrypt, and for later ones it applies as before. In the worst case an un-updated peer shows no indicator for
that one envelope. That is acceptable for an ephemeral signal, and it never loses a message, because texts keep their
prekey/ciphertext tag (test (e)).
