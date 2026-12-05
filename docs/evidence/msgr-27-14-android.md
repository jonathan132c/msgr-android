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
  and the flat accent #F2F4F1, so the link's own anti-aliased edges pass through it. Review round 1: `assertFlat`
  checks BOTH stops in both themes, counting a stop pixel only at the centre of a solid 3x3 patch of that stop
  (`countNearPatches`): a one-pixel anti-aliased edge never forms one, a fade always does.
- LightModeWalkthroughTest `theMainSurfacesRenderLightWithLegibleText`: observed red on this tree —
  `chat-list still paints the dark background expected:<0> but was:<27>`. Cause: the light accent fade
  #2E3539 → #0B0F11 passes exactly through #0F1315 (the old dark background) in a ~4 px diagonal band of the FAB.
  Review round 1: the check (here, ThemeFollowsSystemTest and AppearanceSettingTest) counts EVERY dark-background
  pixel — dividers, borders, strokes, glyphs — outside the accent-fade surfaces' own bounds
  (`ThemeTestSupport.argbOutside` over `accentFadeBounds`: the root bounds of the New message button, the composer's
  record/send/save-edit control and the OUTGOING message bubbles — received bubbles stay scanned, see Results 6),
  and the failure message names where the pixels are. A pixel-only rule was tried first (exempt a run of #0F1315 bordering both a
  darker and a lighter shade) and stayed red at 27: read from the run's own capture, all 27 pixels lie in 11 short
  runs along the button's rounded bottom-end edge (x 1010..1029, y 2056..2074 of 1080x2400), where #0F1315 is the
  fade's darkest VISIBLE shade — every neighbour is lighter (#0F1416, #101416 or the edge's anti-aliasing), so no
  pixel rule tells it from painted #0F1315 there.
- Review round 1, received voice note: the unplayed waveform bars (`waveformIdle`, dark #4A565B) measured 1.04:1 on
  the new dark recv1 — red in MonochromeTokensTest's new `a received voice note's unplayed waveform bars reach 3 to 1
  on both received-bubble stops` before the fix. New token `recvWaveformIdle` (dark #9BA7A6, light #6B7678), used by
  VoiceBubble's Waveform for a received note only; the case and a source rule pin it.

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

5. Review round 1, repair 2 (`--resource device`): the run-rule tree was red as the gate saw it —
   `LightModeWalkthroughTest#theMainSurfacesRenderLightWithLegibleText` → `chat-list still paints the dark background
   expected:<0> but was:<27>`. With the New message button's bounds excluded the chat list passed and the
   conversation went red (`1460 px in x 908..1042, y 780..2268`: the sent bubbles), then, with bubbles excluded,
   `21 px in x 1026..1042, y 2252..2268` (the composer's 44dp record control). With all three excluded:
   LightModeWalkthroughTest → BUILD SUCCESSFUL; ThemeFollowsSystemTest, AppearanceSettingTest and AccentFadeTest were
   green in the 16-test run with the button exclusion alone (the later exclusions only leave pixels out). `:app:detekt :app:ktlintCheck
   :app:compileDebugAndroidTestKotlin` clean; `:app:testDebugUnitTest --tests …MonochromeTokensTest --tests
   …MsgrColorsTest` green.
6. Review round 2 (thread on ThemeTestSupport.kt:111): `accentFadeBounds` excluded every `conversation.bubble.*`
   node, received ones too, though the light recv fade never reaches #0F1315. It now keeps a bubble only when it sits
   at its `conversation.message.<id>` row's end edge and clear of its start edge (mirrored under RTL). New
   AccentFadeBoundsTest paints a 12x12 px #0F1315 block inside a light received bubble and one inside a sent bubble and
   requires `argbOutside` to count exactly 144 px, in LTR and RTL. Pre-fix (`--resource device`,
   `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.AccentFadeBoundsTest`)
   → `expected:<144> but was:<0>`. Post-fix, the same class with LightModeWalkthroughTest, ThemeFollowsSystemTest and
   AppearanceSettingTest → 11 tests, 0 failures.

Not run here: the gate's full instrumented phase (the lane runs it) and the real-phone pass (docs/manual-tests.md).
