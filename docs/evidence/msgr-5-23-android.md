# MSGR-5.23-ANDROID — long-press reaction picker emoji at 1.5x: evidence

Outcome: the long-press menu's emoji now render at `MsgrTypography.reactionEmoji` (22.5sp, exactly 1.5x the 15sp
`MsgrTypography.body` they used before); every target stays 44dp, and the reaction bar's side inset dropped to
`MsgrDimens.reactionBarPadding` (4dp) so the seven 44dp targets fit a 320dp phone. Tapping an enlarged emoji still
attaches the reaction (chip under the bubble + row in msgr.db).

Every command ran through the kit's `test_lifecycle.py run` controller with `--resource device`, cwd = the worktree.
Device runs used the Gradle managed device `mediumPhoneApi35` (Medium Phone, API 35, headless) on a macOS host. No
physical device was used. `-x forceStopRelaunch` skips the instrumented task's force-stop finalizer (not this ticket's).

## Change

- `ui/theme/Type.kt`: `MsgrTypography.reactionEmoji` — Hanken 400, 22.5sp; identical to `body` except the size, so the
  font's own line height scales with it.
- `ui/conversation/MessageMenu.kt`: `EmojiButton`'s Text uses it — the one composable behind both the quick bar and
  the extended picker (whose `GridCells.Adaptive(MinTouchTarget)` 44dp cells hold the larger glyph). The sheet's 16dp
  `messageMenuPadding` is now vertical only, applied sideways per child: picker and Reply/Edit/Pin/Copy rows 16dp, the
  reaction bar 4dp.
- `ui/theme/MsgrDimens.kt`: `reactionBarPadding = 4.dp`. Arithmetic: 6 x 44dp + 44dp = 308dp; 320 - 2 x 16 = 288dp
  (before: the Row's exhausted constraints squeezed "More reactions" to ~23dp), 320 - 2 x 4 = 312dp (fits).

## Tests

- `app/src/test/.../ui/theme/ReactionEmojiTypeTest.kt` (JVM): `reactionEmoji` = 22.5sp = `body` (15sp) x 1.5, same
  family, weight and line height; nothing but the size differs.
- `app/src/androidTest/.../ConversationReactionScaleTest.kt` — `ConversationRoute` over the real msgr.db + runtime:
  1. `longPressShowsEveryQuickEmojiAtOneAndAHalfTimesItsPreviousSizeUnclippedAndApart`: for each of the six quick emoji,
     the Text's own `TextLayoutResult` (GetTextLayoutResult) measures 1.5x (+-2px per edge) the same emoji measured by a
     `TextMeasurer` at the previous `MsgrTypography.body` with the app's fonts and the screen's density (all six,
     the heart U+2764 included), its font size is 22.5sp, its bounds lie inside its button;
     the seven targets are each >= 44dp, pairwise apart and inside the sheet.
  2. `tappingAnEnlargedEmojiAttachesThatReactionToTheLongPressedMessage`: long press, the tapped 😂 is at 22.5sp, tap,
     the 😂 chip appears under the bubble and msgr.db holds this account's 😂.
- `app/src/androidTest/.../ReactionBarNarrowTest.kt` — the stateless `MessageMenu` laid out 320dp wide on any device
  (MSGR-17.3 pattern): the same fit and size assertions, and a tap on an enlarged emoji reports its reaction.
- Shared measurements: `app/src/androidTest/.../ReactionScaleSupport.kt`.
- Named regressions, unchanged: `ConversationReactionDismissTest` (quick bar, re-tap removes, extended picker) and
  `MessageRequestScreenTest` (menu, chips, Back).

## Pre-change reds

Phase `reaction-scale-red` — production code unmodified, the new tests added:

```
./gradlew --continue :app:ktlintAndroidTestSourceSetCheck :app:mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationReactionScaleTest,app.msgr.android.ReactionBarNarrowTest \
  -x forceStopRelaunch --console=plain
```

```
ConversationReactionScaleTest > longPressShowsEveryQuickEmojiAtOneAndAHalfTimesItsPreviousSizeUnclippedAndApart FAILED
  java.lang.AssertionError: 👍 font size expected:<22.5.sp> but was:<15.0.sp>
ConversationReactionScaleTest > tappingAnEnlargedEmojiAttachesThatReactionToTheLongPressedMessage FAILED
  java.lang.AssertionError: tapped emoji size expected:<22.5.sp> but was:<15.0.sp>
ReactionBarNarrowTest > onA320dpScreenTheEnlargedBarKeepsEveryTarget44dpApartAndInsideTheSheet FAILED
  java.lang.AssertionError: sheet DpRect(left=16.0.dp, ..., right=304.0.dp, ...) is not 320.0dp wide
mediumPhoneApi35 Tests 4/4 completed. (0 skipped) (3 failed)
```

That run also flagged three ktlint findings in the new support file (fixed) and showed two test weaknesses, fixed
before the final red: the narrow precondition measured the padded sheet instead of the 320dp container (it now tags
the container), and the font-size check ran before the measured ratio (the ratio now runs first). A post-change run
also showed `TextLayoutResult.didOverflowWidth` reading true for a glyph measured well inside its 44dp box, so
clipping is judged by the glyph's laid-out bounds against its button instead.

Final red — phase `reaction-scale-mutant`: the final tests against a temporary mutant of `MessageMenu.kt` restoring
the fork point's behaviour (emoji at `MsgrTypography.body`, 16dp on the bar's sides); reverted afterwards
(`git diff -- app/src/main` shows only the change above):

```
./gradlew --continue :app:mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationReactionScaleTest,app.msgr.android.ReactionBarNarrowTest \
  -x forceStopRelaunch --console=plain
```

```
ConversationReactionScaleTest > longPressShowsEveryQuickEmojiAtOneAndAHalfTimesItsPreviousSizeUnclippedAndApart FAILED
  java.lang.AssertionError: 👍 width 49px is not 1.5x the previous 49px
ConversationReactionScaleTest > tappingAnEnlargedEmojiAttachesThatReactionToTheLongPressedMessage FAILED
  java.lang.AssertionError: tapped emoji size expected:<22.5.sp> but was:<15.0.sp>
ReactionBarNarrowTest > onA320dpScreenTheEnlargedBarKeepsEveryTarget44dpApartAndInsideTheSheet FAILED
  java.lang.AssertionError: More reactions DpRect(left=281.14285.dp, top=708.9524.dp, right=304.0.dp, bottom=753.1429.dp) is narrower than 44dp
Tests on mediumPhoneApi35 failed: There was 3 failure(s).   (4 tests; the narrow tap case passes either way)
```

The measured ratio reads 1.0 (49px vs 49px) and the 320dp bar squeezes "More reactions" to 22.9dp.

## Post-change results

Phase `reaction-scale-green-2`:

```
./gradlew --continue :app:ktlintCheck :app:detekt :app:compileDebugUnitTestKotlin :app:mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationReactionScaleTest,app.msgr.android.ReactionBarNarrowTest,app.msgr.android.ConversationReactionDismissTest,app.msgr.android.MessageRequestScreenTest \
  -x forceStopRelaunch --console=plain
```

Result: `mediumPhoneApi35 Tests 12/12 completed. (0 skipped) (0 failed)`, `:app:ktlintCheck` and `:app:detekt`
passing, `BUILD SUCCESSFUL in 3m 46s`. The earlier phase `reaction-scale-green` also ran `:app:lintDebug` (passed) and
`:app:testDebugUnitTest --tests app.msgr.android.ui.theme.ReactionEmojiTypeTest` (passed).

In that earlier phase, on a heavily loaded host, `ConversationReactionScaleTest`'s tap case and
`ConversationReactionDismissTest`'s quick-bar case timed out after 10 s waiting for the chip, with the reaction view
already closed by the tap (so `MessageActionsController.react` had run): the reaction is protocol work
(`ConversationActionsRuntime.react` under `Messaging.protocolWork`), and logcat shows the launch's
`prekey_refresh_failed` landing at the timeout. The new test bounds its chip wait at 30 s
(`REACTION_TIMEOUT_MS`, documented there); `ConversationReactionDismissTest` is unchanged and passed in the final run.

Artifacts: `app/build/outputs/androidTest-results/managedDevice/debug/mediumPhoneApi35/` and
`app/build/reports/androidTests/managedDevice/debug/`.

Phase `reaction-scale-heart` (the heart's earlier ratio exemption removed, so all six emoji carry the measured
1.5x assertion): `:app:ktlintAndroidTestSourceSetCheck :app:mediumPhoneApi35DebugAndroidTest` with
`class=app.msgr.android.ConversationReactionScaleTest,app.msgr.android.ReactionBarNarrowTest` — `tests="4"
failures="0" errors="0"`, `BUILD SUCCESSFUL in 58s`.

## Not run here (the lane's gate)

- `./gradlew build check`, `python3 scripts/gate/r8-store-proxies.py`, `bash scripts/gate/detekt-fixture.sh` and the
  focused instrumented phase (`scripts/ci/ui-tests.py --mode focused`) are the lane's gate step.
- `narrowPhoneApi35` was not run: the 320dp proof rides `ReactionBarNarrowTest` on Medium Phone.
- Large system font scales: the tests run at font scale 1; a 22.5sp glyph at a large font scale is not asserted.
