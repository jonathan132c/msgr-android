# MSGR-34.1-ANDROID — time gaps and day-and-time labels in a conversation

Design of record: `design/msgr/TimeGapsConversation.dc.html` (phone) and `TimeGapsTablet.dc.html` (tablet), read for the
separator (`role="separator"`, `aria-label` = text, 12px, 600, `var(--muted)`, `align-self: center`) and the list gap.

## Decisions

- **12 dp vs the artboard's 20 px.** The phone artboard draws the 14:02 bubble, 32 minutes after 13:30, with
  `margin-top: 10px` on top of the list's `gap: 10px` (20 px); the tablet artboard uses `gap: 12px` + `margin: 8px`. The
  ticket's rule is explicit: 20 minutes up to 2 hours is 12 dp, beyond 2 hours is 20 dp plus a label, and the default
  stays 10 dp on every width (the app has no tablet layout yet, MSGR-10.2). The ticket's numbers were followed; the
  disagreement is noted in `ui/theme/TimeGapsDimens.kt` and in the pending TalkBack/artboard step of
  `docs/manual-tests.md`.
- **Separator semantics.** Compose's `Role` has no separator value (`Button`, `Checkbox`, `Switch`, `RadioButton`, `Tab`,
  `Image`, `DropdownList`, `ValuePicker`, `Carousel`) and Compose semantics have no role description. So
  `DayTimeLabel` is a `Box`: the drawn `Text` is `hideFromAccessibility()` (its `GetTextLayoutResult` stays for the
  style proof), and a same-size `AndroidView` of `TimeLabelAccessibilityView` (draws nothing, important for
  accessibility) carries `contentDescription` = the text and, through an `AccessibilityDelegateCompat`,
  `AccessibilityNodeInfoCompat.roleDescription` = "Separator" (string `conversation_time_label_role`) — the Android
  form of `role="separator"`, read by TalkBack after the text. (Acceptance round 1 found the first version's internal
  `TimeLabelSemantics.Separator` semantics key invisible to accessibility services; it was removed.)
  ConversationTimeGapsTest reads the view's own `createAccessibilityNodeInfo()` and asserts the content description,
  the role description, importance and that the view's size equals the drawn label's.
- **Page boundary.** The oldest LOADED row is not necessarily the conversation's first (`MESSAGE_PAGE` = 100).
  `ConversationUiState.olderMessagesMayExist` (route: `messages.size >=` the window those messages were queried
  with, the test `onReachedOldest` uses) keeps that row at the default gap with no label until the real first row is
  loaded; reading the queried window, not the live one, keeps the row unlabelled while a widened page is loading.
- **`Later`.** A message dated after today (skewed sender clock) is an explicit branch of `DayTimeLabelFormatter`: its
  full date, with the year when it is not this year.
- **Inside the keyed item.** The label and extra spacing are inside each message's own lazy item (`itemsIndexed`, key =
  message id): no extra lazy item, so `PinnedScroll` indexes, `NewMessages.isAtBottom`, `onReachedOldest`'s key match
  and the retention sweep keep their meaning. `MsgrDimens.messageGap` and the `spacedBy` arrangement are untouched
  (`MsgrDimens.kt` is not edited; the new values are in `TimeGapsDimens.kt`).
- **Moved code.** `messageRows` and `MessageRowMotion` moved from `ConversationScreen.kt` (499 lines, one under the
  warning) to `MessageRows.kt`; `ConversationScreen.kt` is now 461 lines.
- **Tablet width.** The instrumented test lays the same single-pane screen out in a `requiredSize(1180.dp, 820.dp)` box
  (the TimeGapsTablet artboard size) and first asserts the measured list width is at least 840 dp. Bounds are read from
  `boundsInRoot` in px and divided by the root density, so no density override can skew them.
- **Copy** ("Today", "Yesterday") is in `:core`, following MSGR-34.5's literals; it is not translatable yet.

## Commands

```
python3 .../test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode mutate --phase core-targeted --timeout 900 --resource device -- ./gradlew --console=plain :core:test --tests=app.msgr.core.conversation.TimeGapsTest --tests=app.msgr.core.conversation.DayTimeLabelFormatterTest
python3 .../test_lifecycle.py run ... --phase app-compile ... -- ./gradlew --console=plain :app:compileDebugKotlin :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin -q
python3 scripts/ci/ui-tests.py --mode focused --receipt build/ui-selection.json -- ./gradlew mediumPhoneApi35DebugAndroidTest --console=plain
```

## Pre-fix reds (signal before the diff)

The mutant is `TimeGaps.between(Long?, Long)` always returning `TimeGap.Default`, which renders exactly like the fork
point (no label, the list's 10 dp everywhere). Run through the lifecycle wrapper (`--phase mutant-red`):

- `:core:test --tests=...TimeGapsTest`: 8 tests, 6 failed (20:00, 2:00:00, 2:00:01, the first message, the +/-1 ms
  edges, the kind x direction loop). The two default-side cases stay green, which is their point.
- `mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationTimeGapsTest`:
  5 tests, 5 failed, every one on a missing label node (`Failed: assertExists`) or the label text (`Text + EditableText =
  [Today · 13:26]`).
- At the fork point itself the new core tests are a compile red (unresolved `TimeGaps` / `DayTimeLabelFormatter`).

The post-fix runs below came first; the mutant was applied afterwards and then reverted to the original source
(`grep -c MUTANT TimeGaps.kt` = 0). The lane's gate rebuilds from that source.

## Post-fix results (before the mutant was applied)

Through `test_lifecycle.py run ... --phase verify-all`:

- `./gradlew --continue :core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck :app:compileDebugAndroidTestKotlin
  :app:compileDebugUnitTestKotlin :core:test --tests=app.msgr.core.conversation.TimeGapsTest
  --tests=app.msgr.core.conversation.DayTimeLabelFormatterTest`: BUILD SUCCESSFUL in 3m 35s.
- `python3 scripts/ci/ui-tests.py --mode focused --receipt build/ui-selection.json -- ./gradlew
  mediumPhoneApi35DebugAndroidTest --console=plain`: `Finished 318 tests on mediumPhoneApi35`, 0 failed, 0 skipped,
  BUILD SUCCESSFUL in 17m 20s. The selector fell back to 62 classes (`test-inventory-needs-policy-update`, plus the
  informational `unmapped-or-shared` gap for the `core/` paths and `ui-policy.json`), which include
  `ConversationTimeGapsTest` and every conversation suite (Screen, Route, Keyboard, Retention, NewestArrival,
  MessageMotion, Typing, Links, EmojiBubble, ReferenceGeometry, StoryReply, ...).
- Not run here: `./gradlew check`'s release lint, `r8-store-proxies`, `detekt-fixture`, the whole `:core:test`,
  `:app:testDebugUnitTest` / `testReleaseUnitTest` and `coverageCheck` — the lane's gate owns them.

## Acceptance round 2 (separator role)

- `./gradlew --continue :app:compileDebugKotlin :app:compileDebugAndroidTestKotlin :app:detekt :app:ktlintCheck
  :app:lintDebug -q`: exit 0.
- `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationTimeGapsTest`:
  `Finished 5 tests on mediumPhoneApi35`, 0 failed, BUILD SUCCESSFUL in 9m 31s.
- No separate pre-fix red was run for the node-info assertion: against round 1's code no view carries the label's tag,
  so `assertNotNull("no accessibility view tagged …")` cannot pass there.

## Existing tests touched

None. No existing suite went red, so none was edited or weakened.

## Review notes

- The artboard's 20 px before the 14:02 bubble against the ticket's 12 dp is recorded above and left to the pending
  artboard comparison in `docs/manual-tests.md`.
- The node info's role description is proven by the instrumented test; what TalkBack actually speaks stays a pending
  step in `docs/manual-tests.md`.
