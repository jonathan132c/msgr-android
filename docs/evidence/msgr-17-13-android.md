# MSGR-17.13-ANDROID — MainActivity's composition crashes on dispose (investigation and fix)

Status: **ROOT CAUSE BEST SUPPORTED, NOT REPRODUCED; FIX IN THE TEST HARNESS.** The crash was never reproduced in this
workspace, so no run here shows a red turning green. Every item marked PENDING below has not been executed and must
not be read as passed.

## Symptom

The `:app:forceStopRelaunch` finalizer of the instrumented phase goes red when the fresh process dies while
MainActivity is destroyed at the end of a proof (full stack from the lane log
`boards/MSGR/impl/local-ci/lane/…/116/…/instrumented.log`, NoteToSelfForceStopTest `verify`):

```
java.lang.ArrayIndexOutOfBoundsException: length=640; index=-41
  at androidx.compose.runtime.SlotWriter.moveSlotGapTo(SlotTable.kt:4209)
  at androidx.compose.runtime.SlotWriter.removeSlots(SlotTable.kt:2904)
  at androidx.compose.runtime.SlotWriter.removeGroup(SlotTable.kt:2021)
  at androidx.compose.runtime.ComposerKt.removeCurrentGroup(Composer.kt:4337)
  at androidx.compose.runtime.CompositionImpl.dispose(Composition.kt:840)
  at androidx.compose.ui.platform.WrappedComposition.dispose(Wrapper.android.kt:154)
  at androidx.compose.ui.platform.WrappedComposition.onStateChanged(Wrapper.android.kt:165)
  ... LifecycleRegistry … ReportFragment … Activity.performDestroy … MonitoringInstrumentation.callActivityOnDestroy
```

`am instrument` then reports "Process crashed" and the driver says `verify: expected exactly one passing test, got
status codes [1, -2]`. History (ticket and earlier evidence): 5 red receipts against 33 green on unrelated tickets
(MSGR-11.254 Onboarding verify, MSGR-27.20 Onboarding stage with `length=2560; index=-701`, MSGR-31.23 NoteToSelf and
InAppSounds verify, MSGR-11.262 NoteToSelf verify); earlier sightings: nightly 41284482323 (`PrivacySettingsLoadTest`,
`length=640; index=-41`, msgr-17-5), `ImageViewerLifecycleTest` (msgr-11-43), msgr-8-9, msgr-11-94, msgr-11-107,
msgr-11-156, msgr-11-192. Compose BOM 2025.06.01 (runtime 1.8.3), Kotlin 2.1.21.

## Root cause — what is established, what is inferred

1. **Established from the stack (no app code in the throw):** the throw is inside `removeCurrentGroup → removeGroup`,
   i.e. inside dispose's own `slotTable.write {}`. App `onDispose` / `onForgotten` bodies are only dispatched after
   that write closes (`dispatchRememberObservers`), so no disposal-time write by the app (H1 below) can be what this
   dispose trips on: the table was already inconsistent before `performDestroy`.
2. **Established from upstream behaviour:** the v1 compose test rules (`createEmptyComposeRule()` and siblings, all
   this suite uses) run composition and every effect coroutine on an `UnconfinedTestDispatcher`
   ([Google: Migrate to v2 testing APIs](https://developer.android.com/develop/ui/compose/testing/migrate-v2): "the v1
   APIs relied on the UnconfinedTestDispatcher … could inadvertently mask real timing issues or race conditions"). An
   unconfined coroutine continues on whatever thread finished its last suspension, so an effect that suspended in
   `withContext(Dispatchers.IO)` / `MsgrDb.dispatcher` runs its remaining Compose/View work on that worker. Production
   uses `AndroidUiDispatcher`, which always returns to main.
3. **Established in this repo (same harness, off-main signatures):** `CalledFromWrongThreadException … Expected: main
   Calling: DefaultDispatcher-worker-4` and `performMeasureAndLayout called during measure layout` in
   `ImageViewerLifecycleTest` (docs/evidence/msgr-11-43-android.md), `… Calling: DefaultDispatcher-worker-9` in
   `ContactProfileRouteStatesTest` (msgr-11-90), "Detected multithreaded access to SnapshotStateObserver" (msgr-5-8).
   `PrivacyFlagSecureTest` already runs on `createEmptyComposeRule(effectContext = StandardTestDispatcher())` "so the
   test clock drains composition on Android's main thread" (commit 2ac3814).
4. **Inferred (not observed):** off-main layout/applier work races a main-thread apply; an exception thrown inside an
   apply (while the slot-table writer is open) is captured by the test rule's coroutine exception handler instead of
   crashing, which leaves the table half-written; the next dispose — `ActivityScenario.close()` — then throws in
   `moveSlotGapTo` and kills the process before the rule could rethrow the first exception. This fits the
   deterministic index (`-41` on tables of 640 and 1280) with an intermittent trigger, and the fact that only test
   processes show it. No logcat here shows that first exception, and the exact app call that runs off main was not
   identified.
5. **External corroboration (other projects, same stack, all instrumented tests):** nuphos/nuphos#3122 (Compose
   1.13.0-alpha01) closed by moving the device tests to the v2 rules (StandardTestDispatcher), no recurrence over four
   runs of 629 tests; C0piIot/stratus-app#85 traced it to composition running off main under the test clock and fixed
   it by keeping state emission on `Dispatchers.Main.immediate`.

| id | hypothesis | status |
|----|------------|--------|
| H1 | app code writes composition state during disposal (`InAppBannerHost`, `ReportFolderMenu`, `SecureWindow` onDispose bodies) | ruled out for this throw: those run after the failing slot-table write closes (point 1) |
| H2 | Compose runtime defect fixed by a newer BOM | not supported: no runtime release note (1.8.x–1.14) names this path, and nuphos hit it on 1.13.0-alpha01; no BOM bump made (Kotlin 2.1.21 also pins this tree's dependency lines) |
| H3 | the v1 test rule's unconfined dispatcher lets effect work run off main and corrupt Compose state | best supported (points 2–5); not reproduced |

## The fix in this tree

- `ForceStopSupport.kt`: `mainThreadComposeRule()` = `createEmptyComposeRule(effectContext = StandardTestDispatcher())`
  (PrivacyFlagSecureTest's setting), and `forceStopComposeRule()`, which gives a proof's `verify` half (selected by
  the `msgr.forceStop` instrumentation argument the driver already passes) that rule. `verify` is the half that closes
  MainActivity, where every verify-half sighting crashed. `stage` keeps the v1 rule: it ends in `am force-stop`, never
  a dispose, and its `performScrollTo` taps do not drain under a queued dispatcher on Compose 1.8.3
  (PrivacyFlagSecureTest's note), so changing it could not be checked here.
- The five proof classes (Onboarding, NoteToSelf, InAppSounds, Appearance, AppearanceLight) use
  `forceStopComposeRule()`. InAppSounds `verify` reads the switch with `assertIsOff()` without `performScrollTo()`
  (Privacy is a plain scrolling Column, so the row's semantics exist off screen).
- `MainActivityDisposeTest` (AC1 instrument, 2 × 25 launch/destroy cycles) uses `mainThreadComposeRule()`.
- Consequence of the queued dispatcher, fixed in app code: a composition effect whose dispatcher is never driven again
  once its test ends (MsgrNavHost's `OpenProtocolDatabase` -> `refreshOffDb`, `Messaging.get`, `Messaging.protocolWork`)
  must not hold the process-wide protocol lock across a resume onto it. `DbHop.refreshOffDb`, `Messaging.get`'s build lock
  and `Messaging.protocolWork` now take and release their lock wholly inside `withContext(Dispatchers.IO)`; app JVM
  `RefreshOffDbTest` pins it (`the lock is released even when the caller's dispatcher never runs again`: a dispatcher
  that never runs a second task leaves the mutex free). Production behaviour is otherwise unchanged.
- No `gradle/` or `scripts/device/force_stop_relaunch.py` change; no retry, `@Ignore` or catch was added.

Known gap: a `stage` that fails before its kill still closes MainActivity under the v1 rule (the MSGR-27.20 sighting
was a stage). Other suites (PrivacySettingsLoadTest, ImageViewerLifecycleTest, …) still run on the v1 rule; moving
the whole suite (about 150 rules) needs the `performScrollTo` sites reworked first, and the v2 APIs need
ui-test 1.11+, which this tree's Kotlin 2.1.21 does not reach.

## Commands run here

| command (through `test_lifecycle.py run`) | result |
|---|---|
| `./gradlew --console=plain :app:compileDebugKotlin :app:compileDebugAndroidTestKotlin :app:detekt :app:ktlintCheck` (phase `fix-compile`, resource build) | exit 0, BUILD SUCCESSFUL |
| `./gradlew --console=plain mediumPhoneApi35DebugAndroidTest -x :app:forceStopRelaunch -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.MainActivityDisposeTest` (phase `fix-dispose`, resource device) | exit 0: "Finished 2 tests on mediumPhoneApi35", 0 failed (50 launch/destroy cycles on `mainThreadComposeRule()`). A post-fix green only: it shows the new rule runs MainActivity, not that it removes the crash |

The force-stop proofs' halves are skipped in that phase (no `msgr.forceStop` argument), so the switched `verify`
halves have only been compiled, not run.

Also run through `test_lifecycle.py run` (resource build): `./gradlew --console=plain :app:compileDebugAndroidTestKotlin
:app:detekt :app:ktlintCheck` (phase `lint-compile`) exit 0; `./gradlew --console=plain :app:testDebugUnitTest --tests
app.msgr.android.keys.RefreshOffDbTest` (phase `unit-refresh`) exit 0.

## Still PENDING

| step | status |
|------|--------|
| a reproduction of the crash with its full logcat (first exception before the dispose) | PENDING: never reproduced |
| `MainActivityDisposeTest` red on the pre-fix rule (`createEmptyComposeRule()`) | PENDING: never red; reproducing count unknown |
| AC2: `./gradlew :app:forceStopRelaunch` ten times in a row, receipts in `docs/evidence/msgr-17-13-android-receipts/` | PENDING (controller) |
| AC3: lane gate | PENDING (controller) |
