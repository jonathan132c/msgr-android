# MSGR-8.9-ANDROID — outgoing-call ringback: evidence

## What changed

- `app/src/main/kotlin/app/msgr/android/calls/RingbackPlayer.kt` (new): `RingbackRule.plays` (pure: an outgoing call
  in OutgoingRinging), the `RingbackPlayer` seam, and `ToneRingbackPlayer` (ToneGenerator TONE_SUP_RINGTONE on
  STREAM_VOICE_CALL, MODE_IN_COMMUNICATION while playing, speaker for video unless another route is current, built on a
  worker thread, synchronous stop that also cancels a start still being built).
- `CallRuntime`: `CallView.ringbackPlaying`; the player synced under one lock after every machine transition; a
  synchronous stop in onSignal's Answered branch before the answer's `applyAnswer` is launched; a stop in `finish()`.
  The production player is the constructor default, so the single construction site (`Messaging.build`) is unchanged.

## Proofs

| Proof | Command (through the kit's lifecycle wrapper) | Result |
| --- | --- | --- |
| Pure rule (JVM) | `./gradlew :app:testDebugUnitTest --tests app.msgr.android.calls.RingbackRuleTest` | see below |
| Instrumented, managed device mediumPhoneApi35 | `./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.CallRingbackTest` | see below |
| Audible tone, routing, call volume (real phones) | docs/manual-tests.md "MSGR-8.9-ANDROID" | **pending** — not run |

`CallRingbackTest` covers: voice ringing plays (AC1); video ringing plays with the video routing flag (AC2); on answer
the recorded stop precedes the answer's launch on the runtime's scope, the call stays Connected past the ring-timeout
window and the player started exactly once (AC3); callee decline (a remote Hangup, endReason RemoteHangup), busy
(RemoteBusy), unanswered timeout on the pinned clock (Timeout) and the caller's hangup (LocalHangup) each stop it and
publish `ringbackPlaying = false` (AC4); and the production `ToneRingbackPlayer` plays until stopped, ignores a second
start, survives a stop racing its start, and restores the audio mode.

## Pre-change red

Against the pre-change code the new tests do not compile: `CallView.ringbackPlaying`, `RingbackPlayer` and the
constructor parameter do not exist — the behavior was absent. The AC3 ordering assertion is the one a weaker
implementation could pass vacuously: with the stop only in `afterMachine()` (which runs after
`scope.launch { applyAnswer }` in `onSignal`), the recorded event order is `dispatch, stop`, and
`ringback stopped before the answer's media was launched` fails.

## Results

Recorded on 2026-11-02 by the implementation run (Gradle managed device `mediumPhoneApi35`, Medium Phone, API 35).
Anything not listed here was not run.

- `./gradlew :app:testDebugUnitTest --tests app.msgr.android.calls.RingbackRuleTest :app:compileDebugAndroidTestKotlin`
  — exit 0.
- `./gradlew :app:detekt :app:ktlintCheck :app:lintDebug :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin`
  — exit 0, after one detekt MaxLineLength finding in RingbackPlayer.kt was fixed.
- `./gradlew :core:test` — exit 0 (:core is unchanged).
- AC3 mutant (the synchronous stop removed from onSignal's Answered branch, so only `afterMachine()` stops it),
  `-Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.CallRingbackTest#answerStopsTheRingbackBeforeTheAnswerIsAppliedAndItNeverRestarts`
  — **red**: `java.lang.AssertionError: ringback stopped before the answer's media was launched: [dispatch, stop]`.
  In that run the task's `:app:forceStopRelaunch` finalizer also went red. OnboardingForceStopTest's `verify` half
  crashed inside Compose `SlotWriter.moveSlotGapTo` while the activity was destroyed. That test touches no call code,
  and the finalizer was green on both runs of the real change.
- After the mutant was reverted, `./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.CallRingbackTest`
  — **green**: "mediumPhoneApi35 Tests 8/8 completed. (0 skipped) (0 failed)", BUILD SUCCESSFUL. An earlier run on the
  same source was also 8/8.
- The full gate `./gradlew build check` was not run here. It is the workflow's own Gate step.
- The audible tone, its route and the call-volume control: **pending** (docs/manual-tests.md).
