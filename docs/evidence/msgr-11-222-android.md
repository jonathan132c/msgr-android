# MSGR-11.222-ANDROID — the six MSGR-31.13-ANDROID QR review nits: evidence

All six nits are addressed in the diff. None is declined.

The ticket's cited lines are out of date (`CameraQrChip.kt:963`, `CameraRoute.kt:1497`, …; the files have 141-530
lines on main) and its task texts are cut off mid-sentence. Each nit was mapped by symbol to the only code that
matches its description.

## The nits, changes and decisions

1. **`CameraQrChip.kt` `qrChipLabel` / `CameraQr.copy` — a non-msgr code's raw text reached the chip and the
   clipboard.** New :core `camera/QrText`: `neutralise` replaces the bidi controls (U+061C, U+200E, U+200F,
   U+202A..U+202E, U+2066..U+2069), the C0/C1 controls and DEL with U+FFFD and keeps TAB/LF/CR/U+2028/U+2029;
   `singleLine` also turns those into spaces. `CameraQr.onDecoded` stores the neutralised text in the chip's
   `QrPayload.Other`, so the chip and Copy carry the same text (decision: the copy is neutralised too, so the
   clipboard never holds a control the user could not see; line breaks survive, so a copied contact card or Wi-Fi
   code keeps its lines). `qrChipLabel` draws `QrText.singleLine` of it. Code points are written as numbers in the
   source and tests, never as the invisible characters.
2. **`CameraQrLookups.kt` `matchSafetyNumber` — one store round-trip and 5200-iteration fingerprint per direct chat,
   one at a time.** `SafetyNumberMatch.firstOf` now starts each chat's `numberOf` in its own child coroutine, at most
   `DEFAULT_PARALLELISM` (4) at once (a `Semaphore`), awaits them in list order and cancels the rest on the first
   match. An earlier chat still wins over a later one whichever finished first, so the answers are `find`'s.
   `runtime.safetyNumber` hops to IO itself, so the computations run side by side. The `@Volatile` seam is unchanged.
   :core already ships kotlinx-coroutines (`api`), so no dependency was added.
3. **`CameraRoute.kt` — the camera and its ImageAnalysis stayed bound under a full-screen QR sheet.** The bind
   `DisposableEffect` is keyed on `granted && (sheet == null || inFlight)` (plus lens and owner): a sheet unbinds the
   session, closing it binds again. `inFlight` (a photo capture, or a recording or its finalize — read from snapshot
   state) keeps the camera bound under a sheet opened mid-capture, since unbinding would end it. Rebind side effects
   handled: the zoom is re-applied from `state.zoomRatio` by `bind`'s `onBound` (the pills' range is kept), the lens
   is `state.lens`, and `bind` no longer clears a notice after a sheet's unbind (`parked`), except a bind failure,
   which the rebind retries.
4. **`CameraOverlays.kt` — `ThemeStatusBarIcons` repeated `CameraStatusBarIcons`.** Both now delegate to one private
   `BarIconsWhileComposed(navigationToo, darkIcons)`; the window flags each sets and restores are unchanged.
5. **`CameraQr.kt` — the chip never went away once its code left the frame.** The analysis only reports codes, so
   silence is the signal: every `onDecoded` (new code or not) re-arms a linger job; `CHIP_LINGER_MS` (2,000 ms) with no
   read calls `clear()`, which also resets the dedupe, so the same code read again shows again. A username lookup in
   flight is let finish first (the "Looking up …" chip never vanishes under a tap). 2 s is at least three reads of a
   steady code (`QrAnalysisPace.AFTER_FOUND_MS` 500 + `EVERY_MS` 100), so a code held in view does not flicker. A
   flip's `clear()` is still immediate and cancels the linger. The linger's scope and wait are constructor seams.
6. **`CameraQrChip.kt` — a looking-up chip was announced as "QR code found: Looking up …".** While `chip.looking`, the
   chip's announcement is the label itself ("Looking up Mara Okafor…"); the polite live region stays, and a found
   chip still announces "QR code found: <label>".

## Tests

- core `QrTextTest` (new): clean/RTL text unchanged, each of the 12 bidi controls, every C0/C1 control and DEL,
  line breaks kept for the copy and spaced on the label.
- core `SafetyNumberMatchTest`: `firstOf computes several chats' numbers at once` (two lookups that each wait for the
  other's start; bounded), `an earlier chat's match wins even when a later chat's number is ready first`,
  `firstOf answers like find over every order of the chats` (five orders x three codes x parallelism 1/2/4), and the
  former one-at-a-time case replaced by `firstOf stops at the first match` (later lookups never finishing must be
  cancelled; at most 1 + parallelism started).
- app JVM `CameraQrTest`: the neutralised chip text and clip (sensitive flag kept), clean text copied byte for byte,
  and the linger on a hand-driven timer (`LingerTimer`): expiry clears and the same code re-shows, each read restarts
  it, the 2 s ≥ three steady reads boundary and an immediate flip, a lookup in flight outliving the linger.
- instrumented `CameraQrSheetBindTest` (new): measured on FakeCameraSession's bind/unbind record — bound at 2x on
  the viewfinder, unbound under the group-invite sheet, bound again with the same lens and zoom 2.0 after Back, no
  notice. `CameraQrChipTest.aUsernameLookupIsAnnouncedAsLookingUpNotAsAFoundCode`: the looking chip's description is
  exactly "Looking up Mara Okafor…" with no "QR code found:" node, then the found announcement is back.
- `FakeCameraSession.showQr` now keeps the code in view (re-delivered every `AFTER_FOUND_MS` to the current listener
  until `hideQr`, called by `FakeCameraRule.after`), as a code held to a real camera is; without it the new linger
  would clear a chip a test is still looking at.

Nit 4 is a behavior-neutral dedupe: no test can be red for it. Its pin is the unchanged `CameraQrSheetStatusBarTest`.

## Results

All runs used the kit's `test_lifecycle.py run` controller in the worktree on macOS.

### Pre-fix reds (mutants of the fix)

Nits 1, 2 and 5 — with `DEFAULT_PARALLELISM = 1` (the one-at-a-time scan), the `QrText.neutralise` call and the
`linger()` call removed from `CameraQr.onDecoded`:

```
./gradlew --console=plain --continue :core:test --tests=app.msgr.core.safety.SafetyNumberMatchTest \
  :app:testDebugUnitTest --tests=app.msgr.android.ui.camera.CameraQrTest
```

```
SafetyNumberMatchTest > firstOf computes several chats' numbers at once() FAILED
SafetyNumberMatchTest > an earlier chat's match wins even when a later chat's number is ready first() FAILED
9 tests completed, 2 failed
CameraQrTest > the chip goes away once its code has not been read for the linger, and the same code then shows it again FAILED
CameraQrTest > a username lookup in flight keeps its chip past the linger, which then clears it FAILED
CameraQrTest > another code's text reaches the chip and the clipboard with its bidi and control characters neutralised FAILED
CameraQrTest > each read of the same code restarts the linger, so a steady code's chip never goes FAILED
16 tests completed, 4 failed
```

(Two linger tests and the neutralise test were renamed afterwards for line length; their bodies are unchanged.)

Nits 3 and 6 — on the Gradle managed device `mediumPhoneApi35` (API 35), with the bind key back to `granted` and the
announcement back to `camera_qr_found` wrapping the label on both branches:

```
./gradlew :app:mediumPhoneApi35DebugAndroidTest -x forceStopRelaunch --console=plain -q \
  '-Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.CameraQrSheetBindTest,app.msgr.android.CameraQrChipTest#aUsernameLookupIsAnnouncedAsLookingUpNotAsAFoundCode'
```

```
CameraQrSheetBindTest > aQrSheetUnbindsTheCameraAndClosingItBindsTheSameLensAtTheSameZoom FAILED
  androidx.compose.ui.test.ComposeTimeoutException: Condition still not satisfied after 5000 ms   (waitUntil { !session.bound })
CameraQrChipTest > aUsernameLookupIsAnnouncedAsLookingUpNotAsAFoundCode FAILED
  java.lang.AssertionError: Failed: assertExists. ... (TestTag = 'camera.qr.chip') && (Text contains 'Looking up Mara Okafor…')
  && (ContentDescription = 'Looking up Mara Okafor…') && (LiveRegion = 'Polite')
tests="2" failures="2"
```

### Post-fix

```
./gradlew --console=plain :core:test --tests=app.msgr.core.camera.QrTextTest \
  --tests=app.msgr.core.safety.SafetyNumberMatchTest
./gradlew --console=plain :app:testDebugUnitTest --tests=app.msgr.android.ui.camera.CameraQrTest
```

Both BUILD SUCCESSFUL with every case green.

Lint and test compilation: a first `--continue` run of `:core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck
:app:lintDebug :core:compileTestKotlin :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin` passed
Android lint, app detekt and every compile, and found two ktlint body-wrapping findings and one detekt line length in
the new code/tests. After the fixes, `:core:ktlintCheck :core:detekt :app:ktlintCheck :app:detekt` plus the unit tests
above and `:app:compileDebugAndroidTestKotlin` ran green together (BUILD SUCCESSFUL).

Instrumented, on `mediumPhoneApi35`:

```
./gradlew :app:mediumPhoneApi35DebugAndroidTest -x forceStopRelaunch --console=plain -q \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.CameraQrSheetBindTest,app.msgr.android.CameraQrChipTest,app.msgr.android.CameraQrNonMsgrTest,app.msgr.android.CameraQrShutterTest,app.msgr.android.CameraQrSheetStatusBarTest
```

`tests="10" failures="1"`: the new bind and looking-up cases, CameraQrNonMsgrTest, CameraQrShutterTest and both
CameraQrSheetStatusBarTest cases (nit 4's pin) passed. The one red was the unchanged AC1 budget in
`CameraQrChipTest.desktopLinkChipOpensTheConfirmSheetAndLinksNothing`: "'Link this desktop' chip after 1205 ms
(budget 1000)", the first chip after a fresh launch on a shared, loaded host; a desktop link's chip takes none of the
changed paths (no lookup, no neutralising) beyond arming the linger job. CameraQrChipTest re-run alone: `tests="5"
failures="0"`, all five cases green including that one. The lane's gate run is the record.

## Lane gate (AC2)

The delivery lane's Gate phase runs the full `.claude/gate-plan.json` gate on the final revision; `instrumented` is
required because the diff touches `app/src/main` and `app/src/androidTest`. The lane records that gate's receipts.
Only the targeted runs above were made here.
