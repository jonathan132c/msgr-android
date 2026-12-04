# MSGR-27.2-ANDROID — 1dp press growth on every button

## Design of record

`design/msgr/DesignSystem.dc.html` (claude.ai artifact JFYEPyG36XYffcSr2oavRU):

```css
.pg::before { inset: 0; border-radius: inherit; background: inherit; opacity: 0; z-index: -1;
              transition: inset .2s cubic-bezier(.2,.9,.3,1.25), border-radius .2s cubic-bezier(.2,.9,.3,1.25), opacity .12s }
.pg:active::before { inset: -1px; opacity: 1 }
.pg[style*="--pr"]:active::before { border-radius: calc(var(--pr) + 1px) }
.pg-ghost::before { background: var(--raised) }
@media (prefers-reduced-motion: reduce) { .pg::before { transition: opacity .12s } }
```

So: the component's own fill, drawn behind it, grows 1px (1dp) on every side and its radius by 1; about 200 ms
with a slight overshoot (the 1.25 control point); a ghost button shows `--raised`; reduced motion drops the growth
animation. `--raised` is "Incoming bubbles, secondary buttons": dark `#1F262A`, light `#E9ECE6` (token table, line 182),
its "muted on raised" contrast 6.2 / 5.0. Light `surface2` is `#E9EEEA`, not `#E9ECE6`, so `raised` is its own token.

## What changed

- `ui/theme/Colors.kt` / `ColorsLight.kt`: `MsgrPalette.raised` (+ `MsgrColors.raised`).
- `ui/theme/PressGrowth.kt` (new, pure): 1dp side growth, +1dp corners, centre-anchored outline growth, one spring
  (damping 0.65, stiffness 1250: settles in ≈ 200 ms, first overshoot ≈ 7 %), `animates(scale)` (scale 0 snaps).
- `ui/theme/PressIndication.kt` (new): `Modifier.pressFill` (filled press surface, pointer-driven or fed by an
  enclosing element's interaction source), `MsgrPressIndication` (the theme's LocalIndication: raised fill for a
  clickable with no press surface; a circle when square, else 12dp rounded), `Modifier.pressRaised` (the same for
  Material TextButton/OutlinedButton), `LocalPressProbe` / `PressFrame` (test-only seam).
- `ui/theme/Tokens.kt`: MsgrTheme provides `LocalIndication = MsgrPressIndication` and
  `LocalRippleConfiguration = null` (Material buttons, Surface, etc. build `ripple()` themselves; null turns it off).
- `ui/theme/AccentFill.kt`: `Modifier.accentFill` is `pressFill`; `MsgrSwitchVisual(interactions = …)` grows an on
  track with its row's press.
- Sites: listed in CLAUDE.md's "1dp press growth on every button" section.

Deviations from the plan, and why:
- No `LocalPressMotion` from `rememberMotionEnabled()` in MsgrTheme: that registers a second animator-scale
  ContentObserver under the chat list (ChatListMotionObserverTest counts exactly 1). Each press reads
  `Settings.Global.ANIMATOR_DURATION_SCALE` once instead — always current, no observer.
- No ModifierLocal hand-off from `accentFill` into Material's internal clickable: Material components never read
  LocalIndication, so the fill node watches its own presses (Initial pass, never consuming) instead. Foundation
  clickables find the press surface above them by node traversal (shared traversal key) and leave the press to it.
- The sent bubble needs no MessageLongPress change: its fill node sees the bubble's presses on the Initial pass
  itself; the long press, link taps and retry are untouched.

The story composer's Post button does not exist on Android: it is MSGR-23.8-ANDROID's and must reuse the shared
`PrimaryButton`, which carries the press (CLAUDE.md, MSGR-27.11). No screen was invented for it.

Where clipping legitimately hides the growth: a fill drawn inside a clipped ancestor (the voice bubble's play button,
the attachment sheet's switch inside its rounded sheet, MSGR-21.1's list-edge clip on an entering bubble) shows the
grown part only where the ancestor allows; the drawn shape is still +1dp (the probe records it).

## Pre-change reds (fork point)

Run on the gate's managed device (Medium Phone API 35, density 2.625) with the change's theme wiring reverted to the
fork point's bytes (`MsgrTheme` providing neither local, `accentFill` = `background`) — the new theme files were
present but unwired. Command:

```
python3 .claude/hooks/test_lifecycle.py run … --phase press-red --resource device -- \
  ./gradlew mediumPhoneApi35DebugAndroidTest --console=plain -q \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.PressRedTest
```

`PressRedTest` (public API only; deleted once its cases were folded into PressIndicationTest / PressIndicationSweepTest):

| case | result at the fork point |
| --- | --- |
| held PrimaryButton: scene pixel 1px outside its left edge | RED — `#FF0F1315`, still the background |
| held no-fill clickable: centre pixel is raised `#FF1F262A` | RED — `#FF0F1315` (no raised fill) |
| the theme's LocalIndication is MsgrPressIndication, ripple configuration null | RED — `androidx.compose.material3.RippleNodeFactory` |
| held accent Material button: fill pixel unchanged | green — pins nothing: the platform ripple animates on real time, not the paused test clock, so the AC3 "no ripple" proof is the signal case above, not this pixel |

## Post-change results

Instrumented, Medium Phone API 35 (gate's managed device), iterated directly with a class filter through the forge
lifecycle (`./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=…`); the
gate's own instrumented phase (`scripts/ci/ui-tests.py --mode focused …`) is the workflow's to run.

| class | result |
| --- | --- |
| PressIndicationTest (AC1: held PrimaryButton +1dp/side, corner +1dp, outside pixel → fill, neighbours unchanged, overshoot, release + cancel restore; AC2: raised centre pixel + circle growth; scale 0 → every frame settled; scale 1 → intermediate frames) — light and dark | 4/4 green (13:48 UTC run) |
| PressIndicationSweepTest (AC3: primary, secondary and Material accent buttons, unread badge, sent bubble, switch on, checked checkbox, selected radio, selected folder chip, icon button, text button — light and dark) | green (14:05 UTC run) |
| Unchanged regression pins in the same run: AccentFadeTest, AccentFadeTouchTargetTest, RestoreScreenTest, BackupsScreenTest, ChatListFolderMenuTest, ChatListFolderMenuNarrowTest, FolderChipHapticTest, TimerScreenTest, ChatListMotionObserverTest (still 1 observer), ConversationMessageMotionTest, PrivacyScreenTest, AddMembersScreenTest, ConversationLinksTest | all green (98 tests in the combined run; its one red was the sweep's own text-button touch check, since corrected — a TextButton lays out at Material's 40dp and extends its touch area itself) |

JVM (`./gradlew :app:testDebugUnitTest :app:testReleaseUnitTest`, whole suites): green, incl. PressGrowthTest 9/9 and
MsgrColorsTest 26/26 in both variants. `:core:test` green. Lint: `:app:detekt :app:ktlintCheck :app:lintDebug` clean;
`:app:assembleDebug :app:assembleRelease` (R8) build.

Two test-harness findings, fixed in PressTestSupport and recorded so they are not rediscovered:
- The paused test clock moves the spring, but the window draws on the platform's own frame: a probe read straight
  after `advanceTimeBy` saw the previous frame (a held button read progress 0). `awaitDraw()` (a root capture, which
  draws) follows every clock step before the probe is read.
- The emulator's long-press timeout is 400 ms: holding a chat row or bubble for 400 ms opened its menu (a second
  window root). Holds are 380 ms — past the ~200 ms spring plus a scrolling list's 100 ms tap delay.

## AC3 repair (acceptance attempt 2)

The acceptance check found the sweep read only bounds, a 44dp floor (skipped for the bubble, chip and text button),
no padding, and cited other pins for "identical to before this change". PressIndicationSweepTest now reads, for every
case, `Measured` (PressTestSupport): layout bounds, the padding around the element's first text, the bounds of every
node under it, and the touch bounds of its clickable node (`SemanticsNode.touchBoundsInRoot`, widened by the platform
to its 48dp minimum touch target). Each case:

- is composed first under the fork point's theme locals (Material `ripple()` as LocalIndication, a default
  RippleConfiguration — what MaterialTheme gave MsgrTheme's content before this change) and measured, then under this
  change's theme: the two `Measured` values must be equal ("identical to before this change", measured);
- asserts touch bounds ≥ 48dp on both axes, for all eleven cases (no exemptions);
- presses and holds, and the `Measured` value while held must equal the one at rest.

`thePressModifiersAddNoLayoutOrTouchArea` covers the site edit itself, which the theme twin cannot (the sites call
`pressFill` in production code): on a clickable laid out at 40dp, below the touch target, the fork point's
`background(fill, shape)` vs this change's `pressFill(fill, shape)`, and a TextButton without vs with `pressRaised()`,
measure identically in both themes. The staged diff changes no size, padding or minimum-size modifier (only draw
modifiers were swapped or added), so the two together are the fork-point comparison for every case.

| run (Medium Phone API 35, class filter `PressIndicationSweepTest`) | result |
| --- | --- |
| this change | 2/2 green (14:47 UTC) |
| mutant: `pressFill` prefixed with `padding(1.dp)` (reverted after the run) | `thePressModifiersAddNoLayoutOrTouchArea` RED ("dark filled button: size, padding and touch target, fork point vs this change"); the theme-twin sweep stays green, as expected, since the mutant is in both of its renders |

Not met here: the story composer's Post button is not pressed. No story composer exists on Android; it is
MSGR-23.8-ANDROID's (not a blocker of this ticket), and no decision removes the Post button from this ticket's scope.

Not run locally: the unit coverage floors (`coverageCheck` needs the device-class queue here) and the gate's full
instrumented selection; both are the workflow's Gate phase.

## Review round 3: header icon buttons clipped their growth

The thread "header icon buttons clip before their clickable": six 44dp buttons applied
`.clip(RoundedCornerShape(MsgrDimens.headerButtonCorner))` BEFORE `.clickable`. A clip before a modifier clips
everything drawn after it, including the clickable's indication, so `MsgrPressIndication`'s 1dp growth was cut back
to the button's bounds. The sites were the conversation header's HeaderButton, the chat list's HeaderButton (Camera,
More options), the Calls tab's CallBackButton, the image viewer's Close and "Try again", and the view-once viewer's
Close. PressIndicationSweepTest's icon-button case used a fixture with no clip, so it never covered these sites. The
probe could not catch it either, because it reports the shape the node drew, before any ancestor clip.

Fix: the clip is removed from each chain and `.size` stays, so the indication draws its own circle or 12dp ghost
shape unclipped. The chat list's `.clip(…).background(MsgrColors.surface)` became
`.pressFill(SolidColor(MsgrColors.surface), RoundedCornerShape(MsgrDimens.headerButtonCorner))` before the clickable.
That fill now grows too, and the clickable leaves the press to it (`ownsPress`), so the press is drawn only once.

Test: instrumented HeaderButtonPressGrowthTest presses and holds each REAL composable in both themes. It reads the
rendered root's pixel half a dp outside the button's left edge, at mid-height. At rest that pixel is not the press
colour. While held it must be the press colour: `raised`, or `surface` for the chat list's filled button.

| run (Medium Phone API 35) | result |
| --- | --- |
| HeaderButtonPressGrowthTest on the pre-fix chains | RED: "dark conversation header button: held, the pixel half a dp past the edge is #FF0F1315, not the press colour #FF1F262A (the growth is clipped)" |
| HeaderButtonPressGrowthTest + PressIndicationSweepTest after the fix | 4/4 green |
| `:app:ktlintCheck :app:detekt :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin` | green |
