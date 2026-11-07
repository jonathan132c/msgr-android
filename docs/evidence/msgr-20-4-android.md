# MSGR-20.4-ANDROID — In-app sounds toggle: evidence

## What changed

- :core `settings/Settings.kt`: `SettingKeys.IN_APP_SOUNDS` (`in_app_sounds`), `PrivacySettings.inAppSounds` (default
  on), `fromStored` beside notification_previews, `Settings.inAppSounds` flow and `setInAppSounds`. Stored as
  "true"/"false" in msgr.db's key/value settings table; no migration.
- :app `notify/MessageSounds.kt`: `MessageSoundPlayer` gains `soundsEnabled: () -> Boolean = { true }`, checked first
  by `incoming`, `sentText` and `sentAttachment`. `MessageSounds.follow(settings, scope)` follows in_app_sounds as a
  StateFlow (seeded by the first read); `MessageSounds.inAppSoundsOn()` reads it (on until a runtime follows) and is
  the production player's `soundsEnabled`.
- :app `messaging/Messaging.kt`: `build` calls `MessageSounds.follow(db.privacy, settingsScope)` beside
  `SettingsMessagingPrefs.follow`, in the same runtime-owned scope.
- :app `ui/privacy/`: `SwitchRow` gains an optional `caption` (ValueRow's caption tokens; no new MsgrDimens values);
  the In-app sounds row under Messages after Link previews and before Default timer; `PrivacyTags.IN_APP_SOUNDS`;
  `PrivacyActions.onInAppSounds` (default `Unit`); `PrivacyRoute` writes through Settings.
- Strings `privacy_in_app_sounds`, `privacy_in_app_sounds_caption`.
- MessageNotifier, the messages_v2 channel and its raw/notification sound: untouched.

## Decisions

- **One gate, per event.** The switch is read inside the player on every tone, so InAppBannerFeed.offer,
  ConversationRoute.onSend and AttachmentController.launchSend need no change. Off returns before MessageSoundGate
  and before the coalescing window, so the first arrival after turning it back on plays at once.
- **No main-thread database read.** onSend and launchSend run on the main thread, so the player reads a StateFlow the
  runtime follows (the SettingsMessagingPrefs precedent), not msgr.db. Every Privacy write emits through the same
  flow; the window between a write and the follower's emission is the flow's own propagation.
- **Subtitle wording.** Task 1 dictates "Play a sound for messages you send and receive while the app is open." and
  task 2 says the subtitle also says the system notification keeps sounding. Both hold: the dictated sentence is kept
  verbatim and followed by "Notifications keep their sound." (review round 1 nit; PrivacyScreenTest pins the text).
- **AC3's "unit test over MessageNotifier".** MessageNotifier needs a Context, NotificationManagerCompat and msgr.db,
  and the repo has no Robolectric, so InAppSoundsNotificationTest is a device-local JUnit test that drives the real
  notifier through LiveDelivery.drain with no activity resumed and reads the system's shade and channel. If the
  acceptance judge reads "unit test" as strictly JVM, this needs the spec author's decision.
- **AC1's "killed and relaunched".** InAppSoundsSettingTest relaunches in one process (closing msgr.db), where the
  MessageSounds follower survives, so the real kill is InAppSoundsForceStopTest, the third proof in
  scripts/device/force_stop_relaunch.py's PROOFS (MSGR-20.4-ANDROID / AC1, pid marker msgr-20-4-force-stop.pid),
  run by `:app:forceStopRelaunch` after the 3.17 and 3.20 proofs. `stage`: fresh install (msgr.db deleted, no
  in_app_sounds row), Privacy shows the switch on, tap, stored row "false", switch drawn off, pid published, Privacy
  held open until the host force-stops it. `verify` (new pid): stored row "false", Privacy draws the switch off, and
  after `Messaging.get` the new process's `MessageSounds.inAppSoundsOn()` (on by default, before any follower) reads
  off.

## Commands (from the worktree, through the kit's test_lifecycle.py wrapper)

1. `./gradlew :core:test --tests app.msgr.core.settings.SettingsTest :app:testDebugUnitTest
   --tests app.msgr.android.notify.MessageSoundsTest --tests app.msgr.android.notify.InAppSoundsFollowTest`
2. `./gradlew :core:compileTestKotlin :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :core:detekt
   :core:ktlintCheck :app:detekt :app:ktlintCheck` and `./gradlew :app:lintDebug`
3. `./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=
   app.msgr.android.PrivacyScreenTest,app.msgr.android.InAppSoundsSettingTest,app.msgr.android.InAppSoundsNotificationTest,
   app.msgr.android.MessageSoundFlowTest,app.msgr.android.NotificationChannelTest`

## Results

- 2026-11-07, command 1: green — SettingsTest 11/11, MessageSoundsTest 13/13 (10 existing unchanged + 3 new),
  InAppSoundsFollowTest 3/3.
- 2026-11-07, command 2: green (no detekt, ktlint or Android lint finding; every test source set compiles).
- 2026-11-07, command 3 on mediumPhoneApi35 (API 35): 25/25 green, 0 skipped — PrivacyScreenTest 17 (14 existing
  unchanged + 3 new), InAppSoundsSettingTest 2, InAppSoundsNotificationTest 1, MessageSoundFlowTest 3 (unchanged
  cases), NotificationChannelTest 2 (untouched). Its finalizer `:app:forceStopRelaunch` was green too
  (build/force-stop-relaunch.json); BUILD SUCCESSFUL in 5m 55s. Report:
  app/build/reports/androidTests/managedDevice/debug/allDevices/index.html.

### AC1 real force-stop (2026-11-07, Medium_Phone_API_35 read-only AVD, API 35)

- `python3 scripts/device/force_stop_relaunch.py --avd Medium_Phone_API_35 --only MSGR-20.4-ANDROID --receipt
  build/force-stop-relaunch-20-4.json`: green. `stage` ended "Process crashed." after its status 1 (the force-stop),
  `verify` "OK (1 test)" in the new process.
- `--only MSGR-3.17-ANDROID` (receipt build/force-stop-relaunch-3-17.json): green.
- `./gradlew :app:forceStopRelaunch`, twice: red both times on the FIRST proof (MSGR-3.17, unchanged by this ticket):
  its `stage` ended "Process crashed." before any test status line, so before any test code ran. Both runs shared
  the host with another lane's UI work (the test queue reported 1/2 UI units held by it); the same proof was green
  alone right after. A third, full direct run into build/force-stop-relaunch.json never got a device slot (queued
  1,183 s behind that lane, then cancelled), so that receipt is still the red gradle one and does not yet name the
  MSGR-20.4 proof. The gate's `instrumented` phase reruns `:app:forceStopRelaunch` and writes it.

### Review round 1: why the force-stop stage "crashed" (2026-11-07)

- Reproduced red: `python3 scripts/device/force_stop_relaunch.py --avd Medium_Phone_API_35 --only MSGR-20.4-ANDROID
  --receipt build/force-stop-relaunch-20-4-repair.json` and `...-repair-2.json`: exit 1, "stage ended before
  publishing its pid: INSTRUMENTATION_RESULT: shortMsg=Process crashed.", as in the reviewer's receipts.
- The crash buffer was empty (no exception). The driver now saves the system's kill lines per failed proof
  (`killLog`), and they name the cause: `am_anr: [0,2926,app.msgr.android,...,Process ProcessRecord{...} failed to
  complete startup]`, then `ActivityManager: Killing 2926:app.msgr.android/u0a207 (adj 0): bg anr` and "Crash of app
  app.msgr.android running instrumentation". CPU pressure at that moment was `some avg10=99.31` and memory pressure
  96.09, while lowmemorykiller was killing cached apps. The freshly cold-booted, read-only AVD was still running its
  post-boot work (GMS, Play Store, search). The app process could not finish bindApplication in time, so AMS killed
  it before any test code ran. Neither the test nor the app code caused it. The 3.17 proof's identical reds have
  the same shape.
- Fix (scripts/device/force_stop_relaunch.py): before each proof, after `pm clear`, the driver waits up to 300 s for
  the device's own load signal and records it under `settle`. That signal is CPU busy below 50 %, read from
  `/proc/pressure/cpu` when readable, or else as 100 - the idle share of toybox `top`'s second frame. The first
  version read only `/proc/pressure/cpu`, which the adb shell user cannot read (receipt
  build/force-stop-relaunch-20-4-repair-3.json: `cpuSomeAvg10: null`, no wait, two startup ANRs). If a stage dies
  and the events log holds this app's "failed to complete startup" ANR (`StartupAnr`), the driver settles and runs
  the stage again, at most twice more. Every attempt is recorded under `startupAnrs`. No other failure is retried.
  Host tests: test/test_force_stop_settle.py (the observed ANR line, both load sources, the bounded settle, the
  retry budget, never another failure), plus test/test_force_stop_shutdown.py unchanged.
- Post-fix, same AVD, same host and lane load: `--only MSGR-20.4-ANDROID --receipt
  build/force-stop-relaunch-20-4-repair-4.json` was green. It settled after 55 s (top, 39 % busy). On the first
  attempt the `stage` showed status 1, then "Process crashed." from the force-stop, with pid 4437 live before it.
  `verify` passed "OK (1 test)". All three proofs with no `--only` (`--receipt build/force-stop-relaunch-all-repair.json`,
  what `:app:forceStopRelaunch` runs): MSGR-3.17, MSGR-3.20 and MSGR-20.4 each green, with no startup ANR retried.
  That run once read busy as -11 %, because toybox's idle can exceed its %cpu total, so the reading is now clamped
  to 0..100 (pinned by test/test_force_stop_settle.py).
- Not rerun here: the gate's `instrumented` phase as a whole (`scripts/ci/ui-tests.py --mode focused ...
  mediumPhoneApi35DebugAndroidTest`). The workflow's Gate step runs it next.

### AC3 mutant red (2026-11-07, mediumPhoneApi35)

MessageNotifier.onOutcome was temporarily gated on the setting (`if (!privacy.inAppSounds) return` before the post)
and InAppSoundsNotificationTest run alone (`... -x :app:forceStopRelaunch
-Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.InAppSoundsNotificationTest`): FAILED with
`IllegalStateException: no matching notification for conversation within 10000 ms; last: null`. The mutant was
reverted; MessageNotifier.kt has no diff against origin/main.

### Reds against mutants (2026-11-07, command 1's :app half)

- **Check removed** (the MSGR-20.1 player body: no `soundsEnabled()` in `incoming` and `sentText`): 4 failed —
  `In-app sounds off silences an arrival and a sent text, …`: "an arrival on the chat list with the switch off ==>
  expected: <false> but was: <true>"; `the switch is read on every event, …`: per-step (incoming, outgoing) was
  `[(true, true), (true, true), (true, true), (true, true)]`; InAppSoundsFollowTest's on/off/on: `(false, true, true)`
  at the off step; and its stored-off-before-build case: "the first arrival ==> expected: <false> but was: <true>".
- **Cached binding** (`inAppSoundsOn` returning the value read once by `follow`, never the live flow; the MSGR-3.18
  lesson): `on, off, on through the Settings write path …` failed with `[(true, true, true), (true, true, true),
  (true, true, true)]` — the off write never reached the tones.
- Both mutants were reverted; the green results above are against the shipped code.

## Existing tests unchanged (AC4)

PrivacyScreenTest and MessageSoundsTest have only added lines: `PrivacyActions.onInAppSounds` has a default body, so
the existing recording fake compiles unchanged (the new cases use `object : PrivacyActions by actions`), and the new
player parameter is defaulted, so every existing 3-argument construction is unchanged. `RecordingSoundsRule`
(MessageSoundFlowTest.kt) gained an optional `soundsEnabled` constructor parameter defaulting to always-on; the
existing MessageSoundFlowTest cases are unchanged. NotificationChannelTest, NotificationGateTest and every
MessageNotifier/InAppBanner test are untouched. The full gate (`./gradlew build check`) is the workflow's Gate phase.

## Pending

The audible check (tones actually silent in the app while the system notification still sounds, including after a
real force-stop, whose persistence half InAppSoundsForceStopTest proves) cannot be established locally and is a pending step in docs/manual-tests.md.
