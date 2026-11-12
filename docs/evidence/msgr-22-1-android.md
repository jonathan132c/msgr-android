# MSGR-22.1-ANDROID — Typing in the chat list: evidence

Design of record: `design/msgr/ChatListTyping.dc.html` on the MSGR board (the "Typing in the chat list" artboard). Its
CSS is quoted verbatim in `app/src/main/kotlin/app/msgr/android/ui/theme/ChatListTypingDimens.kt`, the one place the
visual values live: accent text (#C8F169, the existing `MsgrColors.accent`) at 15 sp weight 500; three 4 dp accent
circles 3 dp apart, 4 dp above the line's bottom; a 3 dp rise, 50 % -> 100 % opacity, 1.2 s ease-in-out, 150 / 300 ms
staggers; a 180 ms ease-out swap-in from 3 dp below; 90 % static dots with animations removed.

One deliberate time-origin choice: the ticket pins dot 1's crest at 0 ms, dot 2's at 150 ms and dot 3's at 300 ms of the
row's clock, so `ChatListTypingMotion` starts each dot's keyframe at its 30 % crest instead of at 0 %. A running loop is
the artboard's keyframe exactly (same curve, same 150 ms stagger, same 1.2 s period).

## Decisions

- One map, `TypingState`, keyed by `TypingScope` (`Direct(peerAci)` for a 1:1 conversation — one direct conversation
  per aci — and `Group(groupId)`, the group conversation's row id). Filing a signal needs no store lookup; a signal from
  someone with no conversation belongs to no row the list draws.
- `TYPING_CLEAR_MS` (15 s, receiver) is split from `TYPING_SEND_INTERVAL_MS` (10 s, sender cadence, unchanged).
- Group typing is sent through `GroupSender.send` (MSGR-6.2's path); the group envelope keeps type `ciphertext`, like
  every group envelope today — the PUT /v1/groups/{id}/messages body is unchanged.
- A present but unsafe `groupId` makes the typing document Unsupported (the group documents' rule), never a 1:1 signal.
  An unknown (well-formed) `groupId` is ignored at the store: no entry changes and no conversation is opened.
- The render gate (typing_indicators on, not blocked / muted / request) is applied at render
  (`ChatListTyping.labels`), so entries stay as received; the switch is followed from msgr.db's settings, so turning it
  off hides a row that is already showing typing.
- While a row shows typing its badge drops its own description, so the merged row reads ONE description ending with
  the typing text ("Mara Okafor, 14:06, 2 unread, typing"); no live region.

## Pre-fix red (the one named regression)

MSGR-3.6's auto-clear assertion in `core/src/test/kotlin/app/msgr/core/messaging/TypingTest.kt` was rewritten to the
15 s window (still typing at 10,000 and 14,999 ms, cleared at 15,000 ms). The red was taken as a behaviour mutant —
the new code with `TYPING_CLEAR_MS = 10_000L`, i.e. the pre-change window — rather than the pre-change source, whose
API (per-peer `TypingState`) the rewritten file no longer compiles against:

```
./gradlew :core:test --tests app.msgr.core.messaging.TypingTest      (mutant: TYPING_CLEAR_MS = 10_000L)
TypingTest > a received started clears itself 15 s later on the clock, and stopped clears it at once() FAILED
    org.opentest4j.AssertionFailedError at TypingTest.kt:110            ("not typing 10 s after started")
TypingTest > the sender's cadence stays 10 s while the receiver's clear is 15 s() FAILED
12 tests completed, 2 failed — BUILD FAILED
```

The mutant was reverted (`TYPING_CLEAR_MS = 15_000L`) before any further run. The other new tests exercise new
behaviour (the group `groupId`, the per-conversation map, the chat-list row) that does not exist before the change, so
no pre-change red is claimed for them.

## Commands and results

All through `.claude/hooks/test_lifecycle.py run` (the build queue), macOS host, JDK 17.

| Command | Result |
| --- | --- |
| `./gradlew :core:test --tests …TypingTest --tests …TypingEnvelopeTest --tests …TwoPartyMessagingTest --tests …GroupTypingTest --tests …GroupMessagingTest --tests …TypingLabelTest --tests …ContentCodecTest --tests …ContentSchemaVectorsTest --tests …MessageRequestTest` | green: TypingTest 12, TypingEnvelopeTest 6, TwoPartyMessagingTest 12, GroupTypingTest 6, GroupMessagingTest 9, TypingLabelTest 6, ContentCodecTest 30, ContentSchemaVectorsTest 8, MessageRequestTest 6 — 0 failures |
| `./gradlew :core:test --tests …TypingTest` with the 10 s mutant | red as above (the pre-fix red) |
| `./gradlew :app:testDebugUnitTest --tests …ChatListTypingMotionTest --tests …TypingAnimationTest :app:compileDebugAndroidTestKotlin` | green: ChatListTypingMotionTest 5, TypingAnimationTest 4; androidTest sources compile |
| `./gradlew --continue :core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck :app:lintDebug :app:compileDebugAndroidTestKotlin :core:test --tests …GroupTypingTest …GroupMessagingTest …TypingLabelTest …ContentCodecTest …TypingTest :app:testDebugUnitTest --tests …ChatListTypingMotionTest` | BUILD SUCCESSFUL (after fixing the findings of the first lint run: two detekt complexity/return-count, line lengths, ktlint body-expression wraps, two unused imports) |

## Pending (not claimed by this repo's local runs)

- The instrumented `ChatListTypingTest` / `ChatListTypingDotsTest` / `ConversationTypingTest` on the
  `mediumPhoneApi35` managed device, and the full gate `./gradlew build check`, are the workflow's Gate/PROVE steps.
- Byte parity of `typing-started-group` / `typing-stopped-group` with the iOS (MSGR-22.2-IOS) and desktop
  (MSGR-22.3-DESKTOP) repos is a cross-repo observation.
- Real-device TalkBack read-back, motion feel and the artboard comparison: docs/manual-tests.md.
