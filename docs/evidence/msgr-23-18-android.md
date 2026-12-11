# MSGR-23.18-ANDROID — My story cell with an active story

What changed: `ui/stories/MyStoryCard.kt` (the card, moved out of StoriesScreen.kt), `Modifier.activeStoryRing`
(StoriesAvatar.kt), `StoriesActions.onOpenMyStory`, the pure `myStoryActions` rule in StoriesRoute.kt, two
StoriesDimens values, two strings, and the tags `MY_STORY_IMAGE` / `MY_STORY_PLUS`. No :core production, manifest,
gradle, contract or migration change.

## Decisions

- The plus badge sits at the image's bottom-left, as AC1/AC2 state (`Alignment.BottomStart`, 4dp past the corner by a
  negative x offset; it mirrors to bottom-right under a right-to-left locale, like every start-aligned element). This
  moves it from the earlier bottom-end corner (the artboard's `right:-4px bottom:-4px`): acceptance review held the
  ticket's criterion over the artboard. `MyStoryCellTest` asserts the badge's left and bottom edges 4dp past the
  avatar's bottom-left corner, and leaves the 135 degree ring sample (now on the badge) out.
- "No ring" without a story means no active-story ring: the artboard's dashed line-strong placeholder outline stays.
- The active ring (circle, 2.5dp solid flat accent, 5dp preview inset) is inferred from the artboard's New-row ring and
  the ticket's word "circular": design/msgr/Stories.dc.html is not in the worktree. Artboard comparison is pending in
  docs/manual-tests.md.
- AC4 is proven through the production `storiesDestinations` graph hosted in a ComponentActivity under a stub photo
  picker (the repo has no espresso-intents), not through MainActivity; AC3 goes through MainActivity.
- Not built: the explicit "Next story" step variant of AC3 (the timer path is proven on the device, the order on the
  JVM in StoryViewerTest), a held-press check that the card does not grow when the avatar is pressed, and the
  missing/corrupt-preview fallback case (the code path draws the initials tile; it is covered by review only).

## Results

Device: Gradle Managed Device `mediumPhoneApi35` (API 35), debug build. Every command ran through the lifecycle
wrapper (`test_lifecycle.py run ... --resource device --`).

- `./gradlew --continue :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:testDebugUnitTest
  --tests=...MyStoryActionsTest --tests=...StoriesUiTest :core:test --tests=...StoryViewerTest :app:detekt
  :app:ktlintCheck :core:detekt :core:ktlintCheck :app:lintDebug`: unit tests green (MyStoryActionsTest 3/3,
  StoryViewerTest 7/7), detekt, core ktlint and lintDebug green. ktlint named three style findings in the new
  androidTest files and `MyStoryCellTest` lacked the `click` import; both were fixed and
  `:app:compileDebugAndroidTestKotlin :app:ktlintCheck :app:detekt :app:testDebugUnitTest` then passed.
- `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=` MyStoryCellTest,
  MyStoryViewerEntryTest, StoriesScreenTest, PressRowSweepTest, StoryViewerEntryRegressionTest, StoriesColdStartTest,
  NeutralFadeTest, OwnStoryMediaTest: 26 tests, 25 green. The one red was a test bug: the no-story ring sample at 45
  degrees lies on the plus badge (accent by design, `ff1e2326`); the sample is now left out. `MyStoryCellTest` alone
  re-run: 5/5 green. The run was stopped when the tests had finished, before the `forceStopRelaunch` finalizer.
  StoryViewerNavigationTest, StoryViewerPlaybackTest, StoriesTabBarUnknownTest were not run (named in the plan).
- Acceptance repair (plus moved to bottom-left): `./gradlew --continue :app:ktlintCheck :app:detekt
  mediumPhoneApi35DebugAndroidTest -x :app:forceStopRelaunch
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.MyStoryCellTest,app.msgr.android.MyStoryViewerEntryTest`
  through the lifecycle wrapper: "Finished 6 tests on mediumPhoneApi35", BUILD SUCCESSFUL, exit 0 (MyStoryCellTest 5,
  MyStoryViewerEntryTest 1). A first run went red in detekt (MaxLineLength on the PlusBadge KDoc), fixed before this one.
- Pre-fix reds were not recorded separately: the new classes were written against the finished code. The pins are
  proven by mutants instead (below). AC3 and AC4's reds against the pre-ticket behaviour are by reading: before this
  change there was no `MY_STORY_IMAGE` node, and `openOwn` sent the whole card to `onOpen(selfAci)`.
- Mutants, one build with all four, then reverted (the tree was checked for the markers afterwards):
  1. `maxByOrNull` -> `minByOrNull` for the preview: `anActiveStoryShowsTheNewest...` timed out waiting for blue.
  2. PlusBadge drawn while active: `theCellReturnsToThePlusWhenTheLastStoryIsDeleted` timed out (the cell never
     reached "image, no plus"); this is the plus-absent signal (the AC1 test hit mutant 1 first).
  3. Active ring drawn in the no-story avatar: `noActiveStoryShowsThePlus...` red, "accent on the placeholder ring".
  4. The card's own action routed to the viewer (`onMyStory = onOpenMyStory`): JVM
     `MyStoryActionsTest` red and `aTapOutsideTheImageOpensTheComposerNotTheViewer` timed out waiting for the
     composer route.

## Not proven

- Full gate (the eight `gate-plan.json` phases, coverage, r8, the file-size gate) was not run by this step; the lane's
  Gate phase owns it. Only the targeted checks above ran.
- The card staying flat while the avatar is pressed (the card's `pressFill` follows its own interaction source while the
  avatar is a separate target) is by construction and review, not a held-press test.
- A missing or corrupt preview file showing the initials tile with the ring kept: by review, no test.
- TalkBack and the artboard comparison: pending in docs/manual-tests.md.
