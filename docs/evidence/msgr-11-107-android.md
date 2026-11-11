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
  - `MessageSounds.warm(context)` builds the player early; `get` is documented main-safe.
- `messaging/Messaging.kt`: `build` calls `MessageSounds.warm(app)` beside `MessageSounds.follow`, so the samples are
  normally loaded before the first send. A send before that still never blocks: it only queues its tone.
- No change to `MessageSoundPlayer`, `MessageSoundGate`, the In-app sounds switch, the call sites or any existing test.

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

### 4. The gate

`./gradlew build check` and the full instrumented suite are the workflow's Gate phase; this implementation step did
not run them.
