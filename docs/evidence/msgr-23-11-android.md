# MSGR-23.11-ANDROID — Story viewer: evidence

The full-screen story viewer per design/msgr/StoryViewer.dc.html (the "Story viewer" artboard), route
`stories/view/{rowId}` opened from a Stories-tab row. Host: macOS, JDK 17-23, Gradle 8.11.1 (`--offline`).

## Decisions

- **Order cut at open.** The viewer walks the Stories tab's order (StoryFormat: New, then Viewed, newest first) as it
  stood when it opened, so a row that moves to Viewed while it plays does not reorder the walk. Each row's live stories
  play oldest first ("1 of n" is the oldest); a row opens at its first unviewed story, else its first.
- **Time is frame time.** A `withFrameMillis` loop adds frame time to the current story only while it plays — not
  while the Pause button is on, a press is held, the menu or the link dialog is open, its media is loading, or the
  animator duration scale is 0. The two stops are separate state (`pausedByButton`, `held`) from the timer's advance;
  expiry is a third, separate path (`recut` against the route's clock), so an expired story is SKIPPED, never closed by
  the timer. While not playing the route re-reads its clock every 250 ms, so expiry still applies.
- **Viewed is local only.** `StoryViewerSession` marks every newly shown story through one callback; the route binds it
  to `StoryDao.markViewedAsync` on a process scope. The viewer has no transport parameter at all; its only network seam
  is the media fetcher, which a text story never reaches.
- **Media.** A photo/video story goes through MSGR-5.4's :core `AttachmentDownloader` (digest BEFORE decrypt) via
  `StoryMediaFetcher`, over a synthetic one-attachment row `story-<aci>_<timestamp>` whose state stays in memory (a story
  has no attachments row). The sink is an EncryptedFile (device MasterKey, EncryptedAttachmentStore's scheme) at
  `StoryFiles.fileFor`'s path, so StoryExpiry and the Stories switch delete it and no plaintext touches disk. A download
  failure and a decrypt failure stay distinct (`StoryMediaOutcome.DownloadFailed` / `DecryptFailed`, told apart by
  whether the object GET answered 2xx) though both render "Couldn't load this story" and move on after 5 s. A video plays
  through Media3 ExoPlayer from the decrypted bytes in memory (`ByteArrayDataSource`), sound on, its bar filling over
  the player's reported duration.
- **Accessibility.** One stage node carries the description (the story text, or "Photo"/"Video" plus the caption) and
  the "Previous story"/"Next story" custom actions; the drawn text, caption and bars are `hideFromAccessibility`, so
  TalkBack reads the story once and never focuses a bar.
- **Always dark, full bleed.** The route is in the shell's full-screen set (no tab bar) and edge to edge like the call
  (no Scaffold insets); every value is in `ui/theme/StoryViewerDimens.kt`, quoting the artboard's inline styles.
- **Reply bar band.** The artboard's 96 dp band below the stage is left empty and inert: the reply/react actions and
  their storyContext / story-reaction vectors belong to the reply/react ticket.
- **Dependency.** androidx.media3 `media3-exoplayer` 1.5.1 (Apache-2.0, Google Maven; merges no permission or
  component), in gradle/libs.versions.toml and app/build.gradle.kts with its reason.
- **AC1 reading.** AC1's "a tap on the left third shows 1 of 3" is checked from the opened state (2 of 3 → 1 of 3); a
  left tap after "3 of 3" goes back to "2 of 3", the previous-story rule. The 5000 ms advance is asserted as still "2 of
  3" at 4,900 ms and "3 of 3" one frame past 5,000 ms (the frame that starts the timer counts from itself).
- **Contract.** No wire or stored format changes (no migration; `stories.viewed` shipped in 0018). The local viewed
  state is declared in contracts/msgr-23-11-android.yaml with its producer (StoryDao.markViewed via the viewer) and
  consumers (StoryFormat.sections, the viewer's start rule).

## Pre-change reds

- **StoriesScreenTest row pin (flipped on purpose).** At the fork point (d9f78cdb) MSGR-23.2 pinned every row as NOT
  clickable ("rows open nothing until the viewer registers its route"). This ticket registers the route, so that pin is
  inverted: each row now exposes a click action and a tap reports its key. This is the ticket's intent, not a weakened
  test. Every other new test is structurally red at the fork point (no viewer, route or rules exist there).
- **AC3 mutant.** With `StoryViewerSession` not calling `markViewed` (mutant, then reverted),
  `./gradlew --offline -q :app:testDebugUnitTest --tests app.msgr.android.ui.stories.StoryViewerViewedTest` →
  "2 tests completed, 2 failed" (BUILD FAILED). Restored: 2/2 green.

## Post-change results (this implementer's runs)

- `./gradlew --offline :app:compileDebugKotlin` — green.
- `./gradlew --offline :app:compileDebugAndroidTestKotlin :app:testDebugUnitTest --tests …StoryViewerRulesTest --tests
  …StoryViewerViewedTest --tests …StoryViewerMediaTest` — green: StoryViewerRulesTest 12/12, StoryViewerMediaTest 3/3
  (flipped ciphertext byte → DecryptFailed with the sink never opened and the temp file gone; blob 404 →
  DownloadFailed), StoryViewerViewedTest 2/2 (zero relay requests).
- Instrumented (`mediumPhoneApi35DebugAndroidTest`): StoryViewerScreenTest (AC1, AC4, AC7, AC9 route half),
  StoryViewerFlowTest (AC2, AC9, AC10 over MainActivity), StoryViewerExpiryTest (AC6), StoryViewerMediaFailureTest (AC5
  on device: middle ciphertext byte flipped, no file under filesDir/stories holds the plaintext), StoriesScreenTest —
  compiled here; their device runs and the full gate `./gradlew build check` are the lane's gate receipts, not claimed
  by this document.

## Pending on a real phone

Video with sound, gesture feel, TalkBack and the artboard comparison: docs/manual-tests.md, "MSGR-23.11-ANDROID".
