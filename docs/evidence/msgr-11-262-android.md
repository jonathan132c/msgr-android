# MSGR-11.262-ANDROID — implementation evidence

Fast follow: the three review nits from MSGR-34.1-ANDROID (time gaps and day-and-time labels). The ticket text is cut off
mid-sentence and its cited line numbers do not match the worktree, so each nit was matched by symbol and the intent
inferred from the code. All three are addressed (none declined).

## Nits and causes

1. **The label slid, scaled and faded with the arriving bubble.** `messageEntrance` wrapped the WHOLE keyed row (label,
   gap and bubble) in one `graphicsLayer`, so MSGR-21.1's offset, scale about the bottom corner and opacity moved the
   day-and-time label too.
2. **The 12 / 20 dp gap sizes lived in :core.** `TimeGap.dp` and two private constants held visual values while
   TimeGapsDimens.kt's header says it is the only place the values live.
3. **"Today" went stale across midnight.** The labels were cut once per `state.clock` value, so an idle open
   conversation read "Today · 23:30" after midnight until something else recomposed it.

## Decisions

- Nit 1: `Modifier.messageEntrance` is split. `messageEntranceHeight(clock)` (the row's height growing 0 to measured,
  content at the top) stays on the row's outer keyed `Column` with `animateItem`; `messageEntranceLayer(...)` (offset,
  scale, opacity, probe) wraps only a full-width `Box` around `MessageItem`. The row stays ONE keyed lazy item, so keys,
  indexes, `isAtBottom`, `PinnedScroll` and retention are untouched and older rows still glide exactly as before.
  Rejected: taking the label fully out of the row's height growth, which would make older rows jump by the label's height
  on frame 0. `MessageItem`'s bubbles are `fillMaxWidth` already, so the bubble layer's pivot x does not move.
- Nit 2: `TimeGap` keeps only `labelled`; `MsgrDimens.timeGapWide` (12 dp) / `timeGapLabelled` (20 dp) are in
  TimeGapsDimens.kt and `timeGapAbove` is an exhaustive `when`. A relocation: no behaviour change, so there is NO
  meaningful pre-fix red; its proof is the token mutant below plus the unchanged measured gaps.
- Nit 3: `ConversationFormat.labelDay` / `millisUntilNextDay` (:core, calendar-counted so DST days are right) feed
  `rememberLabelDay` (:app, `LabelDay.kt`), a delay loop capped at 60 s (a `delay` does not count deep sleep; StoriesRoute
  re-cuts every minute for the same reason) whose value is added to the key of `labels` in `MessageList`. A runtime
  time-zone change is out of scope (the format captures the zone at construction, unchanged).

## Change

- `core/.../conversation/TimeGaps.kt`, `ConversationFormat.kt`.
- `app/.../ui/conversation/MessageEntrance.kt`, `MessageRows.kt`, `ConversationScreen.kt` (+3 lines), `LabelDay.kt` (new).
- `app/.../ui/theme/TimeGapsDimens.kt`.
- Tests: `TimeGapsTest` (enum assertions), `ConversationFormatTest` (+3), app JVM `TimeGapsDimensTest` (new),
  instrumented `ConversationTimeLabelEntranceTest` and `ConversationTimeLabelMidnightTest` (new).
- docs: this note, CLAUDE.md's MSGR-34.1 section, `:core` layout line and evidence list.

No wire, manifest, migration or contract change; `scripts/ci/ui-policy.json` needs none (both new classes match
`*Conversation*` under ui/conversation/**).

## Results

Device: Gradle Managed Device `mediumPhoneApi35` (API 35), every command through the lifecycle wrapper from the worktree.

Observed green after the change:

- `:core:test --tests=app.msgr.core.conversation.TimeGapsTest --tests=...ConversationFormatTest
  --tests=...DayTimeLabelFormatterTest`: BUILD SUCCESSFUL.
- `:app:testDebugUnitTest --tests=app.msgr.android.ui.theme.TimeGapsDimensTest --tests=...MessageMotionTest
  --tests=...EntrancePlanTest --tests=...RowPlacementTest`: BUILD SUCCESSFUL.
- `:core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck :app:compileDebugUnitTestKotlin
  :app:compileDebugAndroidTestKotlin :core:compileTestKotlin`: BUILD SUCCESSFUL.
- `mediumPhoneApi35DebugAndroidTest` over `ConversationTimeLabelEntranceTest`, `ConversationTimeLabelMidnightTest`,
  `ConversationTimeGapsTest` and `ConversationMessageMotionTest`. First run: 18 tests, 2 red, both the entrance class's
  label-position cases. The cause was the TEST's geometry: it took the item's top as the list's bottom edge less the
  item's allocated height, which ignores the list's content padding (-690 px at t = 0 vs -442 px at rest, the same for
  sent and received while the width, height and centre-x assertions before it passed, so not a label shift). The test
  now takes the item's top from the lazy item's own `offset` and `size` (reversed list). Rerun of the entrance and
  midnight classes: 4 tests, 0 failed. `ConversationTimeGapsTest` and `ConversationMessageMotionTest` were green on the
  first run, unchanged.

NOT observed (pending for the lane's gate, no claim made):

- the pre-fix reds of the two new instrumented classes against the unchanged production code (they were written to go
  red on it, see each class's KDoc, but that was a reading, not an observation);
- the nit-2 token mutant (`timeGapWide = 14.dp` red in `TimeGapsDimensTest` and `ConversationTimeGapsTest`, reverted);
- the full lane gate. Real wall-clock midnight on a device is not proven locally.
