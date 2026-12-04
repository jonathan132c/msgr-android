# MSGR-27.5-ANDROID — shared press growth on every clickable row and card

Applies MSGR-27.2-ANDROID's shared press (1dp growth, drawn behind the content and unclipped, the raised token for an
unfilled control, no ripple) to rows and cards. Design of record: design/msgr/DesignSystem.dc.html (`.pg` /
`.pg-ghost`: "Rows and cards share the press growth; a row with no fill shows the raised colour while held";
reduced motion keeps only the opacity transition) and Main.dc.html / DesktopContactInfo.dc.html (chat rows as
`pg pg-ghost`, the message-request card and the call buttons as `pg` on the neutral fade).

## Audit — which sites already pressed, which did not

Already the shared press (a plain foundation clickable under MsgrTheme's `LocalIndication = MsgrPressIndication`,
`LocalRippleConfiguration = null`; nothing changed, proven by PressRowSweepTest): chat list rows (ChatRow's
combinedClickable), Privacy/settings rows (ValueRow, NavRow, ActionRow), Calls tab rows, Find contacts matches,
contact profile rows, group member rows (MemberRow) and Add-members rows (`pressFill`), story rows, every
DropdownMenuItem (`pressRaised(RectangleShape)`), the bottom navigation items (`pressRaised(TabPressShape)` on the icon,
fed by the item's interaction source), the contact profile's call shortcut cards (`pressFill(neutral fade)`,
MSGR-27.18) and the return-to-call banner (`pressFill(accent fade)`).

Not visible before this ticket — a `clip` before the clickable cut the 1dp growth back to the bounds (the probe still
reported it, the pixels did not): the message menu's rows (Reply/Edit/Pin/Copy), its "More reactions" button and its
emoji buttons; the Stories header buttons and My story card; the chat list's message-request card.

Left inert on purpose: the four `indication = null` clickables are scrims, not rows — FolderChipMenu's, ShellTabBar's
modal scrim over the tab bar (the live tabs are MsgrTabBar's NavigationBarItems), MessageMenu's and
ChatBackgroundLayer's.

## Fix

- MessageMenu.kt: `menuPress(interactions, fill, onClick)` — `pressRaised(15dp composerControlCorner shape,
  interactions, hover = true)` (or `pressFill(surface2, …)` for the selected emoji) + `clickable(interactions,
  MsgrPressIndication, Role.Button)`; the surface owns the press (`ownsPress`), so no second press is drawn. 44dp
  targets, Role semantics and descriptions unchanged. An unselected emoji's `background(surface)` was the sheet's own
  colour, so it now presses as the raised fill.
- StoriesScreen.kt: the header buttons' and My story card's `clip + background(fade | surface)` became
  `pressFill(fade | surface, shape, enabled = onClick != null)` — the contact profile ActionButton pattern; a disabled
  control stays flat and never grows.
- ChatListScreen.kt: the request card's `clip + background(neutral fade)` became `pressFill(neutral fade, 16dp)`.

No PressGrowth/PressIndication internals and no visual values changed; no new token.

Design note (not changed, flagged): a `pg-ghost` row in Main.dc.html has no border-radius, so the design's pressed row
is square-cornered; the shared indication draws non-square unfilled controls in the 12dp ghost shape (the MSGR-27.2
review-round-1 decision "Clickable rows … keep the 12dp raised press"). The 1dp growth on every side holds either way;
squaring row corners would need a row-specific press shape across every row site and is left for a design decision.

## Proof

Device: Gradle managed device mediumPhoneApi35 (Medium Phone, API 35), macOS host. Command (through the lane wrapper):

```
python3 .claude/hooks/test_lifecycle.py run --workspace android-msgr-27-5-android --cwd <worktree> --mode read \
  --phase instrumented --timeout 3000 --resource device -- ./gradlew mediumPhoneApi35DebugAndroidTest --console=plain \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.PressRowSweepTest,app.msgr.android.PressRowMotionTest
```

- AC1 — `PressRowSweepTest.aChatRowASettingsRowAndACallShortcutCardGrowOneDpWithNoRippleWhileSiblingsStayPut`
  (both themes): chat list row, settings row (ValueRow), the contact profile's Voice card.
- AC2 — `PressRowMotionTest.withAnimationsOffTheFirstFrameAfterPressDownIsTheGrownRaisedShape` (animator duration scale
  0: the first frame the held chat row draws is progress 1 and its bounds +1dp per side; no other progress) and the
  control `withAnimationsOnTheRowPressSpringsThroughIntermediateFrames` (scale 1: intermediate frames recorded).
- AC3 — `PressRowSweepTest.contactMemberStoryMenuAndTabItemsShowTheSharedPressWithNoRippleWhileSiblingsStayPut`:
  Find contacts match, group member row, story row, the message menu's Pin row, the Calls tab (pill 64x32dp +1dp,
  centred on the icon).
- The fixed clip sites — `PressRowSweepTest.theClippedCardsAndMenuControlsShowTheirGrowthOutsideTheirBounds`.

Each site asserts: MsgrPressIndication + null ripple configuration; probe frame at progress 1 drawn = the site's
bounds grown exactly 1dp per side; a rendered pixel half a dp outside the edge turns the press colour (raised token,
surface2, or the neutral fade at that point) where at rest it is not; just inside the edge exactly raised (unfilled)
or unchanged (filled) — no ripple tint; own and sibling `boundsInRoot` equal at rest, held and after release; release
restores the outside pixel.

### Results

- Post-fix (first run): PressRowSweepTest + PressRowMotionTest — 5 tests, 0 failures, BUILD SUCCESSFUL.
- Pre-fix red (the three production sites hand-reverted to the fork point's `clip` + `background` before the
  clickable, tests unchanged): `aChatRow…` (AC1) green — those sites already pressed; `contactMemberStory…` (AC3) RED
  on the menu row: `dark menu item: held, the pixel half a dp outside is #FF171C1F, not the press colour #FF1F262A
  (the growth is clipped or not drawn)`; `theClippedCards…` RED at all 7 sites in both themes (14 failures, collected):
  menu item / More reactions / reaction button — the outside pixel stayed the sheet surface (`#FF171C1F` dark,
  `#FFFFFFFF` light) instead of raised (`#FF1F262A` / `#FFE9ECE6`); selected reaction, My story card, Stories header
  button, message-request card — `no press frame … (raised=false)`: no press surface existed, only the indication's
  raised fill inside the clip.
- Post-fix (after restoring, with the clip test collecting every failure): PressRowSweepTest + PressRowMotionTest — 5 tests, 0
  failures (Medium Phone API 35). Test report: app/build/reports/androidTests/managedDevice/debug/allDevices/.

- Lint and test compile: `./gradlew --continue :app:detekt :app:ktlintCheck :app:lintDebug
  :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin` — BUILD SUCCESSFUL.

Not claimed: the real-phone feel (pending in docs/manual-tests.md, MSGR-27.5-ANDROID); the lane gate's full phases.
