# MSGR-20.4-ANDROID — In-app sounds toggle: evidence

## Repair on ffc9a1f (2026-11-09, PR #100 review round 2 — AC1/AC4 startup ANR)

- **Cause read from the receipts (not reproduced live this round):** both AC1 receipts on ffc9a1f
  (proofs/force-stop-relaunch-20-4-ffc9a1f.json and -run2.json) are red with this app's "failed to complete startup"
  ANR before `stage` published its pid. run2 "settled" on its FIRST reading (toybox top, cpuBusy 0.0); within 30 s
  webview, gms and wellbeing also ANR'd, the ANR dump shows `/proc/pressure/cpu some avg10=99.54`, io 43.8 %, the
  app at 6.2 % CPU with 30034 minor / 120 major faults, and top shows a 2 GB AVD (2022448K) with 161 MB free, 487 MB
  of swap in use and kswapd0 at 22.5 %. The first receipt ran the full 300 s and recorded settled at 48.0 %. So the
  old settle signal — one CPU reading under 50 % — let the proof start into a swapping, post-boot device. AC4's red
  instrumented phase is finalized by this same proof (`:app:forceStopRelaunch`), so it is the same defect.
- **Change (scripts/device/force_stop_relaunch.py):** settle = `SETTLE_QUIET_SAMPLES` (3) consecutive samples, 5 s
  apart, each CPU-quiet AND MemAvailable ≥ 300 MB AND no dex2oat; an unsettled wait prints a named warning. On the
  driver's own `--avd` emulator only, `BACKGROUND_PACKAGES` are disabled before install (`quieted` in the receipt;
  the AVD is read-only, so nothing persists; `--serial` devices are untouched). Both APKs are AOT-compiled after
  install. Unchanged: every startup ANR fails the proof, no retry, logcat never cleared.
- **Pre-fix red** (`python3 test/test_force_stop_settle.py` with the new QuiescenceTest/DeviceSetupTest against
  ffc9a1f's script): `FAILED (failures=2, errors=8)` — e.g. quiet CPU with MemAvailable 120 MB settled after one
  `cpu pressure` probe and never read /proc/meminfo; no named warning when unsettled; `drive()` had no disposable
  setup. **Post-fix:** `Ran 27 tests ... OK`.
- **Still pending (controller):** a fresh green
  `python3 scripts/device/force_stop_relaunch.py --avd Medium_Phone_API_35 --only MSGR-20.4-ANDROID` receipt, the
  focused `ui-tests.py` run and the full instrumented gate on the final tree. AC1 and AC4 are NOT proven by this
  change. If the proof stays red with `settle[].settled: true`, the startup ANR is the app's (diagnose
  `MsgrApp.onCreate`); if it stays red with `settled: false`, the 2 GB `Medium_Phone_API_35` AVD needs more RAM
  (`hw.ramSize`, a local AVD setting outside this repo) — a human decision.

## Repair on 4fcbde5b (2026-11-09, PR #100 review round 1)

- **Logcat nit:** `drive()` in scripts/device/force_stop_relaunch.py no longer runs `logcat -b all -c` before each
  proof, which wiped the logs of a device passed with `--serial`. Each proof now records a start cursor
  (`logcatSince` = the device's `date +%s` as `-T <epoch>.000`). The startup-ANR events read, `crashLog` and
  `killLog` all read from that cursor, and when the device clock cannot be read they read without one and still
  clear nothing. `killLog` keeps only lines that name `app.msgr.android` or that the staged pid logged.
- **Pre-fix red** (`python3 test/test_force_stop_settle.py`, against 4fcbde5b plus the new `LogcatCursorTest`):
  `FAILED (failures=4)`. The failures were `('logcat', '-b', 'all', '-c')` issued, 3 logcat reads with no `-T`, a
  killLog that still held the `com.android.vending` kill line, and a clear issued even with an unreadable clock.
  **Post-fix:** `Ran 18 tests ... OK`.
- **AC4 (instrumented gate phase red twice on 4fcbde5b, both after a startup ANR):** no source change can fix this,
  and the startup-ANR retry stays removed. AC4 still needs a green, non-UP-TO-DATE run of
  `python3 scripts/ci/ui-tests.py --mode focused --receipt build/ui-selection.json -- ./gradlew
  mediumPhoneApi35DebugAndroidTest --console=plain`, with `:app:forceStopRelaunch` passing, on the committed head
  (dirty=false), on a quiet host. `build/force-stop-relaunch.json` must show all three proofs green and no
  `startupAnrs`. If the ANR recurs while the settle reading is under 50 % busy, it is a real startup regression
  (diagnose `MsgrApp.onCreate`); read the receipt's `killLog`/`crashLog` before any re-run. No such receipt exists
  for this revision yet.

## Earlier repair status (2026-11-08)

- **Startup ANRs (thread PRRT_kwDOU_Np6c60-AST):** removed all startup-ANR retries from the force-stop driver.
  The bounded CPU settle happens before one attempt; any startup ANR is recorded and re-raised, so the proof and
  command stay red even under high load. Aggregate CPU cannot distinguish device contention from an app regression.
  `test/test_force_stop_settle.py` now covers busy, quiet and unreadable load, a later attempt that would pass,
  verification failures, diagnostics/cleanup, and a successful first attempt.
- **AC3 (thread PRRT_kwDOU_Np6c60-ASe):** replaced the NotificationGate/source-scan substitute with a JVM test
  calling `MessageNotifier.createChannel` and `MessageNotifier.onOutcome` themselves. Real Settings writes toggle
  in_app_sounds on/off/on; Robolectric's NotificationManager is read back for the posted conversation, body and
  `messages_v2` channel, whose sound URI, audio attributes and importance must remain unchanged. Only the database
  collaborators are mocked. Production MessageNotifier needs no change.
- **Unit-test compilation repair:** the supplied investigation reports unresolved `org.junit` imports in the new
  notifier test at `:app:compileDebugUnitTestKotlin`. JUnit 4 was available only through the runtime-only Vintage
  engine, while Robolectric's Gradle metadata did not export it to the compile classpath. Added a separate catalog
  pin for `junit:junit:4.13.2` and `testImplementation(libs.junit4)` in `:app`. The Jupiter version, JUnit Platform,
  Vintage runtime engine and Android resource inclusion are preserved. This diagnosis has not been reproduced
  locally in this model step; both unit-test variants and the two real-notifier tests still await the controller.
- The new test dependencies are JVM-only: Robolectric 4.14.1 (MIT, Android framework shadows and instrumented
  Android SDK artifacts), Mockito 5.18.0 (MIT, Byte Buddy/Objenesis for final Kotlin collaborators), JUnit 4.13.2
  (EPL-1.0, runner/annotation API; Hamcrest matcher dependency), and JUnit Vintage 5.12.2 (EPL-2.0, executes
  Robolectric's JUnit 4 runner alongside the existing Jupiter suite). Versions
  live in the catalog; merged resources are enabled for unit tests. No dependency enters an APK or adds a manifest
  component or permission. Dependency setup belongs to the controller.
- **AC1 (thread PRRT_kwDOU_Np6c60-ASZ): pending an explicit device receipt.** The existing Compose stage/verify
  proof and force-stop finalizer are wired; ordinary instrumentation deliberately skips those halves. No source
  change can supply the missing execution evidence. Run the real host-driven proof below and retain its receipt.
- **AC4 / gantry/local-ci: pending the controller's Gate.** The feedback names stale/incomplete local-CI proof,
  with no runnable targetedVerify command. Historical runs below do not establish acceptance on this repair.
- No setup, builds, test compilation, tests, lifecycle commands or device checks were run in this model step,
  as instructed. There is no pre-edit local red observation; the diagnostic verdict is `cause-unproven`.

Targeted checks for the controller, all **unrun** in this repair (commands relative to the worktree):

1. `python3 test/test_force_stop_settle.py`
2. `./gradlew :app:compileDebugUnitTestKotlin :app:compileReleaseUnitTestKotlin :app:compileDebugAndroidTestKotlin`
3. `./gradlew :app:testDebugUnitTest --tests app.msgr.android.notify.MessageNotifierInAppSoundsIndependenceTest`
4. `python3 scripts/device/force_stop_relaunch.py --avd Medium_Phone_API_35 --only MSGR-20.4-ANDROID --receipt build/force-stop-relaunch-20-4-repair3.json`

The controller also owns the complete gate and its local-CI receipt. AC1, AC3 and AC4 remain unverified for this
revision until their checks finish. The real-phone audible observation in docs/manual-tests.md remains pending.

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
- **AC3's "unit test over MessageNotifier".** The required proof is now a JVM test over the actual notifier with
  Robolectric (see current repair status). InAppSoundsNotificationTest remains additional device coverage through
  LiveDelivery.drain, decryption and the real system notification manager. No alternative interpretation of the
  required proof or spec decision is needed.
- **AC1's "killed and relaunched".** InAppSoundsSettingTest relaunches in one process (closing msgr.db), where the
  MessageSounds follower survives, so the real kill is InAppSoundsForceStopTest, the third proof in
  scripts/device/force_stop_relaunch.py's PROOFS (MSGR-20.4-ANDROID / AC1, pid marker msgr-20-4-force-stop.pid),
  run by `:app:forceStopRelaunch` after the 3.17 and 3.20 proofs. `stage`: fresh install (msgr.db deleted, no
  in_app_sounds row), Privacy shows the switch on, tap, stored row "false", switch drawn off, pid published, Privacy
  held open until the host force-stops it. `verify` (new pid): stored row "false", Privacy draws the switch off, and
  after `Messaging.get` the new process's `MessageSounds.inAppSoundsOn()` (on by default, before any follower) reads
  off.

## Historical commands (earlier revisions, through the kit's test_lifecycle.py wrapper)

1. `./gradlew :core:test --tests app.msgr.core.settings.SettingsTest :app:testDebugUnitTest
   --tests app.msgr.android.notify.MessageSoundsTest --tests app.msgr.android.notify.InAppSoundsFollowTest`
2. `./gradlew :core:compileTestKotlin :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :core:detekt
   :core:ktlintCheck :app:detekt :app:ktlintCheck` and `./gradlew :app:lintDebug`
3. `./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=
   app.msgr.android.PrivacyScreenTest,app.msgr.android.InAppSoundsSettingTest,app.msgr.android.InAppSoundsNotificationTest,
   app.msgr.android.MessageSoundFlowTest,app.msgr.android.NotificationChannelTest`

## Historical results (earlier revisions; not current acceptance evidence)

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
  it before any test code ran. Those observations did not distinguish device contention from application startup
  work; the current repair treats every startup ANR as a failure. The 3.17 proof's identical reds had the same shape.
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

### Review round 2: the startup-ANR retry needs load evidence (2026-11-07)

- Finding: the retry fired on any "failed to complete startup" line, which AMS prints for a loaded host AND for an
  app whose own startup blocks its main thread, and `await_settled` never fails, so an intermittent startup
  regression could be retried green inside the gate's `instrumented` phase.
- Red before the change: `python3 test/test_force_stop_settle.py` with the rewritten RetryTest against round 1's
  drive(): 3 failed — a quiet (5 %, settled) and an unreadable (None) reading both "StartupAnr not raised" (retried
  green), and the busy case had no `retriedAfterStartupAnr`/warning.
- Rule at that revision (superseded by the current repair): a stage killed by a startup ANR ran again,
  still at most STARTUP_ANR_RETRIES times, only when the settle reading taken just before that attempt, or a reading
  taken right after the ANR (recorded under `anrLoad`), is at or above SETTLE_CPU_BUSY. An unreadable reading is no
  evidence. Otherwise the ANR re-raises at once and the proof is red. Every attempt still records `settle` and
  `startupAnrs`; a rescued proof sets `retriedAfterStartupAnr`, adds to the receipt's `startupAnrRetries`, and prints
  "force_stop_relaunch: warning: ... proof went green only after N startup ANR retry(ies)" on stderr. This policy
  could still hide an intermittent app regression under load and has been removed, not loosened again.
- Post-change: test/test_force_stop_settle.py 13/13 green (busy before → retried green and loud; busy right after →
  retried; quiet → not retried, red; unreadable → not retried; budget exhausted → red; other failures never retried;
  the busy settle records come from the real await_settled path with the clock advanced to its timeout).
- Post-change, on the device: `python3 scripts/device/force_stop_relaunch.py --avd Medium_Phone_API_35 --only
  MSGR-20.4-ANDROID --receipt build/force-stop-relaunch-20-4-repair2.json`: green on the first attempt (settled at
  14 % busy, staged pid 4725, `verify` "OK (1 test)"), no startup ANR, no retry.
- Post-change, the gate's `instrumented` phase (AC4): `python3 scripts/ci/ui-tests.py --mode focused --receipt
  build/ui-selection.json -- ./gradlew mediumPhoneApi35DebugAndroidTest --console=plain`: BUILD SUCCESSFUL (exit 0).
  The focused selection (43 classes) ran on mediumPhoneApi35 with 0 failed and 2 skipped, on the same sources. That
  result came from an earlier invocation that the harness stopped inside the finalizer. The run that exited 0 found
  `mediumPhoneApi35DebugAndroidTest` UP-TO-DATE and reused it. Its finalizer
  `:app:forceStopRelaunch` (receipt build/force-stop-relaunch.json) was green for all three proofs. MSGR-3.20 and
  MSGR-20.4 passed on the first attempt (settled at 44 % and 8 % busy). MSGR-3.17 (not changed by this ticket) went
  green only after 2 startup-ANR retries, and the new rule reported it loudly: stderr printed "force_stop_relaunch:
  warning: MSGR-3.17-ANDROID AC5 proof went green only after 2 startup ANR retry(ies)" and the receipt has
  `startupAnrRetries: 2`. Each retry had load evidence. The readings taken right after the ANRs (`anrLoad`) were 80 %
  and 74 % busy, and the settle before the third attempt timed out at 95 %. The host was shared with another lane's
  UI work at the time.

### Review round 2: AC3 at unit level (2026-11-07)

These were results of the old NotificationGate/source-scan substitute, which did not meet AC3. That test has been
replaced with the real-notifier JVM test; its execution is pending.

- `./gradlew :app:testDebugUnitTest --tests app.msgr.android.notify.MessageNotifierInAppSoundsIndependenceTest`:
  4/4 green (test-results TEST-app.msgr.android.notify.MessageNotifierInAppSoundsIndependenceTest.xml).
- Mutant red: with `if (!privacy.inAppSounds) return` temporarily added to MessageNotifier.onOutcome, the source
  guard failed "expected: <[]> but was: <[inAppSounds]>"; the mutant was reverted and MessageNotifier.kt has no diff
  against origin/main.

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
existing MessageSoundFlowTest cases are unchanged. NotificationChannelTest, NotificationGateTest and the pre-existing
banner tests are untouched. MessageNotifierInAppSoundsIndependenceTest is replaced as described above. The full gate
(`./gradlew build check`) and the instrumented phase are the workflow's Gate phase. Neither has a receipt on the
2026-11-09 repair's committed head yet (see the top of this file).

## Pending

The current revision's real-force-stop Compose proof (AC1), real-notifier JVM proof (AC3), and complete gate (AC4),
including the instrumented phase with `:app:forceStopRelaunch`, await controller execution on the committed head. The audible check (tones actually silent in the app while the system notification still
sounds, including after a real force-stop) remains a pending step in docs/manual-tests.md.
