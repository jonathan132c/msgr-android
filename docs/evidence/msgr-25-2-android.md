# MSGR-25.2-ANDROID — Appearance setting (System / Light / Dark, default System)

## Decisions

- **Storage**: msgr.db's settings table, key `appearance` (`system` / `light` / `dark`), :core `AppearanceSetting` +
  `PrivacySettings.appearance` + `Settings.appearance` / `setAppearance`. The table is free key/value, so there is no
  migration: a missing or unparseable row reads as System, which is exactly the state of a fresh install AND of an
  install upgraded from a build without the setting (AC4).
- **One System owner**: MSGR-25.3's `resolveDarkTheme(saved, systemDark)` is reused unchanged; :app maps the :core
  enum onto `ui/theme/Appearance` (`AppearanceState.kt`, because :core cannot import :app).
- **Live apply (AC1)**: `savedAppearance(settings)` follows the row's Flow; MainActivity resolves
  `rememberResolvedDarkTheme(rememberSavedAppearance())`, so a write re-themes the same activity (no relaunch).
- **Startup (AC2)**: msgr.db opens off the main thread, so the saved value is unknown for the first frames. Unread
  (null) resolves as System — the device setting, which is also what the pre-Compose `@style/Theme.Msgr` window shows.
  Deviation from the plan: the plan held the NavHost back behind a background-only surface until read; that would
  delay every launch test's first node (MSGR-11.154 had to touch NavShellTest and friends for a far smaller hold), so
  the shell composes at once and only a user whose saved choice differs from the device sees the theme switch once
  msgr.db answers (the same frame-range the window background already shows). Named in the manual check.
  Review round 1 closed that gap: `device/AppearanceMirror` (plain SharedPreferences `msgr.appearance`, one string,
  rewritten from every value read from msgr.db, cleared with it by `MsgrDb.deleteForTest`) seeds
  `rememberSavedAppearance()` synchronously, so the first Compose frame is already the saved theme; only a launch with
  nothing mirrored (a fresh install) starts from System.
- **UI**: Settings tab → "Appearance" row → `ui/appearance/AppearanceRoute` + stateless `AppearanceScreen` (one
  `selectableGroup` of three of the Timer screen's 50dp radio rows, `TimerOptionRow`, so no new visual tokens) +
  `AppearanceTags` (`appearance.row.system|light|dark`, `settings.row.appearance`). Strings in
  `res/values/strings_appearance.xml`.

## Tests and red pins

| Check | Command (via the kit's test_lifecycle.py wrapper) | Result |
| --- | --- | --- |
| :core SettingsTest (default, fresh + upgraded rows, round trip of all three, rebuilt Settings, junk/null → System) | `./gradlew :core:test --tests app.msgr.core.settings.SettingsTest` | green, 13 cases |
| app JVM AppearanceFollowTest (live binding, stored first value, failed open → System, mapping) + AppearanceResolutionTest (saved-choice matrix) | `./gradlew :app:testDebugUnitTest --tests …AppearanceFollowTest --tests …AppearanceResolutionTest` | green |
| Red against a cached-first-read binding (`savedAppearance` + `.take(1)`, reverted) | same, AppearanceFollowTest only | RED: `TimeoutCancellationException: Timed out waiting for 5000 ms` at the "after Light" receive (AppearanceFollowTest.kt:44) |
| Compile + lint of touched modules | `./gradlew :app:compileDebugAndroidTestKotlin :core:compileTestKotlin :app:detekt :core:detekt :app:ktlintCheck :core:ktlintCheck :app:lintDebug` | green |
| Force-stop driver pins with the fourth PROOFS entry | `python3 test/test_force_stop_settle.py` | green, 28 tests |

The :core and JVM tests were written alongside the code, not run red before it; the only observed red is the mutant
above. Instrumented AC proofs — AppearanceSettingTest (AC1 both directions, AC3 with System stored, AC4 fresh and
data-level upgrade: selected option and measured theme apart, same MainActivity instance and creation count) and
AppearanceForceStopTest (AC2 via `:app:forceStopRelaunch`, receipt build/force-stop-relaunch.json) — were compiled
but NOT run in the implement step; they run in the gate's instrumented phase. The real-phone and true-upgrade checks
are pending in docs/manual-tests.md.

## Review round 1

- **AC2 Light** (important): `AppearanceLightForceStopTest` — device dark (`SystemNightModeRule(night = true,
  restore = false)`, since the killed stage never restores the mode), Light picked, force-stopped, the new pid launches
  light with Light selected — is the fifth PROOFS entry (same ticket, so `--only MSGR-25.2-ANDROID` runs both halves'
  pairs; `--only` choices deduplicated).
- **First frame** (nit): the mirror above; `AppearanceStartStateTest` asserts the first composition's value is the
  mirrored Dark before msgr.db answers (it was null), then the mirror follows the stored System.
- **Failed open** (nit): `AppearanceRoute` opens msgr.db through its own `open` seam and tells "opening" from "read";
  a failed open reads System through `savedAppearance(null)` — what MainActivity themes the app as — instead of three
  disabled rows forever (`AppearanceStartStateTest`, `open = { null }`).
- **label() KDoc** (nit): corrected — the Settings row shows no value.

These instrumented cases were compiled, not run, in the repair step; they run in the gate's instrumented phase and
`:app:forceStopRelaunch`.

## Review round 2 — AC4 over a real install-over upgrade

The finding: AppearanceSettingTest's "upgraded install" case wrote rows with the current build and reopened msgr.db,
so no older APK ran and nothing was installed over it. It stays as a data-level supplement (comment reworded); the
upgrade proof is now `scripts/device/upgrade_install.py` + `AppearanceUpgradeTest` (`stage` runs in the base app,
`verify` in the upgraded one), described in CLAUDE.md's Appearance section.

| Check | Command (via the kit's test_lifecycle.py wrapper) | Result |
| --- | --- | --- |
| Driver pins (base with AppearanceMirror refused, no `install -r` / an `install` without `-r` / a `pm clear` or `uninstall` between base install and verify / a changed firstInstallTime / an unmoved lastUpdateTime are red; the driver's own flow green) | `python3 test/test_ui_upgrade_install.py` (also in `./gradlew check`) | RED before the driver existed (8 errors, `FileNotFoundError: scripts/device/upgrade_install.py`); green after, 8 tests |
| Real install-over on the emulator | `./gradlew --no-daemon :app:assembleDebug :app:assembleDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.AppearanceUpgradeTest && python3 scripts/device/upgrade_install.py --avd Medium_Phone_API_35 --receipt build/upgrade-install.json` | green, 2026-11-26 |

Receipt fields of that run (build/upgrade-install.json): `baseSha` c4f3a99d3304ebf09e946e54d4d5c7a3e3754a8f (merge-base
with origin/main), `baseApk` build/upgrade-base/app-debug-c4f3a99d3304.apk (no AppearanceMirror in its dex);
`upgrade.base` firstInstallTime 2026-11-26 19:10:50, lastUpdateTime 19:10:50; `upgrade.baseFiles` msgr.db present,
shared_prefs without msgr.appearance.xml; `upgrade.upgraded` firstInstallTime unchanged, lastUpdateTime 19:12:21;
`upgradedDatabases` msgr.db; stage and verify each `OK (1 test)`; `result` green. This ticket adds no msgr.db
migration, so the base's on-disk schema version equals this build's; what the run exercises is the base build's own
msgr.db and settings rows opened by the upgraded app. The proof is not on the gate's instrumented phase (it builds a
second tree); `:app:upgradeInstall` / `make upgrade-install` run it.

## Review round 3 — the AC3 live-toggle and AC4 no-choice receipts that exited 1

The finding: the verify runs `verify:ac3:system-live-toggle-instrumented` (+ rerun) and
`verify:ac4:no-choice-system-default-instrumented` exited 1 with `screen background is #fff5f7f4, not #ff0f1315` right
after a mid-session `cmd uimode night yes` (AppearanceSettingTest, `awaitScreenBackground` at
AppearanceTestSupport.kt:57, bound `ASYNC_TIMEOUT_MS` = 10 s).

| Observation | Source | Result |
| --- | --- | --- |
| The same three AppearanceSettingTest methods (+ ThemeFollowsSystemTest's live toggle) on the gate's managed device, pre-change | `./gradlew :app:mediumPhoneApi35DebugAndroidTest --rerun -x forceStopRelaunch -P…class=…` | green, 4/4 (also green in the round-3 gate's instrumented phase, 03:28 UTC) |
| The failing receipt's logcat (cold-booted `-read-only -no-snapshot` Play image, no settle) | `app/build/outputs/androidTest-results/connected/…/logcat-…withSystemSaved….txt` | `night` reached system_server and the launcher at 21:02:26.7 (`configDiff={CONFIG_UI_MODE}`); the app's render thread logged `app_time_stats: max=22759ms` and then `max=23785ms` (2 frames in 24 s) while Play installs and dex2oat ran; the 10 s wait expired at 21:02:50.9 |
| The verify command re-run, pre-change | the receipt's `/bin/sh -c '… -no-snapshot … connectedDebugAndroidTest …'` | exit 1 before any test: `Instrumentation run failed due to Process crashed.` — the unsettled image, not the assertion; the light-after-toggle red itself was not reproduced here |

Change (test side only; the production theme path is unchanged): `THEME_SWITCH_TIMEOUT_MS` (60 s, or the
`asyncTimeoutMs` argument if larger) bounds `awaitScreenBackground`, whose failure now also prints the app
configuration's night flag; `awaitAppNightMode(dark)` waits for that flag — the toggle's own signal — after every
mid-session `night.set` in AppearanceSettingTest and AppearanceUpgradeTest, so a miss says whether the configuration
never arrived or arrived and was not drawn. Cause status: unproven (inferred from the receipt's frame timings).
