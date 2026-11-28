# MSGR-11.199-ANDROID — implementation evidence

Ticket: three review nits left from MSGR-25.2-ANDROID (the Appearance setting). Acceptance: each nit is addressed in
the diff or declined with a reason in a source comment, the gate passes, and nothing beyond the nits changes. All three
are addressed; nothing is declined.

## The nits and what changed

| # | Nit | Change |
| --- | --- | --- |
| 1 | `ui/appearance/AppearanceRoute.kt` — if msgr.db fails to open, the rows look tappable but a tap silently does nothing: the load becomes `AppearanceLoad.Read(settings = null, shown = System)`, `AppearanceScreen` derived `enabled` from `selected != null`, so the rows were enabled while `onSelect`'s `settings ?: return` swallowed the tap | `AppearanceScreen` takes an explicit `enabled: Boolean`; the route passes `enabled = settings != null`. A failed open still shows System selected (what the app is themed as — round 1's intent, not a nothing-selected loading state), but the rows draw at `DISABLED_CONTENT_ALPHA` through `TimerOptionRow`'s existing disabled path and are not clickable. The `onSelect` null guard stays as a belt. Both KDocs state the failed-open contract |
| 2 | `ui/appearance/AppearanceScreen.kt` — `AppearanceHeader` and the inline row divider copy TimerScreen's private `TimerHeader` and `RowDivider` line for line | `TimerHeader` and `RowDivider` in `ui/conversation/TimerScreen.kt` become `internal`; `TimerHeader` gains `backTag: String` (the Timer call site passes `TimerTags.BACK`). `AppearanceScreen` deletes its copies and calls them with `AppearanceTags.BACK` — the same same-module reuse as its existing `TimerOptionRow` import. Divider placement stays each caller's |
| 3 | `AppearanceTestSupport.kt` — `awaitScreenBackground` duplicates ThemeFollowsSystemTest's private `awaitBackground`; `assertSelectedOnly` is written twice | `awaitScreenBackground` gains `timeoutMs: Long = THEME_SWITCH_TIMEOUT_MS`; ThemeFollowsSystemTest deletes `shellBackground`/`awaitBackground` and calls the shared helper with its own 10 s `ASYNC_TIMEOUT_MS`. `assertSelectedOnly` moves into AppearanceTestSupport.kt as a `ComposeTestRule` extension; the copies in AppearanceSettingTest and AppearanceUpgradeTest are deleted |

Behavior beyond the nits: none. A successful read renders exactly as before (`enabled` was `selected != null`, and
after a successful read `settings != null` holds whenever `selected != null`; while opening both are false). Timer's
header keeps its tag, strings and layout. The only test-output delta is ThemeFollowsSystemTest's failure MESSAGE,
which now reads "screen background" and appends the app configuration's night mode — strictly more information, and
only on a failure.

## Tests

| Test | Layer | Pins |
| --- | --- | --- |
| `AppearanceStartStateTest.aMsgrDbThatCannotBeOpenedShowsSystemSelected` (amended) | instrumented, mediumPhoneApi35 | over the failing `open = { null }` seam: waits for System drawn selected (the failed open's own signal; opening selects nothing), then every row `assertIsNotEnabled()`, System selected, Light/Dark not. Uses raw `hasTestTag` matchers, because `appearanceRow()` ANDs `isEnabled()` |
| TimerScreenTest, GroupTimerPermissionTest, PrivacyScreenTest, AppearanceSettingTest, AppearanceForceStopTest, AppearanceLightForceStopTest, ThemeFollowsSystemTest (unchanged) | instrumented | nits 2 and 3 are no-behavior refactors; their proof is these suites staying green (the Timer screen's rows, header and disabled-row pixels, measured theme pixels, MainActivity creation counts, stored rows) |

## Commands and results

Every command went through
`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode mutate --phase <phase> --timeout <s> --resource device -- <command>`
on the macOS host. Emulator: the Gradle managed device `mediumPhoneApi35` (Medium Phone, API 35).

1. Phase `lint`, after all three changes:
   `./gradlew :app:detekt :app:ktlintCheck :app:lintDebug :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin --console=plain -q`.
   Result: exit 0, no findings; both test source sets compile under allWarningsAsErrors. (:core is untouched.)
2. Phase `prefix-red-nit1` — the pre-fix red, taken as a one-line mutant of the fixed route: `enabled = stored != null`,
   which is exactly the pre-fix rule (`AppearanceScreen` used `selected != null`, and `selected` is null iff `stored`
   is), with the amended test and everything else as in the diff:
   `./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.AppearanceStartStateTest --console=plain -q`.
   Result: `BUILD FAILED`, exit 1, `tests="2" failures="1"`:
   `aMsgrDbThatCannotBeOpenedShowsSystemSelected` — `AssertionError: Failed to assert the following: (is not enabled)`
   on `Tag: 'appearance.row.system'`, `Role = 'RadioButton'`, `Selected = 'true'`,
   `Actions = [..., OnClick, ...]` (AppearanceStartStateTest.kt:59): the failed-open row was selected AND tappable.
   `theFirstCompositionCarriesTheMirroredChoiceBeforeMsgrDbAnswers` passed. The `:app:forceStopRelaunch` finalizer
   ran all five proofs and was green (`force_stop_relaunch: green (build/force-stop-relaunch.json)`), including
   AppearanceForceStopTest and AppearanceLightForceStopTest. The mutant was then reverted.
3. Phase `postfix-green`, the diff as committed:
   `./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.AppearanceStartStateTest,app.msgr.android.AppearanceSettingTest,app.msgr.android.ThemeFollowsSystemTest,app.msgr.android.TimerScreenTest,app.msgr.android.TimerRouteTest --console=plain -q`.
   Result: the managed-device run `tests="21" failures="0" errors="0" skipped="0"` — the amended
   `aMsgrDbThatCannotBeOpenedShowsSystemSelected` green, and AppearanceSettingTest, ThemeFollowsSystemTest (through
   the shared wait at its 10 s bound), TimerScreenTest and TimerRouteTest (TimerTags.BACK, dividers) all green.
   The phase still exited 1, because the `:app:forceStopRelaunch` finalizer's FIRST proof, OnboardingForceStopTest
   (MSGR-3.17), went red: its `stage` half crashed before publishing its pid, with Compose's
   `java.lang.IllegalArgumentException: no paragraph (layoutCache=ParagraphLayoutCache(paragraph=null, …))` thrown
   from a text draw (`GraphicsLayerV29.record` → `AndroidComposeView.dispatchDraw`); the device was settled
   (`settled: true`, MemAvailable 954 MB). Onboarding composes nothing this diff touches (no TimerHeader, RowDivider
   or Appearance code), and the same finalizer was green across all five proofs in step 2 on a tree that differs from
   this one only in `AppearanceRoute`'s one `enabled` argument. That makes it an environment/race red in an unrelated
   proof, not a diff red.
4. Phase `force-stop-rerun`, the same tree, the finalizer alone: `./gradlew :app:forceStopRelaunch --console=plain -q`.
   Result: exit 0, `force_stop_relaunch: green (build/force-stop-relaunch.json)`: all five proofs green, each
   `stage` and `verify` half exiting 0. They are OnboardingForceStopTest, NoteToSelfForceStopTest,
   InAppSoundsForceStopTest, and this ticket's two neighbours AppearanceForceStopTest and AppearanceLightForceStopTest
   (a real `am force-stop` and relaunch over a loaded store, the path nit 1 leaves unchanged).

AppearanceUpgradeTest's halves run only under `-e msgr.forceStop <half>` (scripts/device/upgrade_install.py, not on
the gate's instrumented phase); its change is the shared `assertSelectedOnly`, compiled in step 1.

The full gate is run by the lane's Gate phase.

## Diff scope

- app/src/main/kotlin/app/msgr/android/ui/appearance/AppearanceRoute.kt — `enabled = settings != null`, KDoc
- app/src/main/kotlin/app/msgr/android/ui/appearance/AppearanceScreen.kt — `enabled` parameter, shared header/divider
- app/src/main/kotlin/app/msgr/android/ui/conversation/TimerScreen.kt — `TimerHeader`/`RowDivider` internal, `backTag`
- app/src/androidTest/kotlin/app/msgr/android/AppearanceTestSupport.kt — `timeoutMs`, `assertSelectedOnly`
- app/src/androidTest/kotlin/app/msgr/android/AppearanceStartStateTest.kt — the disabled-rows pin
- app/src/androidTest/kotlin/app/msgr/android/AppearanceSettingTest.kt — copy deleted
- app/src/androidTest/kotlin/app/msgr/android/AppearanceUpgradeTest.kt — copy deleted
- app/src/androidTest/kotlin/app/msgr/android/ThemeFollowsSystemTest.kt — private wait deleted
- docs/evidence/msgr-11-199-android.md (new)
- CLAUDE.md — one paragraph in the MSGR-25.2 section
