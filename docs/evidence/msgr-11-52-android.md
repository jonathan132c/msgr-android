# MSGR-11.52-ANDROID — implementation evidence

Ticket: two review nits left from MSGR-2.14-ANDROID (profile pictures). Acceptance: each nit is addressed in the diff
or declined with a reason, the gate passes, and nothing beyond the nits changes. Both nits are addressed; nothing is
declined.

## The nits and what changed

| # | Nit | Change |
| --- | --- | --- |
| 1 | `ContactAvatars` was bounded by count only (`DEFAULT_CAPACITY = 64`), so 64 full-size 512 px ARGB tiles could hold ~64 MiB | The LRU is bounded by count AND bytes. The constructor takes `maxBytes` (default `DEFAULT_MAX_BYTES` = 16 MiB = 16 full-size 1-MiB tiles) and a required `sizeOf` — no silent default, so the budget cannot be dormant. `totalBytes` is tracked on store, version replacement, eviction and `evictAll`. The trim loop evicts the eldest while over either bound but never below one entry, so one oversized picture is still served. `AvatarBitmaps.cache` sizes an `ImageBitmap` as width x height x 4. Keying rules are unchanged: exact-version `peek`, newer version wins, a late older decode never replaces, null never cached. `AvatarImage.MAX_EDGE` and `prepare()` (the upload path) are untouched |
| 2 | `rememberPeerAvatar` started at `initialValue = null`, so the conversation header showed initials for a frame even when the chat list had just decoded the picture | New read-only `ContactAvatars.peekLatest(aci)` (the cached bitmap whatever its version; the cache holds one version per account). `rememberPeerAvatar` seeds `produceState` with it, like `rememberContactAvatar` seeds from `peek`. The versions flow then reconciles to the current version, or to none. The `refreshIfStale` `LaunchedEffect` is untouched |

Behavioral edges that are part of nit 2, not beyond it: with no runtime yet, the header now shows a cached picture
where it used to show initials (the KDoc's "before the runtime is up" clause is updated); a peer whose picture was just
removed shows the cached picture for the first frame until the versions flow emits null — the mirror of the old
initials flash.

Files: `app/.../profile/ContactAvatars.kt`, `app/.../profile/AvatarBitmaps.kt`, `app/.../ui/conversation/PeerAvatar.kt`,
`app/src/test/.../profile/ContactAvatarsTest.kt`, `app/src/androidTest/.../PeerAvatarSeedTest.kt` (new), `CLAUDE.md`.

## Tests

| Test | Layer | Pins |
| --- | --- | --- |
| `ContactAvatarsTest.the byte budget evicts the least recently used account` | :app JVM | budget of two 10-byte tiles; a third evicts the least recently used (b), a and c stay |
| `ContactAvatarsTest.a replaced version's bytes are released` | :app JVM | a v1 then v2 then b fits the two-tile budget; without releasing v1's bytes, a would be evicted |
| `ContactAvatarsTest.one avatar larger than the whole budget is still served and cached alone` | :app JVM | the never-below-one-entry rule |
| `ContactAvatarsTest.the count capacity still bounds small entries under a large byte budget` | :app JVM | the count bound still applies |
| `ContactAvatarsTest.peekLatest returns the cached bitmap whatever its version` | :app JVM | empty → null, any version served, no decode |
| `PeerAvatarSeedTest.theHeaderStartsFromAnAlreadyDecodedPicture` | instrumented | cache seeded through the existing `cache.get`; `rememberPeerAvatar(runtime = null, …)` — whose versions flow can never emit — returns that bitmap at its first composition |
| `PeerAvatarSeedTest.aPeerWithNothingCachedStillStartsAtInitials` | instrumented | empty cache → null at first composition (unchanged) |

The five existing `ContactAvatarsTest` cases changed only in their constructor call (the required `sizeOf`); their
assertions are byte-identical.

## Commands and results

Every command went through
`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode read --phase <phase> --timeout <s> --resource <build|device> -- <command>`.
Device runs used the Gradle managed device `mediumPhoneApi35`.

### Nit 2, instrumented

1. Phase `nit2-prefix-red` (`--resource device`), the new test in place and production code at base:
   `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.PeerAvatarSeedTest`.
   Result: 2 tests, 1 failed, `BUILD FAILED`, exit 1:
   `theHeaderStartsFromAnAlreadyDecodedPicture FAILED — java.lang.AssertionError: avatar at the first composition: null expected same:<androidx.compose.ui.graphics.AndroidImageBitmap@c8bba64> was not:<null>`.
   `aPeerWithNothingCachedStillStartsAtInitials` passed.
2. Phase `nit2-postfix` (`--resource device`), after the fix, with the MSGR-2.14 picture tests as regressions:
   `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.PeerAvatarSeedTest,app.msgr.android.ProfilePictureFlowTest,app.msgr.android.ProfileAvatarScreenTest`.
   Result: 11 tests, 0 failed, `BUILD SUCCESSFUL`, lifecycle exit 0 (both seed tests, ProfilePictureFlowTest's header
   and chat-list photo flows, ProfileAvatarScreenTest's stateless screens).

### Nit 1, JVM

The byte-budget tests need the new constructor parameters, so against the base code they cannot compile: nit 1's
pre-fix signal is a compile failure by construction, not an assertion red, and it was not separately executed. The
`a replaced version's bytes are released` case is the one that tells a correct budget from a leaky one.

1. Phase `nit1-postfix` (`--resource build`): `./gradlew :app:testDebugUnitTest --tests app.msgr.android.profile.ContactAvatarsTest`.
   Result: `BUILD SUCCESSFUL`, exit 0; `TEST-app.msgr.android.profile.ContactAvatarsTest.xml` reports 10 tests,
   0 failures, 0 errors (the five existing cases and the five new ones).

### Compile and static checks

- Phase `style-11-52` (`--resource device`):
  `./gradlew :app:ktlintCheck :app:detekt :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin`.
  Result: `BUILD SUCCESSFUL`, exit 0, with `allWarningsAsErrors` on (only :app changed; :core is untouched).

The full gate, `./gradlew build check`, is the lane's Gate step and was not run here.

## Repair round 1 (PR review)

| Item | Cause | Change |
| --- | --- | --- |
| [important] the header's cache seed was never used in production | `produceState(initialValue = seed, runtime, peerAci)` stores `initialValue` once; ConversationRoute's `peerAci` comes from `collectAsState(initial = null)`, so the first composition remembered null and the later non-null seed was ignored | `rememberPeerAvatar` holds the picture in `remember(peerAci) { mutableStateOf(peekLatest) }`, so a peer that arrives later is seeded from the cache; the versions-flow collector is a `LaunchedEffect(runtime, peerAci)` writing that state |
| [nit] a 16 MiB budget of 512 px tiles holds only 16 accounts | `AvatarImage.decode` decoded contacts' avatars at `MAX_EDGE` (1 MiB a tile) | new `AvatarImage.DISPLAY_EDGE = MAX_EDGE / 2` (256 px, above a 48dp tile's 192 px at xxxhdpi) for display decodes; 64 x 256 KiB = the 16 MiB budget. `MAX_EDGE` and `prepare()` (upload) unchanged |

Tests: `PeerAvatarSeedTest.theSeedFollowsAPeerThatArrivesAfterTheFirstComposition` (peer null at the first
composition, then set — the production shape) and `ContactAvatarsTest.a full capacity of display-size tiles fits the
default byte budget`.

Pre-fix reds (phase `repair1-prefix-red`, `--resource device`; phase `repair1-nit-prefix-red`, `--resource build`):

- `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.PeerAvatarSeedTest`:
  3 tests, 1 failed, `BUILD FAILED`, exit 1 — `java.lang.AssertionError: avatar at the first composition with the
  peer: [(null, null), (2a1f6c0e-…, null)] expected same:<AndroidImageBitmap@3c5b89d> was not:<null>`.
- `./gradlew :app:testDebugUnitTest --tests app.msgr.android.profile.ContactAvatarsTest` with the new case decoding at
  the pre-fix edge (`AvatarImage.MAX_EDGE`): 11 tests, 1 failed, `BUILD FAILED`, exit 1 — `accounts kept of 64 at a
  512 px edge ==> expected: <64> but was: <16>`.

Post-fix:

- Phase `repair1-postfix-device` (`--resource device`): `./gradlew mediumPhoneApi35DebugAndroidTest
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.PeerAvatarSeedTest,app.msgr.android.ProfilePictureFlowTest,app.msgr.android.ProfileAvatarScreenTest`:
  12 tests, 0 failed, `BUILD SUCCESSFUL`, exit 0.
- Phase `repair1-postfix-jvm` (`--resource build`): `./gradlew :app:compileDebugUnitTestKotlin
  :app:compileDebugAndroidTestKotlin :app:testDebugUnitTest --tests app.msgr.android.profile.ContactAvatarsTest`:
  `BUILD SUCCESSFUL`, exit 0 (11 ContactAvatarsTest cases).

ktlint and detekt were not run in this round; they are part of the lane's full gate.

## Repair round 2 (gate)

Round 1's gate failed on detekt, not on the logic. Phase `repair2-style` (`--resource device`):
`./gradlew :app:ktlintCheck :app:detekt :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin --continue`
→ `BUILD FAILED`, exit 1 — `ContactAvatarsTest.kt:153:1: Line detected, which is longer than the defined maximum line
length in the code style. [MaxLineLength]` (the round-1 assertion, 123 characters). The assertion's arguments now sit
one per line with a trailing comma; its message and values are unchanged.
