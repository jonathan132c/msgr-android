# MSGR-11.192-ANDROID — implementation evidence

Ticket: one review nit left from MSGR-5.23-ANDROID (larger reaction emoji). Acceptance: the nit is addressed in the
diff or declined with a reason, the gate passes, and nothing beyond the nit changes. The nit is addressed; nothing is
declined.

## The nit and what changed

| # | Nit | Change |
| --- | --- | --- |
| 1 | `app/src/main/kotlin/app/msgr/android/ui/conversation/MessageMenu.kt:102` — the 4dp reaction-bar inset applies at every screen width, so the bar no longer lines up with the 16dp menu rows. MSGR-5.23 made the sheet's side padding vertical-only and let each child set its own sides; the picker and Reply/Edit/Pin/Copy kept 16dp, the bar always used `MsgrDimens.reactionBarPadding` (4dp) | `ReactionBar` reads its width (`BoxWithConstraints`) and insets by `MsgrDimens.messageMenuPadding` (16dp) when the sheet is at least `WIDE_BAR_MIN_WIDTH` = 7 x `MinTouchTarget` + 2 x 16dp = 340dp, else by `reactionBarPadding` (4dp). `WIDE_BAR_MIN_WIDTH` derives from existing tokens and sits beside `SHEET_SHAPE` in MessageMenu.kt; `reactionBarPadding`'s KDoc now calls 4dp the narrow fallback |

Why address rather than decline: MSGR-5.23's 4dp exists only so six 44dp emoji and the 44dp "More reactions" (308dp)
fit a 320dp phone. Every width from 340dp up has room for 308dp inside the rows' 16dp insets, so the bar can line up
with the rows there (a 360dp or 411dp phone) and keep the 4dp fallback below it (CI's 320dp emulator).

Behavior beyond the nit: none. Below 340dp the bar is laid out exactly as before (4dp, SpaceBetween). At 340dp and up
only the bar's side inset changes; the targets stay 44dp, the emoji 22.5sp, the picker and rows untouched.

## Tests

| Test | Layer | Pins |
| --- | --- | --- |
| `ReactionBarAlignmentTest` (new, 2 cases) | instrumented, mediumPhoneApi35 | the stateless `MessageMenu` 360dp wide on any device: the first quick emoji's measured left edge equals the Pin row's clickable box left edge, and "More reactions"' right edge its right edge (±0.5dp); `assertBarTargetsFit` (seven ≥44dp targets, apart, inside the sheet); a tapped 😂 still reports its reaction |
| `ReactionBarNarrowTest` (unchanged) | instrumented | the 320dp layout still fits all seven 44dp targets, apart and inside the sheet, and a tap reports its reaction |
| `ConversationReactionScaleTest`, `ConversationReactionDismissTest` (unchanged) | instrumented | the route's enlarged emoji and every emoji path closing the menu; neither pins the bar's inset |

## Commands and results

Every command went through
`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace android-msgr-11-192-android --cwd <worktree> --mode <mode> --phase <phase> --timeout <s> --resource device -- <command>`
on the macOS host. Emulator: the Gradle managed device `mediumPhoneApi35` (Medium Phone, API 35).

1. Phase `prefix-red`, with only `ReactionBarAlignmentTest.kt` added and production code at base:
   `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ReactionBarAlignmentTest --console=plain`.
   Result: `BUILD FAILED`, exit 1, `Tests 2/2 completed. (0 skipped) (1 failed)`:
   - `onA360dpScreenTheReactionBarLinesUpWithTheMenuRows`: `java.lang.AssertionError: first quick emoji left
     4.1904764.dp vs Pin row left 16.0.dp`.
   - `onA360dpScreenAQuickEmojiStillReportsItsReaction` passed, as expected (the tap path was never broken).
   (The `:app:forceStopRelaunch` finalizer the instrumented task carries ran and was green.)
2. Phase `lint`, after the fix:
   `./gradlew :app:detekt :app:ktlintCheck :app:lintDebug :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin --console=plain -q`.
   Result: exit 0, no output (detekt, ktlint and Android lint clean; both test source sets compile). :core is untouched.
3. Phase `postfix-green`:
   `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ReactionBarAlignmentTest,app.msgr.android.ReactionBarNarrowTest,app.msgr.android.ConversationReactionScaleTest,app.msgr.android.ConversationReactionDismissTest --console=plain -q`.
   Result: exit 0, `tests="9" failures="0" errors="0" skipped="0"`; ReactionBarNarrowTest is unchanged and green, so
   the 320dp layout (4dp, seven 44dp targets apart and inside the sheet) is preserved. The forceStopRelaunch finalizer
   was green.

The full gate, `./gradlew build check` plus the playbook's other phases, is run by the lane's Gate phase.

## Review round 1: the two exit-1 receipts

Both exit-1 receipts named in review (`ReactionBarAlignmentTest` once, `ReactionBarNarrowTest` once) ran every
selected test green. The non-zero exit came from `:app:forceStopRelaunch`, which `app/build.gradle.kts` attaches as
a `finalizedBy` to every `mediumPhoneApi35DebugAndroidTest` invocation, including one filtered to a single class:

- the alignment run's own log: `mediumPhoneApi35_0 Tests 2/2 completed. (0 skipped) (0 failed)`, then
  `force_stop_relaunch: red` and `Execution failed for task ':app:forceStopRelaunch'`. Its `stage` half of
  `OnboardingForceStopTest` (MSGR-3.17) crashed with `java.lang.ArrayIndexOutOfBoundsException` in
  `androidx.compose.runtime.SlotWriter.moveSlotGapTo` while the activity was destroyed;
- the narrow run: the result XML holds `ReactionBarNarrowTest` `tests="2" failures="0" errors="0"`, and
  `build/force-stop-relaunch.json` records `InAppSoundsForceStopTest` (MSGR-20.4) `red` with the same Compose
  `SlotTable` crash on destroy.

Neither force-stop proof composes `MessageMenu`, and this diff touches neither them nor the finalizer, so the
reaction bar did not cause either exit. To exercise only the two classes, run them without the finalizer:

```
./gradlew :app:mediumPhoneApi35DebugAndroidTest --rerun -x :app:forceStopRelaunch \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ReactionBarAlignmentTest,app.msgr.android.ReactionBarNarrowTest \
  --console=plain
```

Repair-round results:

1. Phase `targeted`, the review's narrow argv (`./gradlew mediumPhoneApi35DebugAndroidTest
   -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ReactionBarNarrowTest --console=plain`): exit 0,
   `force_stop_relaunch: green`. The crash did not reproduce, so it is intermittent. The test task was up to date
   from the earlier green XML.
2. Phase `targeted`, the isolated command above with `--rerun`: exit 0, `Starting 4 tests on mediumPhoneApi35`,
   `Tests 4/4 completed. (0 skipped) (0 failed)`. That is both `ReactionBarAlignmentTest` cases at 360dp and both
   `ReactionBarNarrowTest` cases at 320dp, executed fresh.

The intermittent Compose `SlotTable` crash in the force-stop proofs' `stage` halves belongs to those proofs. It is
left out of this ticket, which changes only the reaction bar's inset.

## Diff scope

- app/src/main/kotlin/app/msgr/android/ui/conversation/MessageMenu.kt — the width-conditional inset
- app/src/main/kotlin/app/msgr/android/ui/theme/MsgrDimens.kt — `reactionBarPadding` KDoc only
- app/src/androidTest/kotlin/app/msgr/android/ReactionBarAlignmentTest.kt (new)
- docs/evidence/msgr-11-192-android.md (new)
- CLAUDE.md — one sentence in the MSGR-5.23 section
