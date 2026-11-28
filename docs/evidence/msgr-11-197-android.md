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

Every required `.claude/gate-plan.json` phase was re-run in this worktree at head `7bee223e` (the merge of origin/main
onto `3a1c5649`; base `81f59250`), each with the plan's exact argv, unfiltered, through the kit's
`test_lifecycle.py run --phase <name>`. The phase names below are the plan's names. Repair attempt 4 changes only this
section, so the code those runs cover is the code at the pushed head. These are lane-wrapper runs, not the engine
gate's scoped receipts: the lane's own Gate step records those.

| Phase (receipt) | Argv | Result |
|---|---|---|
| check | `./gradlew build check -x test -x testDebugUnitTest -x testReleaseUnitTest -x unitCoverageReport -x coverageCheck --console=plain` | exit 0, BUILD SUCCESSFUL in 7m 42s (incl. uiScheduleCheck) |
| r8-store-proxies | `python3 scripts/gate/r8-store-proxies.py` | exit 0, "8 proxied store interfaces survive R8 intact in app/build/outputs/apk/release/app-release-unsigned.apk" |
| detekt-fixture | `bash scripts/gate/detekt-fixture.sh` | exit 0, "OK: detekt fails on the fixture, naming file and line" |
| app-unit | `./gradlew --console=plain :app:testDebugUnitTest` | exit 0, BUILD SUCCESSFUL in 1m 6s |
| app-release-unit | `./gradlew --console=plain :app:testReleaseUnitTest` | exit 0, BUILD SUCCESSFUL in 2m 43s |
| instrumented | `python3 scripts/ci/ui-tests.py --mode focused --receipt build/ui-selection.json -- ./gradlew mediumPhoneApi35DebugAndroidTest --console=plain` | run 1: exit 1 — 309/309 tests passed (0 failed, 0 skipped), then `:app:forceStopRelaunch` red; run 2: exit 0 — `mediumPhoneApi35DebugAndroidTest` UP-TO-DATE (run 1's green results), `:app:forceStopRelaunch` green (build/force-stop-relaunch.json), BUILD SUCCESSFUL in 13m 43s |

The plan requires `instrumented` because the diff touches `app/src/main/*` and `app/src/androidTest/*`. Both runs
used the full argv, with `forceStopRelaunch` included. This is not the AC1 single-class run. The selection fell back
to 60 classes (`test-inventory-needs-policy-update`; `EmojiBubbleDimens.kt` and `LargeEmojiTextTest.kt` unmapped).
`ConversationEmojiBubbleTest` was among them.

Run 1's one red was in the force-stop driver, not in a test. `OnboardingForceStopTest`'s `stage` half crashed before
it published its pid. The crash was `java.lang.ArrayIndexOutOfBoundsException: length=1280; index=-56` at
`androidx.compose.runtime.SlotWriter.moveSlotGapTo`, thrown during `CompositionImpl.dispose` from
`Activity.performDestroy`. That is the onboarding screen; this diff does not touch it. The phase was re-run once,
unchanged. Gradle kept the instrumented task UP-TO-DATE, so run 2 re-executed only `forceStopRelaunch`, and its four
proofs (MSGR-3.17, 3.20, 20.4 and 25.2, stage and verify) all passed. The run 1 crash is recorded here as observed,
not as fixed.

No narrow `*-changed` phase is counted toward AC2. The plan has no such phase, and app-unit and app-release-unit above
ran their whole suites. core-unit and coverage are not required for this diff, because it changes nothing under
`core/`. Hosted CI's `checks` job ran both on the PR head and they were green.

An earlier gate run at `784e6c27` had one red: `LinkPreviewRoundTripTest >
aRemovedAutomaticPreviewIsNotFetchedAgainAndSendsTextOnly` failed with a 20 s `ComposeTimeoutException` at 148/309.
That class passed in the full `instrumented` run above, and this diff does not touch link previews.
