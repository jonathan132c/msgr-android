# MSGR-11.197-ANDROID — the two MSGR-5.21 review nits on the large emoji layout: evidence

Both nits are addressed in the diff (none declined). The ticket's line anchors (`EmojiBubble.kt:356` / `:361`) do
not exist — the file was 70 lines; the body Text was lines 56-61 and the meta Text 62-67. The fix targets the nits'
substance.

Every command ran through the kit's `test_lifecycle.py run` controller, cwd = the worktree, on a macOS host; device
runs use the Gradle managed device `mediumPhoneApi35` (Medium Phone, API 35).

## Change

- `app/.../ui/conversation/EmojiBubble.kt`:
  - nit 1 — the meta line (time/status, or "Not sent · tap to retry") is drawn on its own `MsgrColors.surface2`
    rounded pill, End-aligned under the emoji, so a MSGR-29.1 chat background photo never shows straight behind the
    muted ink. The Column's retry `clickable`, width cap, padding and the `emojiBody` tag are unchanged.
  - nit 2 — the body Text draws `largeEmojiText(body)`: trimmed, and every whitespace run between the emoji (a newline
    included) collapsed to one space, so no blank 30sp line or leading/trailing gap is drawn.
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
- `app/src/test/.../ui/conversation/LargeEmojiTextTest.kt` (JVM): the drawn text for padded/newline bodies, a single
  inner space kept, a null body; and that the stored padded body still counts as 2.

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

The lane's gate ran every `.claude/gate-plan.json` phase in this worktree at head `784e6c27` (clean tree, base
`81f59250`), each through `test_lifecycle.py run`:

| Phase | Argv | Repair gate 1 | Repair gate 2 |
|---|---|---|---|
| file-size | gantry `source_size.py --root .` | exit 0 | exit 0 |
| check | `./gradlew build check -x test -x testDebugUnitTest -x testReleaseUnitTest -x unitCoverageReport -x coverageCheck --console=plain` | exit 0 | exit 0 |
| r8-store-proxies | `python3 scripts/gate/r8-store-proxies.py` | exit 0 | exit 0 |
| detekt-fixture | `bash scripts/gate/detekt-fixture.sh` | exit 0 | exit 0 |
| app-unit-changed | `./gradlew --console=plain :app:testDebugUnitTest --tests=LargeEmojiTextTest` | exit 0 | exit 0 |
| app-release-unit-changed | `./gradlew --console=plain :app:testReleaseUnitTest --tests=LargeEmojiTextTest` | exit 0 | exit 0 |
| instrumented | `python3 scripts/ci/ui-tests.py --mode focused --receipt build/ui-selection.json -- ./gradlew mediumPhoneApi35DebugAndroidTest --console=plain` | exit 1 (below) | exit 0 |

core-unit, app-unit, app-release-unit and coverage are deferred by the lane's narrow gate (only the unit tests a
ticket adds or changes run locally); hosted CI's `checks` job runs all four on the PR head, green.

The instrumented phase is the full phase argv (no `-x forceStopRelaunch`), not the AC1 single-class run. Its
selection fell back to 60 classes (`test-inventory-needs-policy-update`, plus `EmojiBubbleDimens.kt` and
`LargeEmojiTextTest.kt` unmapped), `ConversationEmojiBubbleTest` among them; repair gate 2 completed in 341 s, exit 0.

Repair gate 1's one red, on the same head and tree: `LinkPreviewRoundTripTest >
aRemovedAutomaticPreviewIsNotFetchedAgainAndSendsTextOnly` — `ComposeTimeoutException: Condition still not satisfied
after 20000 ms` at 148/309 tests, 0 assertion failures before it. This ticket does not touch link previews (the diff
is EmojiBubble.kt, EmojiBubbleDimens.kt and their tests), and the same class passed in repair gate 2 with no code
change, so it is a timing flake on the shared emulator, not a behavior change.
