# MSGR-33.6-ANDROID — the screenshot warning dot

Story: a red dot on the avatar of anyone whose primary phone allows screenshots, wherever their picture appears.
Environment: host JVM 17 for :core and :app unit tests; the instrumented classes are compiled here and run by the lane's
`instrumented` phase on the `mediumPhoneApi35` managed device (`python3 scripts/ci/ui-tests.py --mode focused`). Nothing
in this file claims an instrumented run: see "Results" for what ran locally.

## Decisions

1. **The flag does not reuse ProfileCipher's scheme.** The ticket's field key
   `b3e30dadc8f72c5589a137d39a1d243ad60abee4257c5179bdb19f353f787ee7` reproduces only with HKDF info
   `msgr-profile-v1/flags` (the iOS and desktop derivation); Android's name/about/avatar keys use `msgr-profile-v1:<field>`
   and an AAD of `field‖0‖aci`. The flag is sealed with the `/` info and NO AAD (ProfileFlagsTest pins both vector
   strings byte for byte, which is also the first local proof of the no-AAD half). `ProfileField` therefore has no Flags
   entry (ProfileCipherTest pins exactly name/about/avatar) and ProfileCipher is untouched. The existing name/about/avatar
   divergence from iOS/desktop (`:` vs `/`, AAD) is out of scope and was NOT changed; it is flagged to the controller.
2. **`PUT /v1/profile` still requires nameCiphertext and aboutCiphertext**, so a flags publish first reads what the relay
   holds (GET /v1/profile/{self}), opens its name and about under the stored key and re-seals them (fresh nonces) beside
   the avatarKey its avatar URL serves: a name, about or picture another device published is never reverted to this
   phone's older `profile_self` row (PR #210 review). The local row's texts are used only when the relay has no
   profile (404); with no local row at all, nothing is sent and no request made (`PublishResult.NoProfile`). A failed
   GET sends nothing (`Failed`), a relay flag that already opens to this value sends nothing (`Unchanged`, so a
   relaunch does not re-PUT), and a relay profile the key cannot open or whose avatar URL names no own avatarKey sends
   nothing (`Unreadable`). One lock serializes `publish`
   and `publishFlags`, so it cannot send an old name over an edit in flight (ProfileFlagsPublishTest, red without the
   lock; the other-device, unchanged and unreadable cases are pinned there too).
3. **A linked device never writes the key.** The deviceId comes from the stored credential in `Messaging.get`
   (`build(..., selfDeviceId)`), is never relayed, and `ScreenshotFlagSync.flagFor` answers null for any id but 1, which
   omits the key (the raw JSON key check in ProfileFlagsPublishTest) and keeps the relay's stored value.
4. **No shared person-avatar composable existed** (profile/AvatarImage.kt is JPEG preparation only), so `PersonAvatar` was
   introduced and every person tile now goes through it. The dot is its own semantics node beside the tile, so it
   survives the contact profile's `clearAndSetSemantics` initials. Tests use `useUnmergedTree = true`.
5. **`setContactProfile` gained `screenshotsAllowed` with a default of false** (not required, as the plan had it): ProfileSync,
   the only production caller, always passes the opened value (ProfileFlagsSyncTest pins that), and ~20 test call sites in
   unrelated suites needed no edit. `ProfilePublisher.flags` IS a required constructor parameter.
6. **A failed GET keeps a held flag; a decrypt failure or a 404 clears it** (ProfileFlagsSyncTest).
7. **Surfaces.** The chat list, conversation header, contact profile, Group info's member rows, the Add members and New
   group pickers, the Stories list's person rows and the user's own avatar in Settings carry the dot. Group message sender
   avatars, the New-message sheet and the Calls tab draw no person tile on Android: nothing to mark, nothing invented.
8. Migration 0024 (numbered after 0023, no shipped migration edited). If another in-flight ANDROID ticket also claims 24,
   the rebase renumbers; nothing here is edited in place.

## Commands and results (this session)

All run from the ticket worktree through `test_lifecycle.py run … --resource device`.

| Check | Command | Result |
| --- | --- | --- |
| vectors, client wire, migrations | `./gradlew :core:test --tests=…ProfileFlagsTest --tests=…ProfileClientTest --tests=…MsgrMigrationsTest` | green |
| whole :core suite | `./gradlew :core:test` | green |
| app JVM | `./gradlew :app:testDebugUnitTest --tests=…ScreenshotFlagFollowTest --tests=…ScreenshotDotSizeTest --tests=…InAppSoundsFollowTest` | green |
| compile app + tests | `./gradlew :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin` | green |
| lint + test compile | `./gradlew :core:ktlintCheck :app:ktlintCheck :core:detekt :app:detekt :app:compileReleaseUnitTestKotlin :app:compileDebugAndroidTestKotlin` | green (final run, with the :core suite and the three app JVM classes) |

Not run by this session: the lane's `instrumented` phase (ScreenshotWarningDotTest, ScreenshotWarningDotRouteTest,
ProfileDaoTest and the mapped regressions) and the coverage phase; they are the gate's.

## Mutant reds (each run once red, reverted, then green)

| Mutant | Test that went red |
| --- | --- |
| HKDF info `msgr-profile-v1:flags` (Android's existing scheme) | ProfileFlagsTest: field key, both sealed strings, both opened vectors |
| `flagFor` returning the setting instead of its inverse | ScreenshotWarningTest (primary rule); ProfileFlagsPublishTest: launch/toggle, first publish, omitted-flag cases |
| `publish` without the lock | ProfileFlagsPublishTest: name edit in flight vs flags publish |
| a 404 that keeps a held flag | ProfileFlagsSyncTest: held true flag falls back to false |
| `followMessagingSettings` without `ScreenshotFlagSync.follow` | ScreenshotFlagFollowTest: launch, toggles, no-repeat (3 of 4; the linked-device case is green by design) |

The instrumented mutants of the plan (dot aligned TopEnd, absent read as allowed, per-surface wiring dropped) were NOT
run: no emulator was driven in this session.

## Pre-change state

The new tests reference new APIs (`ProfileFlags`, `PersonAvatar`, `screenshotsAllowed`), so the base commit cannot compile
them; the reds above are mutant reds, stated as such.

## Pending

The live round trip against a deployed relay running MSGR-33.2-SERVER, the TalkBack reading and the two-phone checks are
steps in docs/manual-tests.md ("MSGR-33.6-ANDROID"), not claimed here.
