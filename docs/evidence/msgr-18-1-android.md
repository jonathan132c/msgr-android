# MSGR-18.1-ANDROID — contact profile, with Verify safety number moved into it

## Environment

- macOS host, Gradle 8.11.1 wrapper, Gradle managed device `mediumPhoneApi35` (Medium Phone, API 35).
- Every command was run from the gantry kit through its build-queue wrapper (`test_lifecycle.py run … --cwd <worktree>`).

## Design of record

The Contact info artboard (https://claude.ai/artifact/JFYEPyG36XYffcSr2oavRU) could not be opened here: a fetch
returns only the artifact shell, because the page needs a signed-in browser. The screen follows the ticket's text
(structure, copy and states), and every measurement is in MsgrDimens' "Contact profile" block. The artboard comparison
is still a pending step in docs/manual-tests.md.

## Pre-fix red (the moved entry point)

The plan called for running the header-retarget assertion red before the production change. That was not done: the
production change came first. So no observed pre-change failure is recorded here. The regression is pinned
structurally instead:

- Before this ticket, ConversationScreen's header called `actions::onOpenSafetyNumber` (ConversationScreen.kt, the
  `open` value in ConversationHeader), and ShellChatWiring sent that to `openSafetyNumber`. A header tap opened
  Verify safety number.
- ContactProfileScreenTest.theDirectHeaderOpensTheContactProfileAndAGroupHeaderStillOpensGroupInfo checks that the
  direct header calls `onOpenContactProfile` and only that. It records `onOpenSafetyNumber` separately, so the old
  routing would fail it with `["safety"]`. ContactProfileRouteTest checks the same thing end to end: no Verify node
  appears after the header tap. Neither test compiles against the pre-change tree (`onOpenContactProfile`,
  `OPEN_PROFILE` and `ContactProfileTags` do not exist there), so no runnable red exists for them.
- A second round tried a fork-point mutant instead: the header's `open` set back to `actions::onOpenSafetyNumber`,
  running `ContactProfileScreenTest#theDirectHeaderOpensTheContactProfileAndAGroupHeaderStillOpensGroupInfo` through
  the wrapper. The run spent over ten minutes queued for the managed device (`testq: still waiting … 1/2 ui units
  held`) and was stopped before Gradle started. The mutant was reverted, and the tree is byte-identical to the green
  runs below. This red is still NOT OBSERVED.

## Targeted checks run (post-change)

| Check | Command (inside the wrapper) | Result |
| --- | --- | --- |
| :core first-name rule | `./gradlew :core:test --tests app.msgr.core.profile.ContactTitleTest` | pass |
| compile main + tests | `./gradlew :app:compileDebugKotlin`, `:app:compileDebugAndroidTestKotlin :app:compileDebugUnitTestKotlin` | pass |
| static analysis | `./gradlew :core:ktlintCheck :core:detekt :app:ktlintCheck :app:detekt` | pass |
| Android lint | `./gradlew :app:lintDebug` | pass |
| instrumented | `./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ContactProfileScreenTest,app.msgr.android.ContactProfileRouteTest,app.msgr.android.ConversationAcceptGateTest` | 14/14 pass ("Finished 14 tests on mediumPhoneApi35", 0 failed); the gate's `forceStopRelaunch` finalizer was green in the same run |
| header regressions | same task, `class=…TimerScreenTest,…TimerRouteTest,…ConversationScreenTest,…ProfileAvatarScreenTest,…GroupInfoScreenTest,…SafetyNumberScreenTest` | 48/48 pass |

After those runs, the UI state and actions moved from ContactProfileScreen.kt into ContactProfileUiState.kt to keep the
screen under the 500-line warning. The move is a pure split with the same package and declarations. Compile, ktlint,
detekt and `:app:lintDebug` were re-run on the result and all passed.

The first instrumented run went red in four places, and all four had one cause in the tests. A click on the centre of
the header's avatar-and-name block lands on the timer subtitle's 44dp target, which overhangs the block's vertical
centre (MSGR-5.2's `wrapContentHeight(unbounded = true)`). So the "header tap" opened the Timer screen, or nothing
in the stateless test. The tests now tap the avatar at the block's left end (`tapHeaderAvatar` in
ConversationTestSupport), which is the "avatar and name block" entry the ticket names. Production code is unchanged
by this. A later re-invocation of the same command in the same session reported `forceStopRelaunch` red: the
emulator could not resolve a hostname (`android_getaddrinfo failed: EAI_NODATA` in OnboardingRelayRule). That
failure is environmental and unrelated to this ticket's classes, which were up to date and green in that run.

## Not run here

- The full gate `./gradlew build check` (AC6) is the lane's own Gate phase.
- TalkBack on a real phone and the artboard comparison are PENDING in docs/manual-tests.md.
