# MSGR-21.1-ANDROID — Message send and receive motion

## Environment

- Host: macOS (Darwin 25.6.0), JDK in the 17-23 toolchain range, Android SDK with the emulator.
- Device: Gradle Managed Device `mediumPhoneApi35` (Medium Phone, API 35), the conversation harness the ACs name.
- Every run went through the kit's build-queue lifecycle wrapper (`test_lifecycle.py run ...`), JVM/compile runs with
  `--resource build`, lint and instrumented runs with `--resource device`.

## Design reference

`design/msgr/MessageMotion.dc.html`, artboard "Message send and receive motion" (left 390pt pane = the phone; the
right pane is prototype controls). Its CSS keyframes are the spec and are quoted verbatim in
`app/src/main/kotlin/app/msgr/android/ui/theme/MessageMotionDimens.kt`, the one place their values live:

| Keyframes | Values used |
| --- | --- |
| `send-in` | from translate(-56px, 74px) scale(.9, .82), `--surface` fill, `--text` ink, 15px radius, opacity .9; `--accent` / `--on-accent` by 55 %; rest at 100 %; 380ms cubic-bezier(.2,.9,.25,1.12), origin bottom-right |
| `recv-in` | from translateY(96px) scale(.94) opacity 0; opacity 1 by 35 %; rest at 100 %; 340ms cubic-bezier(.2,.9,.25,1.1), origin bottom-left |
| `row-grow` | height 0 -> measured, 280ms cubic-bezier(.2,.8,.2,1) |
| `typing-out` | opacity 0, translateY(-6px), 140ms ease-in |
| bursts | 70ms apart |
| `fade-only` (reduced motion) | opacity 0 -> 1, 150ms (the ticket's duration; the artboard's fade-only inherits 380/340ms) |

The artboard's list pane has `overflow: hidden`, so a new row's content rising from below is clipped at the list's
bottom edge; the reversed LazyColumn clips the same way. The colours are the existing `MsgrColors.surface` / `text` /
`accent` / `onAccent`; the 15dp radius is the existing `composerControlCorner`.

## Implementation notes for the reviewer

- **MsgrDimens.kt is at the 800-line cap** (790 lines at the fork point). The motion block lives in the sibling
  `MessageMotionDimens.kt` as extension properties of the same `MsgrDimens` object (`MsgrDimens.messageSendMs`, ...),
  with a one-line pointer in MsgrDimens.kt. No existing caller changes.
- **`Modifier.animateItem()` places the existing rows** (review repair; the first cut left it out). Every row of the
  reversed LazyColumn — each message and the typing row — carries `animateItem(fadeInSpec = null, placementSpec =
  rowPlacement(motionEnabled, entrances.growing), fadeOutSpec = null)`. With motion on and no entrance running, the
  placement is row-grow's 280ms tween on its curve, so older rows glide when a row before them appears, goes or resizes
  (the typing row shown or removed, a message deleted or expired, a placeholder's height changing). While an entrance
  runs (`MessageEntrances.growing`, snapshot state set in the composition that starts a non-reduced entrance and
  cleared by the frame loop once the last one ends — two recompositions per arrival, none per frame) the placement is
  null: the new row's own height growth (0 -> measured over 280ms) already moves the older rows each frame, and a
  placement animation re-targeted on each of those frames would trail it a frame behind. Fade in/out are null because
  an entering row's opacity is its entrance's. With motion off the placement is null too (opacity only).
  JVM `RowPlacementTest` pins the rule and the `growing` lifetime across a real run of the frame loop.
- **One-shot.** Running entrances are held beside the list (`MessageEntrances`), never in the items, so a recycled,
  scrolled-back or re-entered row finds no finished entrance. The arrival is detected during the composition that
  receives the rows (previously an effect a frame later), so an entering row's first drawn frame is its start frame.
- **Clock start.** An entrance's clock starts on the frame after its row first draws. A send from far up therefore
  plays its whole motion once the scroll reaches it; an entrance whose row never draws gives up after 2s, so the frame
  loop always ends. The instrumented resting checks are taken one 16ms frame past each duration for this reason.
- **Typing-out** runs only when the typing row was shown in the composition before a peer's row arrives; a plain
  typing stop still removes the row at once (ConversationTypingTest's "no frame work left once typing stops" holds).
  If the route clears `peerTyping` in an emission BEFORE the message row lands, the row is simply removed as today.
- **Reduced motion** uses the shared `rememberMotionEnabled()` (TypingIndicator.kt), read once in MessageList and also
  passed to TypingRow; a 150ms linear opacity fade, no layout/height modifier, no fill/corner cross-fade, no typing fade.

## Pre-change red

- **AC1 (JVM):** red by absence. `MessageMotion` and `NewMessages.entrances` do not exist at the fork point, so
  MessageMotionTest / EntrancePlanTest cannot compile there. Recorded as such, not as a runtime red.
- **AC2-AC4 (instrumented):** ConversationMessageMotionTest needs the new test-only probe seam, so it cannot compile
  against the fork point either. The pre-change behaviour was therefore reproduced as a MUTANT of the new code that
  draws every row exactly as the fork point does: `Modifier.messageEntrance` and `Modifier.typingOut` returned the
  modifier unchanged (no layout, no layer, nothing drawn through the probe) and the sent bubble's look stayed the
  accent bubble's. The mutant was removed right after the run (the shipped code has no flag).

  ```
  python3 .claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode mutate \
    --phase prefix-red-mutant --timeout 3000 --resource device -- ./gradlew :app:mediumPhoneApi35DebugAndroidTest \
    -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationMessageMotionTest \
    -x forceStopRelaunch --console=plain
  ```

  5 tests, 4 failed:

  | Test | At-rest mutant |
  | --- | --- |
  | aSendLiftsOutOfTheComposerAndAReceivedMessageRisesInFromBelow (AC2) | RED, measured: `sent width scale at t = 0 was 1.0, expected 0.9 ± 0.02` |
  | theTypingRowFadesOutBeforeThePeersBubbleEnters (AC3) | RED: `the typing row never reached opacity 0: [null, null, ...]` (no fade-out frame at any of 33 frames) |
  | scrolledUpAReceivedMessageEntersStillAndASendStillScrollsWithItsMotion (AC3) | RED on its send half only: `a send from far up played no send motion within 3008 ms`; its received-while-away half (first visible item held at every sample, no entrance frame, "1 new message" then "2 new messages") passed first |
  | withAnimationsRemovedEachNewBubbleOnlyFadesInOver150Ms (AC4) | RED: `sent was given no fade frame` |
  | openingAndAnOlderPageShowNoEntranceAndNoPill (AC3) | green — the do-not-regress guard, green before and after |

## Post-change results

1. **JVM (AC1):** `test_lifecycle.py run ... --resource build -- ./gradlew :app:testDebugUnitTest --tests
   app.msgr.android.ui.conversation.MessageMotionTest --tests ...EntrancePlanTest --tests ...NewestArrivalTest --tests
   ...TypingAnimationTest :app:compileDebugAndroidTestKotlin --console=plain` — BUILD SUCCESSFUL. The first run had two
   reds in MessageMotionTest's own "part-way just before 55 % / 35 %" checks: both curves overshoot, so a property eased
   over its keyframe stretch reaches 1 a little BEFORE 55 % (fill) / 35 % (receive opacity) and is clamped there, as a
   CSS colour/opacity is. The checks now sample one frame in (part-way) and exactly 55 % / 35 % (complete); the
   production sampler did not change for it.
2. **Instrumented, first run (`--phase postfix`):** classes ConversationMessageMotionTest, ConversationTypingTest,
   ConversationNewestArrivalTest, ConversationKeyboardTest — 24 tests, 23 green, 1 red:
   `theTypingRowFadesOutBeforeThePeersBubbleEnters` (`the bubble started before the typing row was gone: opacity
   0.15`). Cause: the test sampled both at one instant 156 ms after t = 0, which on 16 ms frames lands after both the
   140 ms fade end and the bubble's first frame. The test now records every frame and asserts the ORDER directly (the
   first frame with the bubble above opacity 0 is not before the first frame with the typing row at opacity 0, which
   is at most 140 ms + 2 frames in; no bubble movement before it). The clock now also keeps its final frame drawn once
   before it reports done, so the typing row's last drawn frame is opacity 0 rather than the frame before it.
3. **Instrumented, post-change run (`--phase postfix2`):**

   ```
   python3 .claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode mutate --phase postfix2 \
     --timeout 3600 --resource device -- ./gradlew :app:mediumPhoneApi35DebugAndroidTest \
     -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationMessageMotionTest,app.msgr.android.ConversationTypingTest,app.msgr.android.ConversationNewestArrivalTest,app.msgr.android.ConversationKeyboardTest,app.msgr.android.ConversationScreenTest,app.msgr.android.ConversationRetentionTest \
     -x forceStopRelaunch --console=plain
   ```

   39 tests, 0 failed, 0 skipped, BUILD SUCCESSFUL (results under
   `app/build/outputs/androidTest-results/managedDevice/debug/mediumPhoneApi35/`). All five
   ConversationMessageMotionTest cases are green, and so are the unchanged ConversationTypingTest (incl. "no frame work
   left once typing stops"), ConversationNewestArrivalTest (every MSGR-3.10 case + the MSGR-21.4 pill cases),
   ConversationKeyboardTest (send/receive with the keyboard up), ConversationScreenTest and ConversationRetentionTest.
   `forceStopRelaunch` (the onboarding / Note to Self force-stop proofs, untouched here) was excluded from these
   targeted runs; the gate's own `instrumented` phase runs it.
4. **One later edit not re-run on the device:** an entrance whose row never draws within 2 s now jumps its clock to the
   resting frame before giving up (so a row composed ahead of the viewport can never be left at its first, transparent
   frame). No test case reaches that path; it is covered by the lint/compile run below and by the gate.
5. **Lint:** `:app:ktlintCheck :app:detekt` green after fixing detekt's LongMethod (MessageList: the pinned-banner
   scroll moved to `PinnedScroll`, the typing-row rule to `MessageEntrances.typingRow`), TooManyFunctions
   (MessageMotion's local lerp replaced by `androidx.compose.ui.util.lerp`), ComplexCondition and two over-long comment
   lines, and two ktlint body-expression wraps. Final run on the final sources (`--resource device -- ./gradlew
   :app:ktlintCheck :app:detekt :app:lintDebug --continue`): BUILD SUCCESSFUL. Final JVM + test compile run
   (`:app:testDebugUnitTest --tests …MessageMotionTest …EntrancePlanTest …NewestArrivalTest …TypingAnimationTest
   :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin`): BUILD SUCCESSFUL.
6. **Not run here:** the full gate (`./gradlew build check`, `scripts/gate/r8-store-proxies.py`,
   `scripts/gate/detekt-fixture.sh`, `scripts/ci/ui-tests.py --mode focused …`) is the workflow's Gate step.

## Unchanged regression suites (AC5)

`git diff --stat` against the fork point `fa8619bb` for these five files must be empty:
`app/src/test/kotlin/app/msgr/android/ui/conversation/NewestArrivalTest.kt`,
`app/src/test/kotlin/app/msgr/android/ui/conversation/TypingAnimationTest.kt`,
`app/src/androidTest/kotlin/app/msgr/android/ConversationNewestArrivalTest.kt`,
`app/src/androidTest/kotlin/app/msgr/android/ConversationTypingTest.kt`,
`app/src/androidTest/kotlin/app/msgr/android/ConversationKeyboardTest.kt`.
ConversationNewestArrivalTest's received-from-far-up case already asserts the pill since MSGR-21.4-ANDROID
(`receivingWhileScrolledAwayKeepsThePlaceAndShowsTheNewMessagesPill`), so AC5's wording is met with no edit.

## Pending (not established here)

- Real-device feel, jank and the side-by-side with the artboard: docs/manual-tests.md, "MSGR-21.1-ANDROID".
