# MSGR-11.137-ANDROID — implementation evidence

Ticket: two review nits left from MSGR-20.4-ANDROID (the In-app sounds switch). Acceptance: each nit is addressed in
the diff or declined with a reason, the gate passes, and nothing beyond the nits changes. Both nits are addressed. One
edge of nit 1 is declined below, with the reason.

## The nits and what changed

| # | Nit | Change |
| --- | --- | --- |
| 1 | `scripts/device/force_stop_relaunch.py:397`: a failed proof's `crashLog` held the whole crash buffer (`logcat -d [-T cursor] -b crash`), every app's crashes included, while `killLog` was already filtered to this app | `drive()` now passes the crash-buffer read through the same `own_lines(log, record.get('stagedPid'))` filter as `killLog`, before the `[-6000:]` tail. A line is kept when it names `app.msgr.android` or its logcat pid column is the staged pid. No new logcat read is added (still exactly two per failed proof), and `killLog` is unchanged |
| 2 | `MessageSounds.follow` opened a second subscription to the settings storage, and `Messaging.build` waited for its first read after `SettingsMessagingPrefs.follow`'s own first read | `Messaging.build`'s two followers moved into `messaging/MessagingSettings.kt`'s `followMessagingSettings(settings, scope)`. It calls `settings.privacy.stateIn(scope)` ONCE (one collection of SettingsDao's flow, one first read). The result feeds :core's new `SettingsMessagingPrefs.of(privacy)` (`follow` now delegates to it) and the new `MessageSounds.follow(privacy: StateFlow<PrivacySettings>, scope)`. That overload maps the shared hot StateFlow (`privacy.map { it.inAppSounds }.stateIn(scope)`), which returns at once with the stored value. `MessageSounds.follow(Settings, scope)` stays and delegates. `followedInAppSounds` keeps its type `StateFlow<Boolean>`, so InAppSoundsSettingTest and RecordingSoundsRule compile unchanged |

Declined (nit 1 edge): stack lines of a crash in the `verify` half are not kept by pid. That half runs in a new process
whose pid the record does not hold (`stagedPid` is the stage's). So only that crash's lines that name the package are
kept: the `Process: app.msgr.android, PID: N` header and any frame in an `app.msgr.android` class. Keeping its other
stack lines would need either the verify pid published to the host or block-aware parsing of the crash buffer. The nit
asks for the `killLog` filter, and the receipt's `stage`/`verify` output already prints the verify half's own failure.

Behavior beyond the nits: none. `SettingsMessagingPrefs.of` is a new public factory on the existing class. It adds no
dependency or license surface, and :core still has no Android dependency. `followMessagingSettings` is a mechanical
extraction of `Messaging.build`'s two lines, so the JVM test can call the production wiring.

## Tests

| Test | Layer | Pins |
| --- | --- | --- |
| `LogcatCursorTest.test_crash_log_keeps_only_this_apps_lines` | host Python (test/test_force_stop_settle.py) | `ArgvDevice.CRASH_LOG` puts gms's FATAL EXCEPTION before this app's: the receipt keeps `Process: app.msgr.android, PID: 2926`, the staged pid's exception and stack frame, and none of gms's lines |
| `LogcatCursorTest.test_every_logcat_read_starts_at_the_proofs_cursor` (unchanged) | host Python | still exactly two logcat reads per failed proof, both from the cursor |
| `LogcatCursorTest.test_kill_log_keeps_only_this_apps_lines` (unchanged) | host Python | the killLog filter is untouched |
| `InAppSoundsFollowTest.the runtime settings followers share one subscription to the settings table` | :app JVM | over a storage that counts collections of `values`: `followMessagingSettings` collects it once, still once after a write; read_receipts and the switch stored off are honored right after it returns; a later write reaches the next tone |
| InAppSoundsFollowTest's three existing cases (unchanged) | :app JVM | off stored before the build honored by the first tone; on/off/on without a relaunch |

## Commands and results

Every command went through
`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode read --phase <phase> --timeout <s> --resource <build|device> -- <command>`
on the macOS host (JDK 23.0.1). No emulator was used.

### Nit 2, JVM

1. Phase `prefix-red-kotlin` (`--resource build`). The new test and the mechanical extraction were in place, with the
   old wiring inside it (`SettingsMessagingPrefs.follow(settings, scope)` then `MessageSounds.follow(settings, scope)`):
   `./gradlew :app:testDebugUnitTest --tests app.msgr.android.notify.InAppSoundsFollowTest`.
   Result: 4 tests, 1 failed, `BUILD FAILED`, exit 1:
   `the runtime settings followers share one subscription to the settings table() FAILED — org.opentest4j.AssertionFailedError: collections of the settings table ==> expected: <1> but was: <2>`
   (InAppSoundsFollowTest.kt:135). The three existing cases passed.
2. Phase `postfix-kotlin` (`--resource build`), after the fix:
   `./gradlew :app:testDebugUnitTest --tests '*InAppSounds*' --tests '*MessageSound*' --tests '*ToneQueue*' --tests '*MessageNotifierInAppSounds*' :core:test --tests '*SettingsTest*' --tests '*SettingsMessagingPrefs*' :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin`.
   Result: `BUILD SUCCESSFUL`, exit 0. InAppSoundsFollowTest 4/4, MessageSoundsTest 13/13, MessageSoundGateTest 8/8,
   ToneQueueTest 6/6, MessageNotifierInAppSoundsIndependenceTest 2/2, :core SettingsTest 11/11 and
   SettingsMessagingPrefsTest 5/5, with 0 failures. The instrumented sources (InAppSoundsSettingTest, RecordingSoundsRule,
   InAppSoundsForceStopTest) compile unchanged.

### Nit 1, host Python

1. Phase `prefix-red-python` (`--resource device`; the guard admits only that resource for a Python run), with the new
   test and `ArgvDevice.CRASH_LOG` in place and `drive()` at base: `python3 test/test_force_stop_settle.py`.
   Result: `Ran 28 tests`, `FAILED (failures=1)`, lifecycle exit 1:
   `FAIL: test_crash_log_keeps_only_this_apps_lines — AssertionError: 'com.google.android.gms' unexpectedly found in '--------- beginning of crash\n… Process: com.google.android.gms, PID: 3200\n… gms secret state\n…'`.
   The unfiltered `crashLog` held the whole buffer, gms's crash included.
2. Phase `postfix-python` (`--resource device`), after the fix: `python3 test/test_force_stop_settle.py -v`.
   Result: `Ran 28 tests`, `OK`, exit 0. This includes `test_crash_log_keeps_only_this_apps_lines`,
   `test_every_logcat_read_starts_at_the_proofs_cursor` (two reads), `test_kill_log_keeps_only_this_apps_lines` and
   `test_no_logcat_clear_is_ever_issued`.

### Lint

Phase `lint` (`--resource device`): `./gradlew :core:detekt :app:detekt :core:ktlintCheck :app:ktlintCheck :app:lintDebug`.
Result: `BUILD SUCCESSFUL`, exit 0.

### Gate wiring

The root `uiScheduleCheck` (on `check`) runs only `test/test_ui_*.py`, so `./gradlew build check` does not run
test/test_force_stop_settle.py. Changing the gate is outside this ticket (build-gate-engineer's domain), so the
explicit `python3 test/test_force_stop_settle.py` receipt above is the proof for nit 1. The full gate is run by the
lane's Gate phase.
