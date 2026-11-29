# MSGR-11.197-ANDROID — the two MSGR-5.21 review nits on the large emoji layout: evidence

Both nits are addressed in the diff (none declined). The ticket's line anchors (`EmojiBubble.kt:356` / `:361`) do
not exist — the file was 70 lines; the body Text was lines 56-61 and the meta Text 62-67. The fix targets the nits'
substance.

The original rendering checks ran through the kit's `test_lifecycle.py run` controller in the worktree on macOS.
Device runs use the Gradle managed device `mediumPhoneApi35` (Medium Phone, API 35).

## Change

- `app/.../ui/conversation/EmojiBubble.kt`:
  - nit 1 — the meta line (time/status, or "Not sent · tap to retry") is drawn on its own `MsgrColors.surface2`
    rounded pill, End-aligned under the emoji, so a MSGR-29.1 chat background photo never shows straight behind the
    muted ink. The Column's retry `clickable`, width cap, padding and the `emojiBody` tag are unchanged.
  - nit 2 — `largeEmojiText(body)` uses Kotlin's whitespace definition, like the classifier. It drops leading and
    trailing whitespace and collapses each interior run to one space. `remember(message.body)` reuses the normalized
    text when delivery status changes.
- `app/.../ui/theme/EmojiBubbleDimens.kt` (new): `MsgrDimens.emojiMetaCorner` (9dp), `emojiMetaHorizontal` (8dp),
  `emojiMetaVertical` (2dp) — a sibling file, as MsgrDimens.kt is past the 500-line warning.

## Decisions

- The surface2 pill supersedes msgr-5-21-android.md's "muted ink, since no accent fill sits behind it": the ink stays
  `muted`; it now has a surface to sit on. The emoji themselves stay bubble-less (MSGR-5.21's AC).
- The trim is render-only. `EmojiMessages` is untouched, so classification still reads the stored body and
  EmojiMessagesTest's `" 🙂\n❤️ "` = 2 pin stands; the stored/sent body is unchanged.
- An inner run becomes ONE space rather than nothing, so a sender's `😂 ❤️` keeps its gap; only a newline or a wider
  run is narrowed.

## Tests

- `app/src/androidTest/.../ConversationEmojiBubbleTest.kt` (two new cases; the three existing methods unchanged, the
  fixture gains one regular-size reference Text below the row):
  - `theMetaLineAndNotSentSitOnTheirOwnSurface` — for sent and received 😂 and 👍🏽❤️ and a failed sent 😂, the captured
    pixel 2px before the meta text's leading edge, at its mid-height, is `surface2` and not the screen background.
  - `aWhitespacePaddedEmojiBodyDrawsOnOneLine` — body `" 😂\n❤️ "`, found by `ConversationTags.emojiBody`: 30sp, ONE
    line, measured 2x (±3px) `"😂 ❤️"` laid out at `body`.
- `app/src/test/.../ui/conversation/LargeEmojiTextTest.kt` (JVM) covers padded and newline-separated bodies, a clean
  body, a null body, and a run of U+001C plus U+00A0 between emoji. The padded bodies still classify as two emoji.
- `test/test_ui_emoji_policy.py` runs the focused runner and native launcher up to the Gradle launch for each isolated
  emoji path, with and without its mapping. It checks the exact class filter at the launch boundary and verifies
  that the mapping clears the path's coverage gap.

## Results

### Pre-fix red

Phase `emoji-meta-red` (the new cases against the unchanged EmojiBubble.kt):

```
./gradlew --continue :app:mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationEmojiBubbleTest \
  -x forceStopRelaunch --console=plain
```

```
ConversationEmojiBubbleTest > aWhitespacePaddedEmojiBodyDrawsOnOneLine FAILED
  java.lang.AssertionError: padded body lines (drawn ' 😂
  ❤️ ') expected:<1> but was:<2>
ConversationEmojiBubbleTest > theMetaLineAndNotSentSitOnTheirOwnSurface FAILED
  java.lang.AssertionError: sent '😂' Delivered: pixel beside the meta text (its pill): actual=fff5f7f4, expected=ffe9eeea
mediumPhoneApi35 Tests 5/5 completed. (0 skipped) (2 failed)
```

The three pre-existing methods passed in that run.

### Post-fix

Phase `emoji-meta-green-2`, same command: `ConversationEmojiBubbleTest` tests="5" failures="0" errors="0" — the two
new cases and the three MSGR-5.21 cases (no bubble fill at the bubble's mid-height edge pixels, the regular bubble for
three emoji / mixed text, the failed send's "Not sent" and single retry) all green. (Two earlier attempts,
`emoji-meta-green` and `emoji-meta-green-retry`, ran no test: an adb install timeout on the shared emulator, then an
instrumentation "Process crashed" before the first test, 0 tests.)

Phase `emoji-lint-unit`: `./gradlew --continue :app:ktlintCheck :app:detekt :app:lintDebug
:app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:testDebugUnitTest --tests
app.msgr.android.ui.conversation.LargeEmojiTextTest --tests app.msgr.android.ui.theme.EmojiBodyTypeTest` — exit 0.

Artifacts: `app/build/outputs/androidTest-results/managedDevice/debug/mediumPhoneApi35/`,
`app/build/reports/tests/testDebugUnitTest/`.

## Lane gate (AC2)

AC2 is pending a full worktree gate and diff-scope verification on the final revision. The eight phases in
`.claude/gate-plan.json` are `check`, `r8-store-proxies`, `detekt-fixture`, `core-unit`, `app-unit`,
`app-release-unit`, `coverage`, and `instrumented`. The `coverage` phase runs `./gradlew --console=plain coverageCheck`
over both modules, and the instrumented phase includes `forceStopRelaunch`. The delivery lane records the gate receipts
for the final revision.

The repair's Gantry `coverage` check ran `./gradlew --console=plain coverageCheck` in this worktree at `62c38c73`
with the staged review fixes. It exited 0. Gradle validated the existing test compilation and test results for
`:core` and `:app` debug. The combined report measured 37.28% branch, 34.48% line and 35.69% method coverage.

An earlier `check` phase passed all 24 `uiScheduleCheck` tests, including the new emoji policy test, and exited 1 at
`:app:compileReleaseKotlin` with unresolved references. The focused release check
(`./gradlew --console=plain :app:testReleaseUnitTest --tests app.msgr.android.ui.conversation.LargeEmojiTextTest`)
then compiled release Kotlin and release unit tests and passed both cases. This repair's focused release check
exited 0 with the compilation and both test results up to date.

The repair's Gantry `instrumented` check for `app.msgr.android.ConversationEmojiBubbleTest` on `mediumPhoneApi35`
exited 0. Gradle reused the current Android test compilation and the report with five passing cases. The
`forceStopRelaunch` finalizer ran all five relaunch proofs successfully (`build/force-stop-relaunch.json`).

The earlier wrapper runs covered `7bee223e`. The saved diff-scope check covered `65efcc7`. At that revision,
the selector receipt recorded a completed instrumented run with exit 1. `OnboardingForceStopTest.stage` had
crashed during Compose teardown before publishing its PID.

For either isolated emoji path, the selector test shows that the unmapped case records a coverage gap and keeps
the smoke and always-run classes. Mapping the path adds `ConversationEmojiBubbleTest` to that selection. For the
ticket diff, the existing conversation rule for `EmojiBubble.kt` already selects that class.

The [runner](../../scripts/ci/ui-tests.py) keeps `mode=focused` for `unmapped-or-shared` and appends the
`-Pandroid.testInstrumentationRunnerArguments.class` filter. The [native launcher](../../scripts/ci/native_fail_fast.py)
passes that command to `ProcessScope.launch`, where the test captures it. The completed
`build/ui-selection.json` receipt at `62c38c73` records exit 0, a 60-class Gradle filter, and `unmapped-or-shared`
coverage gaps for `scripts/ci/ui-policy.json` and `test/test_ui_emoji_policy.py`. Coverage gaps remain pending for the
full suite. An explicit full run omits the filter.
