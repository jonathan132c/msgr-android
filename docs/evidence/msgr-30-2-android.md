# MSGR-30.2-ANDROID — Verified badge on contact avatars and next to verified names

## Design of record

`design/msgr/Main.dc.html` (claude.ai artifact JFYEPyG36XYffcSr2oavRU), the verified contact's avatar (line 70) and
the shared gradient (line 33):

```html
<linearGradient id="vfade" x1="0" y1="0" x2="1" y2="1"> accent-1 → accent-2 </linearGradient>
<div style="position: relative; width: 48px; height: 48px; border-radius: 16px; …">MO
  <svg width="18" height="18" viewBox="0 0 24 24" role="img" aria-label="Verified"
       style="position: absolute; right: -5px; bottom: -5px; overflow: visible">
    <path d="M10.49 1.74Q12.00 0.80 …Z" fill="url(#vfade)" stroke="var(--bg)" stroke-width="3" paint-order="stroke"/>
    <path d="M7.6 12.3l3 3 5.8-6.2" fill="none" stroke="var(--on-accent)" stroke-width="2.4"
          stroke-linecap="round" stroke-linejoin="round"/>
  </svg>
</div>
```

Ported as: the seal path verbatim, filled with `accentFillBrush()` (on a square, CSS 135deg and the SVG's (0,0)→(1,1)
coincide: accent1 at the top-start corner, accent2 at the bottom-end); the 3-unit ring in `MsgrColors.background` drawn
FIRST so the fill covers its inner half (`paint-order: stroke`); the 2.4-unit round check in `onAccent`; 18dp at
bottom-end, 5dp outside the 48dp avatar. Every value lives in `ui/theme/VerifiedBadgeDimens.kt`.
(`design/msgr/Conversation.dc.html` still draws the old header tick `M5 12.5l4.5 4.5L19 7.5`; the ticket replaces it.)

## What changed

- `ui/theme/VerifiedBadge.kt` (new): the one badge composable + `verifiedBadgeSizeFor(style)` (one measured line).
- `ui/theme/VerifiedBadgeDimens.kt` (new): paths, strokes, 18dp / 5dp, the 18/48 · 5/48 tile scale.
- `ui/chatlist/ChatRow.kt`: `BadgedAvatar` — unclipped wrapper, badge at BottomEnd offset 5dp, shown only when
  `row.verified` and the row is Direct; the wrapper's description is "Verified" (`chat_list_avatar_verified`) only
  then. The tick after the name is gone; `ChatListTags.verifiedBadge(id)` now tags the avatar badge.
- `ConversationScreen.TitleColumn` / `ContactProfileScreen` identity: `VerifiedBadge` sized to the name's line
  (`ConversationTags.VERIFIED_BADGE` new; `ContactProfileTags.VERIFIED_CHECK` kept).
- Add members: :core `AddCandidate.verified` / `AddMembersRow.verified`, `AddMembersRules.verifiedPeers`;
  `AddMembersSections.PersonRow` overlays the scaled badge (`AddMembersTags.verifiedBadge(aci)`).
- Deleted: `ConversationIcons.verified` (+ `VERIFIED_STROKE`), `ContactIcons.verified`, `MsgrDimens.verifiedSize`.

## Decisions

- **"Screenshot tests"**: the repo has no Paparazzi/Roborazzi (gradle/libs.versions.toml); adding one is a new gate
  dependency, out of scope. The visual ACs use the repo's convention (AccentFadeTest): instrumented `captureToImage`
  with pixel assertions against the palette tokens, in both themes, plus a PNG per case via `saveScreenshot`
  (pulled into the run's additional test output): `ac1-verified-cell-{dark,light}`, `ac1-unverified-cell-*`,
  `ac4-group-cell-*`, `ac4-note-to-self-cell-*`, `ac3-conversation-header-*`, `ac3-contact-profile-*`.
- **Find contacts** renders matches as text-only rows (FindContactsScreen) — no avatar, so no badge site; inventing
  an avatar tile would be a layout the design does not show.
- **Add members, Contacts tab**: a contact's verified flag comes from its direct conversation's derived `verified`
  (`verifiedPeers`); a contact with no direct conversation reads unverified (a safety number is only marked from a
  conversation's Verify screen). The selected-person chips (28dp) carry no badge: the ticket names the picker's
  avatar placement, and the rows are where it shows.
- **Line height**: the name styles set no `lineHeight`, so the badge is sized to one measured line of the style
  (what the name's Text measures), not the font size.
- **Copy not changed**: Verify's footnote "A check shows next to <name> in your chats." (MSGR-18.4) still reads
  "check"; rewording it is a product-copy call, flagged here, not made.
- **GroupIcons.check** keeps the path `M5 12.5l4.5 4.5L19 7.5`: it is the Add members checkbox tick, not the
  verified mark.

## AC3 source search for the old checkmark

```
grep -rn -E "ConversationIcons\.verified|ContactIcons\.verified|MsgrDimens\.verifiedSize|VERIFIED_STROKE" app/src core/src
```

Pre-change (red — matches):

```
app/src/main/kotlin/app/msgr/android/ui/chatlist/ChatRow.kt:184:                    imageVector = ConversationIcons.verified,
app/src/main/kotlin/app/msgr/android/ui/contact/ContactIcons.kt:21:    val verified: ImageVector = ConversationIcons.verified
app/src/main/kotlin/app/msgr/android/ui/contact/ContactProfileScreen.kt:211:                    imageVector = ContactIcons.verified,
app/src/main/kotlin/app/msgr/android/ui/theme/MsgrDimens.kt:122:    val verifiedSize = 16.dp
app/src/main/kotlin/app/msgr/android/ui/conversation/ConversationScreen.kt:236:                    imageVector = ConversationIcons.verified,
app/src/main/kotlin/app/msgr/android/ui/conversation/ConversationIcons.kt:40:    val verified: ImageVector = stroke("verified", MsgrDimens.verifiedSize, VERIFIED_STROKE, "M5 12.5l4.5 4.5L19 7.5")
app/src/main/kotlin/app/msgr/android/ui/conversation/ConversationIcons.kt:123:    private const val VERIFIED_STROKE = 2.2f
```

Post-change (green): no output, exit 1.

## AC2 change-notice unit test (pin) and its mutant red

`core/src/test/kotlin/app/msgr/core/messaging/SafetyNumberChangeTest.kt`
`MSGR-30_2 a verified contact's change notice is written only after verified reads false` records
`isVerified(peer)` at the moment the SafetyNumberChange row is inserted (the write that makes :app's chat list
re-derive `verified`). The behaviour pre-exists (MSGR-2.6), so the pin's power is shown against a temporary mutant of
`TofuTrustPolicy.verifiedAfterWrite` (`else -> previous.verified`, carrying verified onto a changed key), reverted
after:

```
python3 …/test_lifecycle.py run … --phase core-unit-mutant --resource build -- ./gradlew --console=plain -q :core:test --tests app.msgr.core.messaging.SafetyNumberChangeTest
10 tests completed, 2 failed
  verified as read when each change notice was written ==> expected: <[false]> but was: <[true]>
  verified survived bob's key change ==> expected: <false> but was: <true>   (MSGR-2.6's existing pin)
```

Unmutated: `:core:test --tests …SafetyNumberChangeTest --tests …AddMembersRulesTest` → 10 + 9 tests, 0 failures; the whole `:core:test` suite then passed too.

## Instrumented proofs

Environment: macOS host, Gradle managed device `mediumPhoneApi35` (Medium Phone, API 35).

- `VerifiedBadgeTest` (stateless, dark and light): AC1 measured 18dp badge, 5dp past the avatar's end and bottom;
  seal fade top-start/bottom-end, check = onAccent, ring = background pixels; unverified avatar's bottom-end = tile.
  AC4 group / Note to Self rows flagged verified still draw none. AC5 "Verified" on the verified avatar only.
  AC3 header and profile badge as tall as the name's line, centred on it, after it, same pixel checks.
- `VerifiedBadgeLiveTest` (MainActivity over msgr.db, one activity): Mark as verified ON → badge; OFF → gone; a
  re-keyed peer's PREKEY envelope through MessageReceiver over the same msgr.db → gone; a group of verified members
  and Note to Self → none, with msgr.db's derived `verified` false for both.
- `AddMembersScreenTest.aVerifiedPersonsTileCarriesTheScaledBadgeInBothTabsAndNoOneElsesDoes`.
- Regression pins unchanged: `ChatListScreenTest.onlyAVerifiedPeerGetsTheCheckBadge` (same tag, now on the avatar
  badge), `ContactProfileScreenTest` / `ContactProfileRouteTest` (`VERIFIED_CHECK`), `ConversationScreenTest`.

Targeted run (2026-12-04, during implementation):

```
python3 …/test_lifecycle.py run … --phase instrumented-targeted --resource device -- ./gradlew --console=plain \
  mediumPhoneApi35DebugAndroidTest -x :app:forceStopRelaunch -Pandroid.testInstrumentationRunnerArguments.class=\
  app.msgr.android.VerifiedBadgeTest,app.msgr.android.VerifiedBadgeLiveTest,app.msgr.android.AddMembersScreenTest,\
  app.msgr.android.ChatListScreenTest,app.msgr.android.ContactProfileScreenTest,app.msgr.android.ContactProfileRouteTest,\
  app.msgr.android.ConversationScreenTest
Finished 50 tests on mediumPhoneApi35 — 50/50 completed (0 skipped) (0 failed); BUILD SUCCESSFUL
```

Screenshots pulled into `app/build/outputs/androidTest-results/managedDevice/debug/mediumPhoneApi35/`:
ac1-verified-cell-{dark,light}, ac1-unverified-cell-{dark,light}, ac3-conversation-header-{dark,light},
ac3-contact-profile-{dark,light}, ac4-group-cell-{dark,light}, ac4-note-to-self-cell-{dark,light}. The gate's own
instrumented phase (`scripts/ci/ui-tests.py --mode focused`) is the acceptance run.

Not run: an on-device mutant for AC4 (overlay gated on `row.verified` alone). The stateless AC4 case feeds group and
Note to Self rows with `verified = true`, so only ChatRow's Direct-kind guard keeps them badge-free; removing it
would turn that case red, but that red was not executed here.

Pre-change red: `ChatListTags.avatar`, `ConversationTags.VERIFIED_BADGE` and `AddMembersTags.verifiedBadge` do not
exist before the change, so the new classes do not compile against the fork point; their assertions (avatar
description, overhang geometry, fade pixels) have no production counterpart there.
