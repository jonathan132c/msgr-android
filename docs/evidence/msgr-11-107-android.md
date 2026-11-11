# MSGR-11.107-ANDROID — implementation evidence

Ticket: avoid main-thread SoundPool construction on the first send.

## Cause

`ConversationRoute`'s `onSend` (main thread) calls `MessageSounds.get(context).sentText(...)`. When no incoming
message had built the process-wide player yet, `get` built it there and then, and `SoundPoolOutput`'s constructor ran
`SoundPool.Builder().build()` plus both `pool.load` calls synchronously — on the main thread, inside the tap.

## What changed

- `notify/MessageSounds.kt`:
  - `SoundPoolOutput`'s constructor now only hands the build to one daemon worker thread (`msgr-sounds`, the
    `ToneRingbackPlayer` pattern). The worker builds the SoundPool, sets the load-complete listener and issues both
    loads. The SoundPool, its attributes (USAGE_NOTIFICATION_EVENT / CONTENT_TYPE_SONIFICATION), max streams, priority,
    volume and the two raw samples are unchanged.
  - `ToneQueue` (new, pure, one lock) decides which asked-for tones start: a tone asked for before its sample id exists
    or before its load completed waits and starts exactly once when both are true — "ids issued" and "load complete"
    can arrive in either order, since the worker has no Looper and SoundPool posts the callback on the main looper (as
    it did when built on main). Asking twice before the load plays once, a failed load drops the tone silently — the
    same behavior as the old `loaded`/`waiting` sets.
  - `MessageTone` names the two tones; `MessageSoundProbe` is a test-only listener (null in production, nothing
    recorded) reporting the pool's build thread and each `SoundPool.play` call.
  - `get` is documented main-safe. (Review round 1 removed an eager `MessageSounds.warm` from `Messaging.build`; see
    "Review round 1" below.)
- No change to `MessageSoundPlayer`, `MessageSoundGate`, the In-app sounds switch or the call sites.

## Tests

- New app JVM `notify/ToneQueueTest`: a send before the pool exists plays on load; a load completing before the ids
  are recorded still plays once issued; two asks play once; a ready tone starts at once; only the loaded tone starts;
  a failed load drops the tone silently.
- New instrumented `MessageSoundFirstSendTest`: `MessageSounds.player` null, the relay stand-in serves no envelope,
  a real tap on Send in Mara's conversation. Asserts, each on its own bounded signal (never a sleep):
  (a) the outgoing row is stored in msgr.db (handed to the outbox — the relay is a 404 stand-in, as in
  MessageSoundFlowTest) and no envelope was served before it; (c) SoundPool was built exactly once and not on
  `Looper.getMainLooper().thread`; (b) with the ringer on normal, the outgoing tone's `SoundPool.play` was called,
  once its sample loaded, and no other tone.
- Unchanged and still the "behaves as before" pins: MessageSoundsTest, MessageSoundGateTest, InAppSoundsFollowTest,
  MessageSoundFlowTest, InAppSoundsSettingTest, InAppSoundsNotificationTest.

## Commands and results

All runs go through `python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace android-msgr-11-107-android
--cwd <worktree> ... -- <command>` from the worktree.

### 1. Pre-fix — RED

Phase `prefix-red-2` (`--resource device`, Gradle managed device `mediumPhoneApi35`, Android 15 / API 35). Production
code was the reviewed code exactly — `SoundPoolOutput` building its pool in its constructor, no `warm` call — with only
the inert `MessageSoundProbe` calls added at the build and play sites; the new test was in place:

```
./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.MessageSoundFirstSendTest
```

Result: 1 test, 1 failed, `BUILD FAILED`, Gradle exit 1:

```
MessageSoundFirstSendTest > theFirstSendBeforeAnyIncomingMessageSendsPlaysItsToneAndBuildsSoundPoolOffTheMainThread FAILED
    java.lang.AssertionError: SoundPool was constructed on the main thread (main) expected not same
```

The assertions before it held: the sent row was stored, no envelope had been served, and SoundPool was built exactly
once — on the main thread, from onSend. The defect is reproduced. (An earlier phase, `prefix-red`, did not run: the test
did not compile — `'public' property exposes its 'internal' type argument` — fixed by making `SoundProbeRule`
internal.) The gate's `:app:forceStopRelaunch` finalizer ran after the test task and printed
`force_stop_relaunch: green`.

### 2. Post-fix — compile, lint, JVM

Phase `postfix-compile-lint-jvm`:

```
./gradlew :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:ktlintCheck :app:detekt :app:testDebugUnitTest --tests 'app.msgr.android.notify.*'
```

Result: `BUILD SUCCESSFUL`, Gradle exit 0. That covers both test source sets compiling, ktlint (main, test,
androidTest), detekt (debug and release), and every `notify` JVM test: the new ToneQueueTest plus the unchanged
MessageSoundsTest, MessageSoundGateTest, InAppSoundsFollowTest, NotificationGateTest, InAppBannerGateTest,
InAppBannerStateTest and the rest of the package.

### 3. Post-fix — instrumented

Phase `postfix-instrumented`, same managed device:

```
./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.MessageSoundFirstSendTest,app.msgr.android.MessageSoundFlowTest,app.msgr.android.InAppSoundsSettingTest,app.msgr.android.InAppSoundsNotificationTest
```

Result: 7 tests, 0 failed, 0 skipped, `BUILD SUCCESSFUL`, Gradle and lifecycle exit 0. The `:app:forceStopRelaunch`
finalizer printed `force_stop_relaunch: green` (its MSGR-20.4 proof builds the messaging runtime in a relaunched
process, so it runs the new `warm` call). MessageSoundFirstSendTest is green: SoundPool is built once, off the main
thread (on `msgr-sounds`). The unchanged MessageSoundFlowTest, InAppSoundsSettingTest and InAppSoundsNotificationTest
(which install a recording player and so never touch SoundPool) are green too. The test does not report which ringer
branch ran, so the outgoing-tone clause was asserted only if the emulator's ringer was on normal (the platform
default). The audible check on a real device is still the MSGR-20.1 step pending in docs/manual-tests.md.

### 4. Review round 1

The review found AC1's proof unreliable (one `Process crashed` run of
`MessageSoundFirstSendTest,MessageSoundFlowTest` beside two greens on the same tree), the outgoing-tone clause asserted
only under `if (ringerMode == RINGER_MODE_NORMAL)`, and (nit) an eager `MessageSounds.warm` in `Messaging.build` that
background-only runtimes also reach.

Pre-edit rerun of the reviewer's exact command (phase `targeted`, `--resource device`):

```
./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.MessageSoundFirstSendTest,app.msgr.android.MessageSoundFlowTest --console=plain
```

Result: 4 tests, 1 failed, `BUILD FAILED` — not the crash this time but
`MessageSoundFlowTest.aSentTextPlaysTheOutgoingToneOnceAndItsDeliveryReceiptNothing` at MessageSoundFlowTest.kt:105,
`ComposeTimeoutException: Condition still not satisfied after 10000 ms` (the sent row). Its logcat shows the launch's
pre-key refresh running from 20:07:18 to `prekey_refresh_unexpected_status` at 20:07:31 — longer than the row's 10 s
wait after the 20:07:22 tap — and, one second into that test, `System: A resource failed to call release`: the
SoundPool the previous test's player built, dropped by `MessageSounds.player = null`, being finalized. The original
crash's logcat was gone, so its cause stays unproven.

Changes:
- `Messaging.build` no longer calls `MessageSounds.warm`, and `warm` is gone: the pool is built only when a tone is first
  asked for, as before the ticket (the AC1 fix — building it on the worker — does not need the warm).
- `MessageSounds.reset()` drops the player and releases its SoundPool on the sounds worker (`SoundPoolOutput.release`,
  after the build, FIFO); `start` plays nothing after it. `SoundProbeRule` uses it at both ends instead of nulling the
  player, so no test leaves an orphaned pool to the finalizer.
- `MessageSoundRinger.normal` (null in production → AudioManager decides) is pinned to `{ true }` by `SoundProbeRule`,
  and the outgoing-tone clause is now asserted unconditionally.
- `MessageSoundFirstSendTest` and `MessageSoundFlowTest`'s send case call `mailbox.awaitLaunchPreKeyRefresh()`
  (InAppBannerFlowTest's helper) before the tap, so the row's bounded wait measures the send.

Post-fix: `./gradlew :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:ktlintCheck :app:detekt
:app:testDebugUnitTest --tests 'app.msgr.android.notify.*' -q` exit 0; the reviewer's command above: 4 tests, 0 failed,
`BUILD SUCCESSFUL`, `force_stop_relaunch: green`. One green run shows the repaired proof passes, not that the crash
can never recur; the full gate's instrumented run is the next observation.

### 5. Repair round 2

The round-1 fix's gate (`instrumented` phase, focused selection of 38 classes) went red at 46/191 on a test this
ticket does not touch: `InAppBannerPrivacyTest.previewsOffShowTheNameAndNewMessageAndTheTextIsNowhereInTheBanner`,
`ComposeTimeoutException: Condition still not satisfied after 10000 ms`, waiting for the banner after a synchronous
drain. Its logcat was not kept.

Pre-edit rerun of the four banner classes (phase `targeted`, `--resource device`):

```
./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.InAppBannerFeedTest,app.msgr.android.InAppBannerFlowTest,app.msgr.android.InAppBannerMuteTest,app.msgr.android.InAppBannerPrivacyTest --console=plain
```

Result: InAppBannerPrivacyTest green both cases. A different banner test went red instead:
InAppBannerFlowTest.kt:61, `banner shown 741 ms after the relay served the message (bound 500 ms;
BannerLatency(servedToShownMs=741, drainStartToServedMs=20, servedToDrainEndMs=256))`. By that test the process's
player already exists, so its tone takes the same `SoundPool.play` path as before the ticket. Two different timing
reds in banner tests, each green in the other run, do not point at a cause in this diff. The cause stays unproven.

Change: `SoundPoolOutput.build` now catches a RuntimeException from building the pool or issuing a load on the
`msgr-sounds` worker. It logs only the event name `message_sounds_unavailable` (`MsgrLogger`, ToneRingbackPlayer's
rule) and leaves the tones silent. Before the ticket such a throw failed only the caller. Uncaught on the worker it
would kill the process. That rules out one way the new code path could have caused the round-1 `Process crashed`.
It does not explain that crash.

Post-edit:
- `./gradlew :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin
  :app:ktlintCheck :app:detekt :app:testDebugUnitTest --tests 'app.msgr.android.notify.*' -q`: exit 0. The first
  attempt failed detekt MaxLineLength on two new comment lines, which were rewrapped.
- `./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.MessageSoundFirstSendTest,app.msgr.android.MessageSoundFlowTest,app.msgr.android.InAppBannerFlowTest,app.msgr.android.InAppBannerPrivacyTest --console=plain -q`:
  9 tests, 0 failed. The task still exited 1 because the `:app:forceStopRelaunch` finalizer went red. Its
  OnboardingForceStopTest `stage` crashed before publishing its pid with
  `java.lang.ArrayIndexOutOfBoundsException: length=640; index=-41 at androidx.compose.runtime.SlotWriter.moveSlotGapTo`.
  That crash came while the activity was being destroyed, in onboarding, which plays no tone. In the pre-edit run of
  this round the same finalizer printed `force_stop_relaunch: green`.

### 6. The gate

`./gradlew build check` and the full instrumented suite are the workflow's Gate phase; this implementation step did
not run them.
