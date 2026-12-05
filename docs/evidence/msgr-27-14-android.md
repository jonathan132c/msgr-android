# MSGR-27.14-ANDROID — monochrome accent palette and grey received bubbles

## Decisions

- **Values only, one token source.** The accent family in `ui/theme/Colors.kt` (dark) and `ColorsLight.kt` (light)
  takes the ticket's monochrome values; every consumer (AccentFill.kt's fade and 135deg geometry, PrimaryButton,
  sent bubbles, badges, chips, switches, checkboxes, VerifiedBadge, Material primary/onPrimary, the derived
  accentSoft/quoteOnAccent/chipMenuRing tints) follows unchanged. AccentFill.kt, PressGrowth.kt, PressIndication.kt,
  Appearance.kt and AppearanceState.kt are untouched.
- **Received bubbles get their own fade.** New tokens `recv1`/`recv2`/`recvMuted` and `ui/theme/RecvFill.kt` (the
  ONE received-bubble fill, `AccentFillBrush` over the recv stops — the NeutralFill.kt pattern). Received text,
  attachment and voice-note bubbles draw it; their meta text (time line, the voice note's "0:03 · 1x", PreviewCard's
  host line) is `recvMuted`. The neutral fade stays on secondary controls and cards (pinned banner, composer attach,
  header buttons, chips, SecondaryButton, request banner, Retry card).
- **AC3 ratios verified from the committed values** (MonochromeTokensTest computes them; nothing is restated): the
  tightest are dark onAccent on accent2 (~12.3:1 vs 12:1) and dark recvMuted on recv1 (~4.8:1 vs 4.5:1).
- **No raw colour hex outside `app.msgr.android.ui.theme`** was found before or after; the sweep pins it.
- **Design of record** (a claude.ai artifact) was not fetched by this lane; the work implements the ticket's
  transcribed token values. The visual pass is a pending step in docs/manual-tests.md.

## Test changes forced by the palette (fixed the pin, never a floor)

- MsgrColorsTest: accent-family pins updated to the ticket's values; the MSGR-27.11 "old white light ink fails on the
  light fade" boundary became "the retired navy light ink #04213D fails on the light fade" (white is now the light ink).
- NeutralFadeTest, ConversationEmojiBubbleTest, ConversationMessageInkTest: received bubbles expect the recv fade and
  recvMuted meta (`ButtonTestSupport.recvFadeArgb`).
- AccentFadeTest `aLinkTheActiveTabAndTheKeyFieldOutlineStayTheFlatAccent`: observed red on this tree —
  `dark link: accent2 pixels expected:<0> but was:<149>`. Cause: dark accent2 #CDD3CF now lies between the backdrop
  and the flat accent #F2F4F1, so the link's own anti-aliased edges pass through it. `assertFlat` now checks only the
  stop BEYOND the accent from the backdrop (dark accent1 #FFFFFF, light accent2 #0B0F11), which blending cannot make
  and a fade always paints.
- LightModeWalkthroughTest `theMainSurfacesRenderLightWithLegibleText`: observed red on this tree —
  `chat-list still paints the dark background expected:<0> but was:<27>`. Cause: the light accent fade
  #2E3539 → #0B0F11 passes exactly through #0F1315 (the old dark background) in a ~4 px diagonal band of the FAB.
  The check now counts dark-background pixels inside a solid 5x5 patch (`ThemeTestSupport.countArgbAreas`): a painted
  surface always forms one, a gradient band cannot.

## Commands (cwd = the ticket worktree, each through `.claude/hooks/test_lifecycle.py run`)

1. Pre-fix red (stage 1: recv tokens, RecvFill.kt and MonochromeTokensTest added, accent values and bubbles not yet
   changed), `--resource build`:
   `./gradlew --console=plain :app:testDebugUnitTest --tests 'app.msgr.android.ui.theme.MonochromeTokensTest'` →
   BUILD FAILED, 10 tests, 4 failed:
   - `no file under app and core main carries a retired blue or green value in any hex form` —
     `retired accent values found: [.../ui/theme/ChatListTypingDimens.kt: 7DBDF8, .../ui/theme/Colors.kt: 7DBDF8,
     .../Colors.kt: A3D1FA, .../Colors.kt: 509BE6, .../ui/theme/ColorsLight.kt: 185A98, .../ColorsLight.kt: 8CC4F7,
     .../ColorsLight.kt: 4C99E6]` (the AC4 sweep red against the pre-change sources)
   - `the received bubble styles reference recv1, recv2 and recvMuted and none of the neutral fade tokens` —
     `MessageBubble.kt references the neutral fade's neutralFillBrush`
   - `onAccent reaches 12 to 1 on both accent fade stops` — `dark onAccent on accent1 is 10.93:1 (needs 12.0:1)`
   - `the accent family and the received-bubble tokens equal the ticket's hexes in both themes` —
     `dark accent is 0xFF7DBDF8`
   The raw-hex-outside-ui.theme case passed pre-change (nothing to move).
2. Post-change, `--resource build`:
   `./gradlew --console=plain :app:testDebugUnitTest --tests 'app.msgr.android.ui.theme.*'` → BUILD SUCCESSFUL
   (MonochromeTokensTest 10/10, MsgrColorsTest, AccentFillTest, NeutralFillTest, WarnFillTest, PressGrowthTest,
   AppearanceResolutionTest, AppearanceFollowTest, … all green).
3. Instrumented, `--resource device`: see Results.

## Results (emulator: Gradle Managed Device mediumPhoneApi35)

1. Instrumented, `--resource device`, first run on the post-change tree:
   `./gradlew mediumPhoneApi35DebugAndroidTest --console=plain -Pandroid.testInstrumentationRunnerArguments.class=`
   MonochromeAccentRenderTest, NeutralFadeTest, AccentFadeTest, VerifiedBadgeTest, ConversationEmojiBubbleTest,
   ConversationMessageInkTest, LightModeWalkthroughTest, LightModeFormerlyDarkSurfacesTest, ChatListTypingTest,
   WarnFadeTest, ThemeFollowsSystemTest, RestoreScreenTest, BackupsScreenTest, PressIndicationSweepTest,
   PressRowSweepTest, ConversationNewestArrivalTest, ContactProfileScreenTest, UsernameQrTest,
   HeaderButtonPressGrowthTest, PressReviewFixesTest → 95 tests, 3 failed: the AccentFadeTest and
   LightModeWalkthroughTest reds above, and ThemeFollowsSystemTest
   `withTheSystemDarkSettingOffTheAppLaunchesInTheLightTheme` — `dark background pixels on the light shell
   expected:<0> but was:<27>` (same cause as LightModeWalkthroughTest; fixed the same way, as was the identical exact
   count in AppearanceSettingTest's "dark background pixels after Light"). MonochromeAccentRenderTest (all three
   cases, both themes), NeutralFadeTest, ConversationEmojiBubbleTest, ConversationMessageInkTest and VerifiedBadgeTest
   were green.
2. Rerun of AccentFadeTest, LightModeWalkthroughTest, ThemeFollowsSystemTest, AppearanceSettingTest and
   MonochromeAccentRenderTest → 19 tests, BUILD SUCCESSFUL.
3. AC6 receipt, `--resource build`: `./gradlew --console=plain :app:testDebugUnitTest --tests
   'app.msgr.android.ui.theme.AppearanceResolutionTest' --tests 'app.msgr.android.ui.theme.AppearanceFollowTest'
   --tests 'app.msgr.android.ui.theme.PressGrowthTest' --tests 'app.msgr.android.ui.theme.MonochromeTokensTest'` →
   BUILD SUCCESSFUL. `git diff --name-only` against the branch base lists none of AppearanceResolutionTest.kt,
   AppearanceFollowTest.kt or PressGrowthTest.kt.
4. `./gradlew -q :app:detekt :app:ktlintCheck :app:lintDebug :app:compileDebugUnitTestKotlin
   :app:compileDebugAndroidTestKotlin` → clean; `./gradlew -q :app:testDebugUnitTest :app:testReleaseUnitTest` → green.

Not run here: the gate's full instrumented phase (the lane runs it) and the real-phone pass (docs/manual-tests.md).
