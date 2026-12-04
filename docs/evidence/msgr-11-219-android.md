# MSGR-11.219-ANDROID — the MSGR-27.18 review nit on the undocumented, unpinned neutral-fade surfaces: evidence

The one nit is addressed in the diff (not declined).

## The nit

The ticket's task text is cut off ("…neither the docs nor the tests men"). Its readable part says: the MSGR-27.18 diff
moved two more surfaces from flat `MsgrColors.surface` to `neutralFillBrush()` — the chat list's message-request
banner and the contact profile's Retry card — but neither the docs nor the tests mention them. The cited line
(`ChatListScreen.kt:886`) comes from the earlier diff; the banner is `RequestBanner` in today's `ChatListScreen.kt`.

## Resolution

Both halves of the nit (docs and tests) are addressed. No production code changed.

- Docs: `app/.../ui/theme/NeutralFill.kt`'s header comment, the worktree `CLAUDE.md` "Neutral two-tone fade" section
  (plus a MSGR-11.219 paragraph) and `docs/evidence/msgr-27-18-android.md`'s "What changed" list now name the
  message-request banner (`RequestBanner`, a static `.background` after its clip) and the contact profile's
  failed-load Retry card (`ContactProfileStatus`, `ContactProfileTags.RETRY`). The `NeutralFill.kt` change is comment
  only.
- Tests: `NeutralFadeTest.theMessageRequestBannerAndTheRetryCardAreTheNeutralFadeInBothThemes`, in dark and light
  themes. It renders the stateless `ChatListScreen` with one request row (ChatListBannerTest's fixture) and runs
  `assertNeutral` on `ChatListTags.REQUEST_BANNER`. Then it renders `ContactProfileStatus(failed = true)` and runs
  `assertNeutral` on `ContactProfileTags.RETRY`. `assertNeutral` checks the measured fill: two rendered pixels must
  match the fade at those points, and the corners extrapolated from them must match neutral1/neutral2. A flat fill
  fails. PNGs: `nit-{dark,light}-request-banner`, `nit-{dark,light}-retry`.

`ChatListScreen.kt` (exactly 500 lines) and `ContactProfileStatus.kt` are not edited. ChatListBannerTest's
geometry checks and ContactProfileRouteStatesTest are unchanged.

## Decision: scope

Other `neutralFillBrush()` users are also missing from NeutralFill.kt's header list: `StoriesScreen.kt`,
`GroupInfoScreen.kt`, `ContactProfileScreen.kt`'s other cards, `AddMembersOverlays.kt` and `BackupsButtons.kt`. Some of
these are already covered in CLAUDE.md's section. The nit names only the request banner and the Retry card, so the
others are left as they are and noted here.

## Results

These runs used the kit's `test_lifecycle.py run` controller in the worktree on macOS, on the Gradle managed device
`mediumPhoneApi35` (Medium Phone, API 35).

### Post-fix green (clean tree)

Phase `post-fix-green`:

```
./gradlew mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.NeutralFadeTest,app.msgr.android.ChatListBannerTest,app.msgr.android.ContactProfileRouteStatesTest \
  --console=plain -q
```

13 tests, 0 failures: NeutralFadeTest's 6 cases (including the new one), ChatListBannerTest's 2 and
ContactProfileRouteStatesTest's 5. The finalizing `:app:forceStopRelaunch` proofs were also green.

### Pre-fix reds (two flat-fill mutants, each reverted)

The production fade already existed, so the defect these tests catch is a future regression to a flat fill. Each
surface was mutated on its own to `.background(MsgrColors.surface)` and run in phase `mutant-red-banner` or
`mutant-red-retry`:

```
./gradlew mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.NeutralFadeTest \
  -x forceStopRelaunch --console=plain -q
```

1. `RequestBanner` flat: NeutralFadeTest 6 tests, 1 failure —
   `nit-dark-request-banner top-start (31, 13) #FF171C1F is not the fade's #FF272F35`.
2. `ContactProfileStatus` Retry card flat (with the banner restored): NeutralFadeTest 6 tests, 1 failure —
   `nit-dark-retry top-start (31, 13) #FF171C1F is not the fade's #FF272F35`.

Each case stops at its first failing assertion, which is in the dark theme, so the light-theme assertions were never
shown red. The two light tokens are close to each other: light neutral1 (#FBFCF9) is within tolerance of the light
background, as the MSGR-27.18 evidence records. Both light-theme assertions pass after the fix.

### Lint and compile

`./gradlew --continue :app:detekt :app:ktlintCheck` is green after the KDoc was re-wrapped for detekt's
MaxLineLength. `./gradlew :app:compileDebugAndroidTestKotlin :app:compileDebugUnitTestKotlin` is green.

## Lane gate (AC2)

The delivery lane's Gate phase runs the `.claude/gate-plan.json` gate on the final revision. The `instrumented` phase
is required because the diff touches `app/src/androidTest`. No JVM unit test was added or changed. The lane records
the receipts. Only the targeted runs above were made here. The only `app/src/main` change is comment lines in
`NeutralFill.kt`.
