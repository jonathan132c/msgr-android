# MSGR-2.14-ANDROID — implementation evidence

Ticket: Android shares and displays profile pictures. Pictures were reported as not reaching anyone.

## Signal before the diff

The reported symptom has three causes. Each one reproduces locally.

1. **The upload half works.** `ProfilePublisher` encrypts the avatar, then calls upload-url, then the blob PUT with the
   slot's `content-length`, then PUT /profile with `avatarKey`. That matches `contracts/msgr-2-8-android.yaml` and
   msgr-server's `src/profiles/routes.ts` (checked 2026-10-23). The server mints a fresh
   `avatars/<aci>/<22 base64url>` key on every upload-url, and GET /profile/{aci} serves `avatarUrl` as a signed GET.
   `ProfileSyncTest` already showed that B receives A's avatar bytes on a fetch. No wire shape changed, so this ticket
   adds no contract file. On Android the upload direction is now driven from the app itself, not inferred from :core:
   `ProfilePictureFlowTest.theAppsOwnPictureAndItsChangeReachTheRelayAndAnotherClient` publishes through the app's
   `ProfileRuntime.publish` (the call Settings → Profile's Save makes) over its real `MsgrHttp`/`MsgrBlobs` wiring
   and seeded credential. It asserts, against the recording `ProfileRelayRule`, the upload-url POST with the
   ciphertext's length, the object PUT (no Authorization, no Content-Type, matching Content-Length, no plaintext,
   opens to the picture under the app's profile key), then PUT /v1/profile with exactly nameCiphertext,
   aboutCiphertext and the uploaded avatarKey, and the app's own `EncryptedAvatarStore` copy. A second client then
   fetches the app's picture, and after the app changes it, the new one under a new object key. The picker step of
   Save is the system photo picker and is not driven; `AvatarImage.prepare` feeds the same `AvatarChange.Set`.
2. **B never fetched again.** Before this ticket, B fetched a profile only when the shared key CHANGED
   (`ProfileRuntime.onProfileKey`). A shares its key once. So a picture A set or changed after that never reached B.
   The same holds for a profile A published after the key arrived: that fetch answered 404 and was never repeated.
3. **Nothing on B drew a picture.** The chat-list row and the conversation header drew initials only.

## What changed

- `:core`
  - `ContactProfile.fetchedAt`: `contacts.fetched_at`, a column since migration 0008.
  - Review round: migration 0014 adds `contacts.avatar_id` (the avatar URL without its per-GET signature) and
    `contacts.avatar_at` (when the file was replaced), carried as `StoredAvatar`. A due refetch whose avatar has the
    same id, with the file still cached (`AvatarCache.contains`), skips the blob GET and the rewrite and keeps
    `avatar_at`, which `ProfileDao.avatarVersions` serves as the decoded cache's version (`fetched_at` on older rows).
    Pre-fix red: `ProfilePictureSyncTest`'s "a due refetch of an unchanged picture neither downloads nor rewrites it"
    saw two object-store GETs (`X-Signature=0`, `X-Signature=1`) for the same object.
  - `ProfileRefresh.isDue`: a profile is due when it has a key AND it was never opened, OR it was fetched
    `REFRESH_AFTER_MS` (1 h) or more ago, OR its fetch is dated after "now".
- `:app`
  - `ProfileDao` reads `fetched_at`. `avatarVersions` gives (aci → fetchedAt) for each contact with an avatar file.
  - `ProfileRuntime.refreshIfStale(aci)` runs on each conversation open (`PeerAvatar.rememberPeerAvatar`, on IO). It
    goes through the existing `FetchCoalescer` and retry rules.
  - `ContactAvatars` is the decoded-picture cache, keyed by (aci, fetchedAt). `EncryptedAvatarStore` keeps one file per
    account under a constant name, so a key on the account alone would serve the old bitmap after a refetch. That is
    the MSGR-11.43 lesson.
  - `AvatarBitmaps` holds the process-wide cache plus decrypt+decode on IO.
  - The chat-list row (`ChatRow.Avatar`) and the header (`ConversationScreen.AvatarTile`) draw the picture inside the
    existing tile. They fall back to initials when there is no picture, no shared key, or an unreadable file. New
    tags: `ChatListTags.avatarPhoto/avatarInitials`, `ConversationTags.HEADER_AVATAR_PHOTO/HEADER_AVATAR_INITIALS`.

Product choice, stated for review: the refresh trigger is "conversation open" with a 1-hour window. It is not run on
every foreground for every contact. Foreground sweeps were left out to bound requests to the relay.

## Pre-fix reds (run 2026-10-23, JDK 17, macOS host)

- `./gradlew :core:test --tests app.msgr.core.profile.ProfilePictureSyncTest` with the refresh trigger disabled
  (`isDue` forced false, which is the pre-ticket trigger set): **5 of 6 failed**.
  - A's changed picture reaches B: failed.
  - A picture published after the key: failed.
  - Removal: failed.
  - Download failure: failed.
  - Decrypt failure: failed.
  - Only the inside-the-window "no refetch" case passed, as it should.
- `./gradlew :app:testDebugUnitTest --tests app.msgr.android.profile.ContactAvatarsTest` with an account-only cache key
  (`peek` ignoring the version): **2 of 5 failed**.
  - "a newer fetchedAt drops the old bitmap…": failed.
  - "a late decode of an older version never replaces the newer one": failed.

## Post-fix results

- `./gradlew :core:test --tests app.msgr.core.profile.ProfileRefreshTest --tests
  app.msgr.core.profile.ProfilePictureSyncTest --tests app.msgr.core.profile.ProfileSyncTest`: BUILD SUCCESSFUL.
- `./gradlew :app:testDebugUnitTest --tests app.msgr.android.profile.ContactAvatarsTest`: BUILD SUCCESSFUL.
- `./gradlew :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :core:compileTestKotlin`: BUILD
  SUCCESSFUL.
- `./gradlew :core:check :app:check :app:compileDebugAndroidTestKotlin`: BUILD SUCCESSFUL. This covers detekt,
  ktlint, every :core and :app unit test, and Android lint with warnings as errors. The first run caught one detekt
  ReturnCount and one ktlint wrap; both were fixed before this run.
- `ProfileDaoTest` gains `fetchedAtRoundTripsAndAvatarVersionsListOnlyContactsWithAnAvatar` (instrumented).
- Instrumented, not yet run in the implement phase because no device slot was free:
  - `ProfilePictureFlowTest` covers AC1/AC2 (both directions: the app receiving and the app publishing) and the
    route-level AC3 cases.
  - `ProfileAvatarScreenTest` covers the screens and AC3.
  - Command, through the canonical runner:
    `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ProfilePictureFlowTest,app.msgr.android.ProfileAvatarScreenTest`

## Residual

`ProfileRelayRule` serves MSGR-2.2-SERVER's shapes, and they are re-read against msgr-server's current routes. The
honest last proof is a live canary: two real devices against the real relay. That procedure is in
docs/manual-tests.md.
