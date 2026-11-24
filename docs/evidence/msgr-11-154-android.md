# MSGR-11.154-ANDROID — the Stories tab must not flash on cold start for users who turned Stories off

One of the three MSGR-23.2-ANDROID review nits (the privacy-race nit is MSGR-11.156, the expiry-loop nit MSGR-11.157).

## Cause

`app/src/main/kotlin/app/msgr/android/ui/nav/ShellStoriesWiring.kt:37` (before this change):

```kotlin
val on by remember(settings) { settings?.stories ?: flowOf(true) }.collectAsState(initial = true)
```

msgr.db opens off the main thread, so the shell's first compositions ran with `settings == null` and then with the
flow's `initial = true` before its first emission: `visibleTabs(true)` — the four-tab bar — was drawn, then dropped to
three once the stored false arrived. The KDoc's "never flickers on a fresh launch" held only for the switch on.

## Fix

- `rememberStoriesOn(): Boolean?` — its own `produceState<Boolean?>(null, context)`: `openSettings(context)`, then
  `settings.stories.collect { value = it }` (still live: a toggle re-emits). Null = not read yet; a failed open reads
  on (the switch's default, as before); a stored value is that value. KDoc rewritten to hold for both states.
- `visibleTabs(storiesOn: Boolean?)` → null while unread (the Boolean rule is unchanged). `rememberShellTabs()` is what
  MsgrShell calls; it reports each committed list to the test-only `StoriesTabsProbe` (null in production).
- `StoriesOffEffect` takes nullable tabs and never redirects on the unread state.
- `ShellTabBar`/`MsgrTabBar` take nullable tabs. Null draws the divider and the NavigationBar container (its 80dp
  minimum height) with no item; `ShellTags.TAB_BAR` tags the container. The Scaffold's bottom padding is therefore the
  same before and after the value is read: the tabs appear, nothing moves.
- Not changed: `rememberBlockScreenshots` (secure until read, MSGR-11.15) and `rememberPrivacySettings`.

Refused alternative: a synchronous cached read of the switch before the first frame. msgr.db opens on its
single-writer dispatcher, off the main thread, and the settings are never a first read cached for the process
(MSGR-3.8 / MSGR-11.15), so the unread state is drawn as bar chrome with no tab instead.

## Tests

- App JVM `app/src/test/kotlin/app/msgr/android/ui/nav/VisibleTabsTest.kt` — two new cases: unread → no tab list;
  read on/off → the same tabs as the Boolean rule.
- Instrumented `app/src/androidTest/kotlin/app/msgr/android/StoriesColdStartTest.kt` — Settings.setStories(false|true)
  on msgr.db's writer, `closeMsgrDb()`, MainActivity launched; `StoriesTabsProbe` records every committed tab list from
  the first composition. Off: no recorded list holds Stories, three tabs settle, Chats selected. On: no recorded list
  lacks Stories, four tabs settle, Chats selected.
- Instrumented `app/src/androidTest/kotlin/app/msgr/android/StoriesTabBarUnknownTest.kt` — the stateless MsgrTabBar:
  unread has no tab item and a full-height container; its measured bounds equal the four-tab and three-tab bars'.

- Existing launch tests that touch a tab right after launch now await the tab first, since the items appear only
  once msgr.db answers: NavShellTest (`@Before awaitTabs`), PrivacyTestSupport's `openPrivacy`/`openChats`, and
  ChatListMenuModalityTest's `launch`. The first post-fix run showed why: NavShellTest's
  `everyTabMeetsTheFortyFourDpTouchTarget` read the bar in the unread window ("could not find any node that
  satisfies: Text contains 'Chats' && OnClick is defined"); the other 8 tests in that run passed, the new ones included.

## Results

Device: Gradle managed device mediumPhoneApi35 (Medium Phone, API 35), each run through the kit lifecycle wrapper.

### Pre-fix red (the old read in the new seam)

`rememberStoriesOn` set back to the pre-fix body (`rememberPrivacySettings()` →
`settings?.stories ?: flowOf(true)` → `collectAsState(initial = true)`), everything else as fixed, then:
`./gradlew :app:mediumPhoneApi35DebugAndroidTest -x :app:forceStopRelaunch
-Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.StoriesColdStartTest`:

```
StoriesColdStartTest > storedOffColdStartNeverDrawsTheStoriesTab[mediumPhoneApi35] FAILED
    java.lang.AssertionError: a tab list with Stories was drawn on an off cold start: [[Chats, Calls, Stories, Settings], [Chats, Calls, Stories, Settings], [Chats, Calls, Settings]]
Tests 2/2 completed. (0 skipped) (1 failed)
```

The on case passes against the old read (it pins that the fix adds no three-tab frame; the off case carries the red).
The fix was then restored. The probe is new code, so this red is against the pre-fix read, not literally the pre-fix
tree.

### Post-fix

- `./gradlew :app:testDebugUnitTest --tests app.msgr.android.ui.nav.VisibleTabsTest :app:compileDebugAndroidTestKotlin
  :app:compileDebugUnitTestKotlin`: exit 0.
- `./gradlew --continue :app:detekt :app:ktlintCheck :app:lintDebug :app:compileDebugUnitTestKotlin
  :app:mediumPhoneApi35DebugAndroidTest -x :app:forceStopRelaunch` filtered to StoriesColdStartTest,
  StoriesTabBarUnknownTest, NavShellTest, StoriesSettingTest, StoriesOffRaceTest, StoriesScreenTest, PrivacyScreenTest,
  FlagSecureTest, BlockScreenshotsTest, PrivacyFlagSecureTest, ChatListMenuModalityTest: `Finished 39 tests on
  mediumPhoneApi35`, 0 failed, BUILD SUCCESSFUL.
- The repo gate (`.claude/gate-plan.json`'s phases) is run by the lane's gate phase, not here.
