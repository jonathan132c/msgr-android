# MSGR-5.21-ANDROID — emoji-only messages under three emoji render at double size without a bubble: evidence

Outcome: a text message whose body is 1 or 2 emoji (grapheme clusters, whitespace allowed between them), sent or
received, renders at `MsgrTypography.emojiLarge` (30sp, exactly 2x the 15sp `body`) with no bubble fill behind it,
keeping its meta line (time, delivery state, "Not sent · tap to retry" + the retry tap). Three or more emoji, or any
other non-whitespace character, keep the regular 15sp text in the regular bubble.

Every command ran through the kit's `test_lifecycle.py run` controller, cwd = the worktree. Device runs use the Gradle
managed device `mediumPhoneApi35` (Medium Phone, API 35, headless) on a macOS host.

## Change

- `core/.../conversation/EmojiMessages.kt` (new): `emojiCount(body)` — `\X` grapheme clusters, whitespace clusters
  skipped, every other cluster classified by the shipped `StoryReactionEmoji.isValid` allowlist (one definition of an
  emoji in the codebase), null on the first other cluster or for a null/empty/blank body; `isLarge` = 1..2.
- `app/.../ui/theme/Type.kt`: `MsgrTypography.emojiLarge` — Hanken 400, 30sp; `body` except the size.
- `app/.../ui/conversation/EmojiBubble.kt` (new): `showsLargeEmoji` and the bubble-less `EmojiBubble`, dispatched from
  `MessageBubble.kt`'s `MessageContent` (MessageBubble.kt was 439 lines, so the new layout is a sibling file).
- `app/.../ui/conversation/ConversationTags.kt`: `emojiBody(id)`.

## Decisions (each one line, so a reviewer sees them as choices)

- Bare digits, `#` and `*` are not emoji; only full keycap sequences (`1️⃣`) count — the same rule as
  `StoryReactionEmoji` (MSGR-23.5).
- Whitespace between emoji is allowed; an empty or whitespace-only body is regular.
- A 1-2-emoji message carrying a quote, a story quote or a link preview keeps the regular bubble: those blocks are
  drawn inside it. The spec is silent on them.
- The bubble-less meta line is `MsgrColors.muted` (as on an incoming bubble and the system rows), not
  `onAccentMuted`, since no accent fill sits behind it.
- A pictograph outside `StoryReactionEmoji`'s hand-built ranges renders regular size (fails toward the regular
  bubble). The paired iOS ticket MSGR-5.22-IOS should match these rules.

## Tests

- `core/src/test/.../conversation/EmojiMessagesTest.kt` (AC3): family ZWJ = 1, skin tone = 1, VS16 heart / flag /
  keycap = 1 each, whitespace allowed, 3 and 10 emoji counted but not large, `🙂a` / `hi 🙂` / `🙂1` / `1` / `#` /
  `🙂!` / `ok` / `🙂 🙂 x` regular, null / empty / blank regular.
- `app/src/test/.../ui/theme/EmojiBodyTypeTest.kt`: `emojiLarge` = 30sp = `body` x 2, nothing else differs.
- `app/src/androidTest/.../ConversationEmojiBubbleTest.kt` (AC1, AC2) over the production `MessageItem`:
  - `oneOrTwoEmojiRenderAtTwiceTheSizeWithNoBubble`: sent and received 😂, 👍🏽❤️ and the ZWJ family — the body's
    `TextLayoutResult` font size is 30sp AND its measured size is 2x (±3px) the same text laid out at `body` in the
    same composition; the pixels just inside the bubble's leading and trailing edges are the screen background, not
    accent (sent) / surface2 (received); the meta line is displayed inside the bubble's bounds.
  - `threeEmojiOrMixedTextKeepTheRegularBubble`: sent and received 😂😂❤️, `hi 🙂`, `😂 a` — 15sp, the same edge
    pixels ARE the bubble fill, no large body node, meta line inside the bubble.
  - `aFailedLargeEmojiStillShowsNotSentAndRetriesOnTap`: a failed sent 😂 is large, shows "Not sent · tap to retry"
    and a tap on it calls `onRetry` once.

## Results

### AC3 — counting logic (JVM)

Phase `core-unit`: `./gradlew :core:test --tests app.msgr.core.conversation.EmojiMessagesTest --console=plain` —
`tests="7" failures="0" errors="0"`, `BUILD SUCCESSFUL`.

Red against new logic — phase `core-mutant`: a temporary mutant of `EmojiMessages` that counts code points instead
of `\X` clusters (reverted afterwards), same command:

```
EmojiMessagesTest > a skin-tone variant counts as one emoji() FAILED            (EmojiMessagesTest.kt:43)
EmojiMessagesTest > whitespace between and around emoji is allowed() FAILED     (EmojiMessagesTest.kt:59)
EmojiMessagesTest > VS16, flag and keycap sequences each count as one emoji() FAILED (EmojiMessagesTest.kt:52)
EmojiMessagesTest > a ZWJ family sequence counts as one emoji() FAILED          (EmojiMessagesTest.kt:36)
EmojiMessagesTest > three or more emoji are counted but not large() FAILED      (EmojiMessagesTest.kt:66)
7 tests completed, 5 failed
```

### AC1 — pre-change red

Phase `emoji-bubble-red`: `showsLargeEmoji` temporarily never true (every text through the unchanged `TextBubble`,
i.e. the fork point's rendering), reverted afterwards:

```
./gradlew --continue :app:mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationEmojiBubbleTest \
  -x forceStopRelaunch --console=plain
```

```
ConversationEmojiBubbleTest > aFailedLargeEmojiStillShowsNotSentAndRetriesOnTap FAILED
  java.lang.AssertionError: failed: body font size expected:<30.0.sp> but was:<15.0.sp>
ConversationEmojiBubbleTest > oneOrTwoEmojiRenderAtTwiceTheSizeWithNoBubble FAILED
  java.lang.AssertionError: sent '😂': body font size expected:<30.0.sp> but was:<15.0.sp>
mediumPhoneApi35 Tests 3/3 completed. (0 skipped) (2 failed)
```

The AC2 case passed in that run: its edge pixels read the accent / surface2 fill of the unchanged bubble, which
also shows the pixel probe lands inside a real bubble's fill.

### AC2 — discriminance (mutant)

Phase `emoji-bubble-mutant`: `EmojiMessages.LARGE_MAX` temporarily 3 (the 1..2 bound widened to 1..3), reverted
afterwards, same command:

```
ConversationEmojiBubbleTest > threeEmojiOrMixedTextKeepTheRegularBubble FAILED
  java.lang.AssertionError: sent '😂😂❤️': body font size expected:<15.0.sp> but was:<30.0.sp>
mediumPhoneApi35 Tests 3/3 completed. (0 skipped) (1 failed)
```

### Post-change

Phase `emoji-bubble-green`: the new class with the neighbouring bubble suites (MSGR-21.1 motion, MSGR-11.105 ink,
MSGR-5.10 links):

```
./gradlew --continue :app:mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationEmojiBubbleTest,app.msgr.android.ConversationMessageMotionTest,app.msgr.android.ConversationMessageInkTest,app.msgr.android.ConversationLinksTest \
  -x forceStopRelaunch --console=plain
```

Result: `Finished 27 tests on mediumPhoneApi35`, 0 failed, `BUILD SUCCESSFUL in 3m 9s`.

App JVM: `EmojiBodyTypeTest` (2) and `ReactionEmojiTypeTest` (2) passed in phase `emoji-lint-unit`.

Lint: phase `emoji-lint-unit` (`:core:ktlintCheck :core:detekt :app:ktlintCheck :app:detekt
:app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:lintDebug`) passed `:app:lintDebug`,
`:app:detekt` and both test compiles, and found two issues in the new files: detekt `ReturnCount` in
`EmojiMessages.count` (rewritten as one lazy `all` over the clusters, same behaviour) and a ktlint body-expression wrap
in the new UI test. Phase `emoji-lint-fix` (`:core:test --tests …EmojiMessagesTest`, the same ktlint/detekt tasks and
both test compiles) then exited 0, with `EmojiMessagesTest` 7/7 green over the rewritten count.

Artifacts: `core/build/reports/tests/test/`, `app/build/reports/tests/testDebugUnitTest/`,
`app/build/reports/androidTests/managedDevice/debug/mediumPhoneApi35/`.

## Not run here (the lane's gate)

- `./gradlew build check`, `python3 scripts/gate/r8-store-proxies.py`, `bash scripts/gate/detekt-fixture.sh` and the
  focused instrumented phase (`scripts/ci/ui-tests.py --mode focused`) are the lane's gate step.
- Large system font scales and `narrowPhoneApi35` were not run; the tests run at font scale 1 on Medium Phone.
