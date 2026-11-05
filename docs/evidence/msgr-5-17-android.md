# MSGR-5.17-ANDROID — reaction view stays open after an emoji is selected: evidence

Outcome: **the defect does not reproduce at this HEAD.** On the unmodified worktree (branched off origin/main), every
selection path already closes the reaction view in the same gesture and applies the reaction. No production code
changed. This round adds `ConversationReactionDismissTest`, one route-level case per selection path the ticket names,
as the permanent regression pin; a temporary mutant that drops the dismiss turns all three red, so the test pins the
close itself and not only the reaction write.

Every command ran through the kit's `test_lifecycle.py run` controller with `--resource device`. Device runs used the
Gradle managed device `mediumPhoneApi35` (Medium Phone, API 35, google image, headless) on a macOS host. No physical
device was used.

## Diagnosis (code read)

- Every selection path the reaction view offers goes through ONE production call site: `EmojiButton`'s click in
  `ui/conversation/MessageMenu.kt` → `ConversationActions.onReact` → `ConversationRoute`'s `onReact` (the only
  production override) → `MessageActionsController.react(message, emoji)`. The quick bar (`ReactionBar`) and the
  extended picker (`EmojiPicker`) both render `EmojiButton`; tapping this account's current reaction passes
  `emoji = null`, which removes it.
- `MessageActionsController.react` sets `menu = null` before it launches the store write and send, and
  `ConversationScreen` composes `MessageMenu` only while `state.menu` is non-null (`state.menu?.let { MessageMenu(...) }`),
  so the picker (a flag on the same menu state) closes with it.
- `git log -L 79,85:app/src/main/kotlin/app/msgr/android/ui/conversation/MessageActionsController.kt` lists one
  commit, `7154e31` (MSGR-5.6, the original reactions work): the dismiss has been there since reactions shipped, and
  neither `MessageMenu.kt` nor `MessageActionsController.kt` has changed since.

## New test

`app/src/androidTest/kotlin/app/msgr/android/ConversationReactionDismissTest.kt` — `ConversationRoute` over the app's
real msgr.db and messaging runtime (SeededCredentialsRule's local TLS relay answers the send with 404, which in
production too comes after the store write). One case per selection path the ticket names:

1. `pickingAQuickBarEmojiClosesTheReactionViewAndAppliesTheReaction` — long press → tap "React with 👍".
2. `tappingTheCurrentReactionAgainClosesTheReactionViewAndRemovesTheReaction` — a stored 👍 of this account; the menu
   offers "Remove reaction"; tapping it.
3. `pickingFromTheExtendedPickerClosesThePickerAndTheReactionView` — "More reactions" → tap 🔥 inside the picker
   (an emoji only the picker offers).

Each case asserts, right after the tap's frame settles and with no wait, that no `MESSAGE_MENU` node and no
`EMOJI_PICKER` node exists while the conversation list and composer remain; then, waiting on the store-backed chip
under the bubble (`MessageDao.observeExtras`), that the reaction was applied (chip shown, msgr.db holds this account's
emoji) or removed (no chip, no stored reaction). The overlay is conditionally composed, so its node being gone is the
close itself — a presence boundary, not a measured-layout one. The long press is repeated (bounded by
`ASYNC_TIMEOUT_MS`) until the menu's node appears, because the route ignores a press until its messaging runtime has
loaded; an ignored press changes nothing. No fixed sleep anywhere.

## Pre-change run (unmodified production code; only the new test added)

Phase `msgr-5-17-repro`:

```
./gradlew --continue :app:compileDebugUnitTestKotlin :app:ktlintCheck :app:detekt \
  :app:mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationReactionDismissTest \
  -x forceStopRelaunch
```

Result: `Starting 3 tests on mediumPhoneApi35` → 3/3 completed, 0 failed, 0 skipped
(`TEST-mediumPhoneApi35-_app-.xml`: tests="3" failures="0" errors="0"). All three cases were green. So the named
regression has **no pre-fix red** on Android. The build itself failed only on `ktlintAndroidTestSourceSetCheck` for
the new file (`ConversationReactionDismissTest.kt:93:55 First line of body expression fits on same line as function
signature`), which was fixed by restyling the chip matcher helper (same matcher). `:app:detekt` and
`:app:compileDebugUnitTestKotlin` passed.

## Mutant red (the test pins the close)

To show the test fails when the defect is present, `menu = null` was removed from `MessageActionsController.react`
(a temporary edit), so the reaction is still written but the view stays open. Phase `msgr-5-17-mutant`:

```
./gradlew --continue :app:ktlintAndroidTestSourceSetCheck :app:mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationReactionDismissTest \
  -x forceStopRelaunch
```

```
ConversationReactionDismissTest > pickingFromTheExtendedPickerClosesThePickerAndTheReactionView FAILED
  java.lang.AssertionError: extended picker: reaction views still open after the emoji tap expected:<0> but was:<1>
ConversationReactionDismissTest > pickingAQuickBarEmojiClosesTheReactionViewAndAppliesTheReaction FAILED
  java.lang.AssertionError: quick bar: reaction views still open after the emoji tap expected:<0> but was:<1>
ConversationReactionDismissTest > tappingTheCurrentReactionAgainClosesTheReactionViewAndRemovesTheReaction FAILED
  java.lang.AssertionError: remove by re-tap: reaction views still open after the emoji tap expected:<0> but was:<1>
mediumPhoneApi35 Tests 3/3 completed. (0 skipped) (3 failed)
```

The ktlint check of the restyled test passed in the same run. The mutant was then reverted: `git status` lists no
change under `app/src/main`.

## Post-change results

With the mutant reverted (production code byte-identical to HEAD), phase `msgr-5-17-green`:

```
./gradlew --continue :app:ktlintCheck :app:detekt :app:compileDebugUnitTestKotlin \
  :app:mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationReactionDismissTest,app.msgr.android.MessageRequestScreenTest \
  -x forceStopRelaunch
```

Result: `mediumPhoneApi35 Tests 8/8 completed. (0 skipped) (0 failed)` — the three new cases plus
MessageRequestScreenTest's five (the MSGR-5.6 menu, chips and Back close) — with `:app:ktlintCheck`, `:app:detekt`
and `:app:compileDebugUnitTestKotlin` passing; `BUILD SUCCESSFUL in 1m 13s`.

Artifacts: `app/build/outputs/androidTest-results/managedDevice/debug/mediumPhoneApi35/` and
`app/build/reports/androidTests/managedDevice/debug/`.

## Not run here (the lane's gate)

- `./gradlew build check` (both modules' compile, `:core` tests, lint with warnings as errors, uiScheduleCheck, both
  APKs) is the lane's gate step. No production or `:core` source changed.
- The full instrumented suite with no class filter. `narrowPhoneApi35` was not run: no layout changed.

## Manual reproduction (ticket steps)

Not performed on a physical device; the ticket's steps (open a conversation, long-press, tap an emoji) are exactly what
the three emulator cases drive through the production route.
