# MSGR-33.6-ANDROID — screenshot warning dot: evidence

Ticket: a red dot on the avatar of anyone whose phone allows screenshots. The primary device (deviceId 1) seals
`{"screenshotsAllowed":true|false}` from its own Block screenshots setting into the profile's `flagsCiphertext`; a
reader opens a peer's flag wherever peer profiles are fetched and stores it; every person avatar draws the dot for a
stored `true`.

## 1. The contract gap: AAD (resolved before any production code)

The ticket gives the profile key (0x11 x32), the nonce (0x22 x12), the field key and the two 61-byte strings, but NO
AAD and no owner ACI. Every existing profile field binds `field || 0x00 || owner aci` (docs/content-schema.md, item 4),
so the choice was not free. A throwaway JUnit case (deleted, never committed) derived the key with libsignal's
`HKDF.deriveSecrets(0x11 x32, UTF-8 "msgr-profile-v1/flags", 32)` and sealed both plaintexts under four AAD candidates
with javax.crypto, then compared the base64 to the ticket's strings.

- Field key: `b3e30dadc8f72c5589a137d39a1d243ad60abee4257c5179bdb19f353f787ee7` — equals the ticket's. The info uses a
  SLASH (`msgr-profile-v1/flags`); the existing fields' colon prefix (`ProfileCipher.INFO_PREFIX`) is not reusable.
- AAD candidates `empty`, `"flags"`, `"flags" 0x00`, `"flags" 0x00 owner-aci`: ONLY `empty` reproduces BOTH strings byte for
  byte (true = `ASIiIiIiIiIiIiIiIvq9mvSpXiHLI6Efj/Mgg0XHAxicJJqc/FlBVBTpQKZfvZWg2BTkpVjr5jqzrQWpqw==`, false =
  `ASIiIiIiIiIiIiIiIvq9mvSpXiHLI6Efj/Mgg0XHAxicJJqO70BXTGnpQKZfCnFCtSrUh5mGHTmNTkTEtA==`). The other three candidates
  agree on the first 45 bytes (version, nonce, ciphertext: the AAD only changes the tag) and differ in the tag.
- Rule kept: empty AAD. The flag is therefore bound to no owner; a reader needs only the profile key. Stated in
  docs/content-schema.md item 8 and pinned by ProfileFlagsTest (an owner-bound seal does not reproduce the vector and does
  not open).

Command (run through the lifecycle wrapper, phase `aad-probe`):
`./gradlew --console=plain :core:test --tests=app.msgr.core.profile.AadProbeTest` — the probe asserted on the matching name
and printed every candidate's output in its failure message (read from the test-result XML).

## 2. Decisions

- `ProfileFlags` is a separate object, not a fourth `ProfileField`: ProfileCipherTest iterates `ProfileField.entries`
  with the colon prefix and the name/about/avatar padding rules. The AES-GCM layout is shared through
  `ProfileCipher.sealWith/openWith` (factored out of the private seal/open; name/about/avatar bytes unchanged, pinned by the
  untouched ProfileCipherTest vectors).
- `publishFlags` re-sends the last published profile because PUT /v1/profile requires `nameCiphertext` and
  `aboutCiphertext`. With no published profile it sends the empty string for both and no avatarKey, so the dot reaches an
  account that never set a name instead of silently doing nothing (ContactTitle treats blank as none, so peers' titles do
  not change). `publish()` omits `flagsCiphertext`, so the relay keeps its value and name edits work against a relay older
  than MSGR-33.2. Both take one lock so a launch flags PUT cannot resend a stale name over a save in flight.
- The dot is flat `MsgrColors.warn` (the ticket's "theme's warn colour"), not the warn fade of MSGR-27.9's warn-filled
  surfaces: the ticket asks for a dot with a ring behind it, and the fade is for buttons.
- Placement: the FILL is flush with the tile's top-left corner and the 2dp ring overhangs it (`AbsoluteAlignment.TopLeft`,
  `absoluteOffset(-2dp)`), literally top-left in RTL. iOS (33.7) and desktop (33.8) may place the ring differently; the
  ticket does not say.
- "The one change in the shared avatar composable": `profile/AvatarImage.kt` is a JPEG codec and no shared person-avatar
  composable existed (about ten surfaces draw their own tile), so the one change is a new `PersonAvatarFrame` plus
  `LocalScreenshotWarnings`, and every person surface goes through the frame.
- Own avatar: on the primary the own aci is in the set while Block screenshots is off (the value it publishes); a linked
  device stores no flag for itself and shows none on its own avatar.
- Stored flag only from a key-holding fetch: a failed or 404 GET stores nothing (a download failure keeps the flag), a GET
  whose flag does not open clears it (a decrypt failure clears it, also under a wrong or rotated key).

## 3. Surface map (ticket's list → Android)

| Ticket surface | Android | Where |
|---|---|---|
| chat list rows | drawn | `ChatRow.BadgedAvatar` (`ScreenshotWarning.personAci(kind, peerAci)`) |
| conversation header | drawn | `ConversationScreen.AvatarTile` (`ConversationUiState.peerAci`, Direct only) |
| contact profile | drawn | `ContactProfileScreen.Identity` (`ContactProfileUiState.peerAci`) |
| group info's member list | drawn | `GroupInfoSections.MemberAvatar` (member aci, the self "You" row too) |
| group message sender avatars | Android draws none on bubbles; the group-sender surface is the @-mention picker | `GroupConversation.MentionPicker` tiles |
| new-message picker | the New-message sheet draws no avatar; New group is its picker | `CreateGroupScreen.CandidateRow` |
| add-members picker | drawn | `AddMembersSections.PersonRow` (the selected-person chips sit inside a semantics-cleared pill and get none) |
| calls list | the Calls tab draws no avatar | N/A |
| stories list | drawn for person rows, never a group story or My story | `StoriesAvatar.StoryAvatar` (`StoryRowUi.personAci`) |
| user's own profile in Settings | drawn | `ProfileScreen.Photo` (`ProfileUiState.ownAci`) |
| group avatars, Note to Self | never | `personAci` is null for Group and Self |

## 4. Commands run (from the worktree root, each through `test_lifecycle.py run … --resource device --`)

Iteration checks only; the lane's own gate phases (the eight phases of `.claude/gate-plan.json`, incl. the instrumented
phase's focused selection and its force-stop finalizer) are the lane's to run and are NOT claimed here.

- `./gradlew --console=plain :core:test '--tests=app.msgr.core.profile.*' '--tests=app.msgr.core.db.*'
  --tests=app.msgr.core.messaging.SettingsMessagingPrefsTest` — green (ProfileFlagsTest 8, ProfileFlagsSyncTest 9,
  ScreenshotFlagPublishTest 8, ProfileClientTest 8, MsgrMigrationsTest 26, ScreenshotWarningTest 2, the existing profile
  suites unchanged). Re-run green after the lint edits.
- `./gradlew --console=plain :app:testDebugUnitTest --tests=app.msgr.android.profile.ScreenshotFlagFollowTest
  --tests=app.msgr.android.ui.theme.ScreenshotWarningDotSizeTest --tests=app.msgr.android.db.ContactScreenshotFlagUpgradeTest
  --tests=app.msgr.android.notify.InAppSoundsFollowTest` — 11 tests, 0 failures.
- `./gradlew --console=plain --continue :core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck :app:lintDebug
  :app:compileDebugAndroidTestKotlin` — green after fixing the findings the first runs reported (line lengths, ktlint's
  function-signature/expression-body rules, one CyclomaticComplexMethod, one LongParameterList, a ComposableNaming).
  `:app:compileDebugUnitTestKotlin` and `:app:compileDebugAndroidTestKotlin` compile (allWarningsAsErrors).
- Instrumented, on the managed `mediumPhoneApi35` emulator, class-filtered for iteration (not the gate's focused wrapper):
  `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=<classes>` —
  ScreenshotWarningDotTest (10), ChatListScreenshotDotTest (2), ConversationScreenshotDotTest (2),
  ContactProfileScreenshotDotTest (1), ProfileScreenshotFlagFlowTest (2), ProfileDaoTest (incl. the two new cases),
  ProfilePictureFlowTest (6), AddMembersRouteTest (3), VerifiedBadgeTest (5): all green.
- A second emulator run (69 tests) over GroupInfoScreenshotDotTest and the classes nearest the changed surfaces —
  GroupInfoScreenTest, ContactProfileScreenTest, ContactProfileRouteTest, ChatListScreenTest, ConversationScreenTest,
  StoriesScreenTest, AddMembersScreenTest, ProfileScreenTest, NoteToSelfFlowTest — passed 68; the one red was
  GroupInfoScreenshotDotTest, twice over its own test bugs (first the member rows are in Group info's LazyColumn and need
  `performScrollToNode`; then the centre of the header's block is the timer subtitle's link, so the tap must be the
  avatar end, `tapHeaderAvatar()`, as ContactProfileRouteTest does). A third run of that class alone, after both
  fixes, is green. The same run's `./gradlew uiScheduleCheck` (35 stdlib tests, incl. the policy) is OK.

## 5. Mutant reds (each reverted; one core run with all five applied at once, attributed by test)

A new feature's tests do not compile against the pre-change tree, so the reds are recorded against deliberate mutants of
the production code, `./gradlew :core:test '--tests=app.msgr.core.profile.*'` → 92 tests, 15 failed, each for its own cause:

| Mutant | Went red |
|---|---|
| HKDF info with a colon (`msgr-profile-v1:flags`) | ProfileFlagsTest: the field key, the two vector strings, the vectors-open case |
| ProfileSync does not store a null flag (an absent or unreadable flag no longer clears a stale true) | ProfileFlagsSyncTest: absent, tampered, malformed base64, wrong key, download-vs-decrypt |
| ScreenshotFlagSync ignores the device id | ScreenshotFlagPublishTest: a linked device never writes the flag (follow() never returns → timeout) |
| `publishFlags` without the lock | ScreenshotFlagPublishTest: a name publish racing a flags publish ends with the old name on the relay |
| `screenshotsAllowed` not negated | ScreenshotFlagPublishTest: the launch, switch-on and retry cases (values swapped) |

(The same run also showed `with no published profile…` and `a failed PUT is logged and retried…` red, as they read the
flag's value.) The instrumented mutants of the plan (dot never drawn, TopEnd alignment, kind rule dropped, provider not
in MsgrNavHost, a route not passing the ACI) were NOT run: each would cost a ~9-minute managed-emulator cycle behind the
shared device queue. The instrumented tests are written to go red on them (the geometry assertions fix the corner and the
2dp ring; the Note to Self and group cases carry flagged ids on purpose; the flow test only passes under MsgrNavHost's
provider, so it pins the signal, and each per-surface route class writes the flag through the production ProfileDao).

## 6. Results

- AC1 (vector, tamper): ProfileFlagsTest green; also asserts `docs/content-schema.md` carries both strings and the key.
  The lane's `check` phase compiles it and `core-unit` runs it (the lane's check phase runs `-x test`).
- AC2 (setting → PUT): ScreenshotFlagPublishTest (core, real Settings + FakeProfileServer) and the app-JVM
  ScreenshotFlagFollowTest (the production `followMessagingSettings` binding) green; on the emulator
  ProfileScreenshotFlagFlowTest's second case drives Privacy's real switch and reads the relay-recorded PUT bodies: launch →
  true, switched on → false, off → true.
- AC3/AC4 (dot, surfaces): ScreenshotWarningDotTest (stateless, both themes, RTL, pixels, layout unchanged, negatives) and
  the per-surface route classes (chat list, conversation header, contact profile, Group info) green on the emulator.
- Signal: ProfileScreenshotFlagFlowTest's first case — a local relay serves the flag, the app's own ProfileRuntime fetches
  it with the shared key, and the chat list's dot appears for true, clears for false, for a tampered flag and for a dropped
  flag, and returns — green.
- Regressions touched by the new launch PUT: `AddMembersRouteTest.requests()` and `ProfilePictureFlowTest.publishFromApp`
  now filter the flag publish (it arrives asynchronously after the runtime builds); both green.

Not run here (the lane's to run, and not claimed): `./gradlew build check`'s Android-lint-release/APK tasks and the release
unit phase, `r8-store-proxies` (`ProfileStore` is still a proxied interface and `-keep interface app.msgr.** { <methods>; }`
covers the new method), `detekt-fixture`, the `coverage` floors, the instrumented phase's focused selection with its
force-stop finalizer (it ran green as a side effect of each emulator run above, `build/force-stop-relaunch.json`), and
the two-phone observation (pending in docs/manual-tests.md; MSGR-33.2-SERVER was unmerged).

## 7. Open points for the reviewers

- A relay without MSGR-33.2-SERVER answers 400 to a PUT that carries `flagsCiphertext` (additionalProperties: false): the
  launch flags publish fails, is logged (`profile_flags_publish_failed`) and retried on the next change or launch; name
  publishes are unaffected because they omit the key.
- The contract makes PUT /v1/profile require `nameCiphertext` and `aboutCiphertext`, so a flags publish re-sends this
  device's last published name/about (or empty strings with no published profile). A name changed elsewhere (a linked
  desktop, MSGR-33.8) is reverted by the phone's next flags PUT; making the two fields optional on PUT would close that
  and is the server owner's call.
- The migration number 0023 may collide with a parallel MSGR-33.x Android ticket; rebase and renumber as a NEW migration
  (never edit a shipped one) if so.
- A linked Android device shows no dot on its own avatar (it stores no flag for itself).
