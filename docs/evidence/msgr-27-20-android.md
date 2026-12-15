# MSGR-27.20-ANDROID: header action-icon spacing

Ticket: reduce the gap between the conversation header's top-right action icons to one third of its base value
(rounded), without changing icon or tap-target sizes.

## Decision

- Base value: `MsgrDimens.conversationHeaderGap = 8.dp` on `origin/main` (MsgrDimens.kt, Conversation header block).
  One third is 2.667 dp, which rounds to **3 dp**.
- "Gap" is read as the layout spacing between the adjacent 44 dp tap targets (video, voice, overflow). The other reading
  (the visible glyph-to-glyph distance, ~30 dp between 22 dp glyphs centred in 44 dp boxes) cannot reach a third without
  shrinking or overlapping the tap targets, which AC3 forbids.
- `conversationHeaderGap` also spaces back-to-title, title-to-first-action and avatar-to-title, so lowering it would
  change non-icon spacing (AC3). Instead one new token, `MsgrDimens.conversationHeaderActionGap = 3.dp`, is consumed
  exactly once: a nested `Row(Arrangement.spacedBy(conversationHeaderActionGap))` around the three trailing children in
  `ConversationHeader`. The outer Row keeps `conversationHeaderGap`. `HeaderButton`, `ChatOverflowMenu` and every size
  or padding token are untouched.
- `Arrangement.spacedBy` rounds to whole pixels (3 dp is ~7.9 px on a 2.625x screen), so the measured gap is ~3.05 dp;
  the instrumented assertions use a 0.5 dp tolerance plus a `< 7.5 dp` bound.

## Tests

- JVM: `app/src/test/kotlin/app/msgr/android/ui/theme/ConversationHeaderDimensTest.kt` pins the token (3 dp,
  `== (8f/3f).roundToInt()`) and the five unchanged header tokens (gap 8, padding 8, height 56, button 44, glyph 22).
- Instrumented: `app/src/androidTest/kotlin/app/msgr/android/ConversationHeaderActionGapTest.kt`, the production
  `ConversationScreen` over the seeded state in `MsgrTheme`, measured with `boundsInRoot`, literal dp expectations (no
  token), at the device width and inside a 320 dp wide box:
  - video to voice and voice to overflow gaps are 3 dp (+/- 0.5) and under 7.5 dp;
  - 44 x 44 dp targets (back, video, voice, overflow) and 22 x 22 dp glyphs (unmerged Icon nodes);
  - unchanged spacing: 8 dp inset left and right, 8 dp back to title block, 8 dp title block to first action, title 48 dp
    into the block (40 dp tile + 8 dp gap), back button 6 dp below the top ((56 - 44) / 2, so the header is still 56 dp).
  The size/spacing assertions are invariants: green before and after the change, not red proofs.

## Pre-fix red (production code at base)

Device: Gradle managed device `mediumPhoneApi35` (Medium Phone, API 35).

```
./gradlew mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationHeaderActionGapTest --console=plain
```

Result: 4 tests, 2 failed, 2 passed. Both gap tests were red with the measured base spacing:

```
theActionGapsHoldOnA320DpWideScreen: video -> voice gap (voice.left - video.right): expected 3.0 dp, measured 8.0 dp
videoVoiceAndOverflowSitThreeDpApartAtTheDeviceWidth: video -> voice gap (voice.left - video.right): expected 3.0 dp, measured 8.0 dp
```

The two invariant tests (sizes, glyphs, non-icon spacing at both widths) were green on the base code.
Receipt: `app/build/outputs/androidTest-results/managedDevice/debug/mediumPhoneApi35/TEST-*.xml`.

## Mutant red (JVM)

Against base the JVM test is only a compile-red (the token does not exist). The assertion-level red is a mutant,
`conversationHeaderActionGap = 8.dp`:

```
./gradlew --console=plain :app:testDebugUnitTest --tests=app.msgr.android.ui.theme.ConversationHeaderDimensTest
ConversationHeaderDimensTest > the action gap is a third of the 8 dp header gap, rounded() FAILED
conversationHeaderActionGap was 8.0.dp, expected 3.0dp ==> expected: <3.0> but was: <8.0>
```

The token was restored to 3.dp afterwards.

## Post-change

With the change applied (same device, same command as the pre-fix run):

- `ConversationHeaderActionGapTest`: `mediumPhoneApi35 Tests 4/4 completed. (0 skipped) (0 failed)`, receipt
  `app/build/outputs/androidTest-results/managedDevice/debug/mediumPhoneApi35/TEST-*.xml`.
- `ConversationHeaderDimensTest` on the debug and release unit tasks (2 tests each, 0 failures):
  `./gradlew --console=plain :app:testDebugUnitTest --tests=app.msgr.android.ui.theme.ConversationHeaderDimensTest` and
  `:app:testReleaseUnitTest` with the same filter; receipts
  `app/build/test-results/test{Debug,Release}UnitTest/TEST-app.msgr.android.ui.theme.ConversationHeaderDimensTest.xml`.
- Lint on the touched module: `:app:detekt :app:ktlintCheck :app:lintDebug` clean; test sources compile
  (`:app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin`).
- `git diff origin/main -- app/src/main` holds only the new token with its KDoc (and the corrected line-112 KDoc) and the
  nested Row in `ConversationHeader`; `HeaderButton`, `ChatOverflowMenu`, `ConversationIcons` and every size/padding
  token are unchanged.

The lane's acceptance receipts (the gate's `instrumented` phase through `scripts/ci/ui-tests.py --mode focused`, which
also runs the named neighbours ConversationScreenTest, ConversationBackgroundRouteTest, ConversationAcceptGateTest,
HeaderButtonPressGrowthTest, PressHeaderShapeTest and ContactProfileScreenTest) come from the workflow, not this file.

## Not covered

The paired iOS ticket MSGR-27.21-IOS is independent; its point rounding may differ. The 320 dp case lays the stateless
screen out 320 dp wide on the medium phone; it is not a `narrowPhoneApi35` device run.
