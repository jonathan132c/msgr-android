# MSGR-11.184-ANDROID — seven MSGR-23.11-ANDROID review nits

Fast follow of MSGR-23.11-ANDROID (the story viewer). Six nits are fixed in the diff. Nit 1 is declined, with the
reason written as a comment at the site the nit names. Nothing else changes behavior. All runs used the kit wrapper
(`test_lifecycle.py run … --resource device|build`) on the Medium Phone API 35 Gradle-managed device.

## Pre-fix reds

Before any production edit, the new tests ran against the unmodified code in one invocation:

`./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.StoryViewerThemeTest,app.msgr.android.StoryViewerMediaTest#aDownloadInFlightIsDescribedAsLoadingAndItsFailureAsFailed,app.msgr.android.StoryViewerLayoutTest#loadingMediaDrawsAnIndicatorAtTheStageCentre`

All four FAILED (BUILD FAILED in 7m 24s):

- `StoryViewerThemeTest.viewerContentSeesTheAppsMsgrColorScheme` — `viewer primary Color(0.8156863, 0.7372549, 1.0, …)
  expected:<-3608215> but was:<-3097345>`. The stock `darkColorScheme()` purple primary replaced MsgrColors.accent.
- `StoryViewerThemeTest.headerAvatarDrawsTheStoriesTabTintForAPersonAndAGroup` — `header tile for tenants-union drew
  Color(0.16862746, 0.22745098, 0.10980392, …), the tab draws Color(0.22745098, 0.16470589, 0.10980392, …)`. The
  header drew the fixed 0xFF2B3A1C, while the tab draws the group's orange tile.
- `StoryViewerMediaTest.aDownloadInFlightIsDescribedAsLoadingAndItsFailureAsFailed` — `Failed: assertExists.` on
  "Loading story, Garden". While the download was held in flight, the stage still read "Photo, Garden".
- `StoryViewerLayoutTest.loadingMediaDrawsAnIndicatorAtTheStageCentre` — `stage centre is blank while loading (0
  non-black pixels)`.

## Nit 1 — a backward Media3 reopen decrypts from byte 0 (StoryVideoDataSource.kt) — DECLINED

The decline is a comment at `StoryPlaintextCursor.take`, at `val fresh = reuse == null || at > position`. Finding:
`javap androidx.security.crypto.EncryptedFile` (security-crypto 1.1.0, the pinned catalog version) shows the public
surface is only `openFileOutput()` and `openFileInput()`. The `FileInputStream` it returns is a forward-only
decrypting stream. The Tink `StreamingAead` is a package-private field, so the API offers no seekable channel. Every
alternative breaks a stronger invariant:

- A plaintext temp file breaks "nothing message-related on disk in plaintext".
- Buffering the whole video breaks the fixed-memory bound.
- Seeking Tink's segments by hand breaks "no hand-rolled crypto".

A second parked stream does not help either. Media3 reads header, then moov, then mdat, and reaching the moov
consumes the stream that sat before the mdat. No behavior changes, so there is no red. Regression pins:
StoryPlaintextCursorTest (JVM) and StoryVideoPlaybackTest are unchanged and green.

## Nit 2 — the progress Canvas built a List<Rect> every frame in release (StoryViewerScreen.kt) — FIXED

`ViewerProgress` now draws in a plain `for` loop and hoists the corner radius and bar size out of it. It builds the
rect list only when `StoryViewerProbe.wantsBars` (`BuildConfig.DEBUG && onBars != null`, StoryViewerTags.kt) is true.
Release builds, and debug runs with no listener, allocate no list. The drawing calls (colors, offsets, sizes and
corner) are the same as before. There is no runnable red for an allocation count. StoryViewerLayoutTest's measured bar
rects (count, 3 dp height, 4 dp gap, 12 dp margins) are the regression pin and must stay green.

## Nit 3 — a photo read held two full-size copies (StoryPhotoBytes.kt) — FIXED

`read` now reads straight into an array presized to `expected` (clamped to the cap). If the input ends exactly at
`expected`, that same array is returned and no copy is made. If the input is shorter, the array is trimmed to its
length. If it is longer, the array grows (doubling, at least 64 KiB more, never past the cap). Input past the cap still
returns null, and reading stops there. `OutOfMemoryError` still returns null. The copy count has no runnable red. The
contract boundaries are pinned by new StoryPhotoBytesTest cases: exact, shorter, longer within the cap, no expected
size, empty, expected at the cap plus one byte refused without reading on, expected above the cap clamped, and
7-byte short reads. The existing cases stay unchanged.

## Nit 4 — the stock darkColorScheme dropped MsgrColorScheme (StoryViewerScreen.kt) — FIXED

`StoryViewerScreen` no longer wraps itself in `MaterialTheme(colorScheme = darkColorScheme())`. The link dialog, the
More menu and any other Material component inside the viewer now inherit the app's MsgrTheme (dark only; MainActivity
wraps everything in it). The stage, header and reply bar still draw StoryViewerDimens' explicit always-dark values. The
StoryViewerDimens KDoc no longer says the viewer bypasses the app theme. StoryViewerLayoutTest's "dark in both themes"
cases pass under light and dark outer schemes, because the chrome never read the scheme.

## Nit 5 — duplicated avatar tokens and the per-owner palette ignored (StoryViewerDimens.kt) — FIXED

`StoryViewerDimens.avatarBackground` and `avatarInk` are deleted; they were literal copies of MsgrColors.avatarTile and
MsgrColors.accent. The Stories tab's palette is now the internal `storyAvatarPalette(owner)` in StoriesRoute.kt, and
it gives the same pairs as before. StoryViewerControls calls it with `ui.selection.row.owner`, so the header avatar
draws the same tint and ink as the owner's tab row. No `:core` type changed. MsgrColorsTest's avatarTile pin is
unchanged.

## Nit 6 — a blank stage while photo/video downloads (StoryViewerContent.kt) — FIXED

The content `when` has a `StoryViewerMedia.Loading` branch: an indeterminate `CircularProgressIndicator`, 32 dp with a
3 dp stroke, a white 95 % arc and a white 30 % track (new StoryViewerDimens values). The stage description during
loading is the new `story_viewer_loading` ("Loading story", plus the caption) instead of "Photo"/"Video". No new test
tag was added, because the stage's `clearAndSetSemantics` hides inner tags. The route test therefore tells loading
from failure by the stage description. While the download is held in flight it reads "Loading story, Garden", with
no "Photo"/failure description. After the held request returns a 404 it reads "Couldn't load this story, Garden", and
the loading description is gone. The stateless layout test proves the indicator is drawn by checking for non-black
pixels at the stage centre. No existing assertion pinned "Photo" during the loading window. StoryViewerMediaTest,
StoryViewerLayoutTest and StoryVideoPlaybackTest assert "Photo, Garden"/"Video, Tone" only after decode/ready, and are
unchanged.

## Nit 7 — the scrim alpha was hardcoded in the stories UI file (StoryViewerScreen.kt) — FIXED

The private `SCRIM_ALPHA = 0.55f` is deleted. The header gradient uses `StoryViewerDimens.scrim`
(`Color.Black.copy(alpha = 0.55f)`), which is the same value. This only moves a value, so no red is possible. The
diff and the compile/lint gate prove it.

## Post-fix results

- JVM, lint (`--resource build`): `./gradlew --continue :app:testDebugUnitTest --tests …StoryPhotoBytesTest --tests
  …StoryPlaintextCursorTest --tests …MsgrColorsTest --tests …StoryLinkHostTest :app:detekt :app:ktlintCheck
  :app:lintDebug :app:compileDebugAndroidTestKotlin` — BUILD SUCCESSFUL.
- Instrumented (`--resource device`): `./gradlew mediumPhoneApi35DebugAndroidTest
  -Pandroid.testInstrumentationRunnerArguments.class=` StoryViewerThemeTest, StoryViewerMediaTest,
  StoryViewerLayoutTest, StoryViewerAccessibilityTest, StoryVideoPlaybackTest, StoryViewerPlaybackTest,
  StoryViewerNavigationTest, StoriesScreenTest — "Finished 29 tests on mediumPhoneApi35", BUILD SUCCESSFUL in 5m 52s.
  All four pre-fix reds above are now green.

The full lane gate (check, r8-store-proxies, detekt-fixture, instrumented) is run by the workflow's Gate phase.
