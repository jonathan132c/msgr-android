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
