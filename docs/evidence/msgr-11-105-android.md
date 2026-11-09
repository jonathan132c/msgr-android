# MSGR-11.105-ANDROID — Message entrance review fixes

Both review nits are addressed:

- `ConversationScreen` supplies `LocalLayoutDirection` to `messageEntrance`. The layer resolves bottom-trailing for
  sends and bottom-leading for receives, and mirrors horizontal translation in RTL. The motion sampler is unchanged.
- Sent text links use the same interpolated ink as the body. Metadata interpolates muted to on-accent-muted; quote
  author/excerpt, leading rule and translucent background follow the existing send-fill progress. Incoming, settled
  and reduced-motion endpoint palettes are retained.

Durations, easing, stagger, typing sequencing, row growth, scrolling and once-only entrance tracking are unchanged.

## Regression coverage added

- `ConversationMessageMotionTest`: RTL send/receive bounds at initial, intermediate and resting frames; measured
  LazyColumn item height compared with settled content height during row growth in LTR/RTL; full measured height
  throughout reduced-motion fades. Existing LTR geometry and adjacent motion tests remain.
- `ConversationMessageInkTest`: production `TextLayoutResult` and URL annotations at exact elapsed samples of 0,
  16, 209 (55% of send duration) and 380ms. Checks link/body ink, metadata, quote author/excerpt, URL/range/underline,
  and pixels for the quote rule and translucent background composited over the bubble. A visible `MessageItem`
  fixture avoids the list clipping the initial frame. Separate `ConversationScreen` cases cover visible intermediate
  content through actual arrival wiring and reduced-motion ink from the first fade frame. Incoming, no-entrance,
  completed-entrance and reduced-motion palettes are checked in both layout directions.
- `LinkedBodyTest`: recolouring preserves raw text, link ranges, underline, destinations and click handling.

Tests advance the held Compose clock and await layout, or await a bounded number of frames recorded by the real
entrance layer. They use no wall-clock sleeps. Pixel assertions use measured regions and a four-channel-unit
tolerance; text and annotation assertions inspect resolved production styles.

## Execution status and controller handoff

**No builds, tests, lint, setup or lifecycle-wrapper commands ran in this implementation phase**, as requested by the
controller. The effective-story command succeeded. Source/diff inspection is not runtime or gate evidence. There is
no pre-fix runtime-red result, no post-fix passing result, and no new lifecycle receipt to cite.

The controller owns compilation, static checks, release assembly and the complete gate from the primary checkout's
`.claude/gate-plan.json`. The focused checks from the approved plan remain unrun here:

- JVM: `LinkedBodyTest`, `MessageMotionTest`, `EntrancePlanTest`, `RowPlacementTest`, `NewestArrivalTest`,
  `TypingAnimationTest`, plus Android test Kotlin compilation.
- API 35 instrumentation: `ConversationMessageMotionTest`, `ConversationMessageInkTest`,
  `ConversationNewestArrivalTest`, `ConversationTypingTest`, `ConversationKeyboardTest`, `ConversationLinksTest`.
- App checks: ktlint, detekt, Android lint, debug and release assembly.

Expected runtime-red assertions against the original implementation are RTL send/receive physical anchors and
initial link/metadata/quote colours; these expectations have not been executed. Preservation cases are not intended
as pre-fix failures. The controller must collect actual results before declaring gate/acceptance verification passed.

Original MSGR-21.1 real-phone feel, jank and artboard comparisons remain pending in `docs/manual-tests.md`. The local
fixtures do not establish those observations, transport/decrypt behaviour, or ExpiryWorker timer expiry. Typing stop,
typing-out animation and message timer expiry remain distinct regression boundaries.
