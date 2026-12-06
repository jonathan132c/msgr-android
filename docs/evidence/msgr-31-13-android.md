# MSGR-31.13-ANDROID — msgr QR code detection in the camera: evidence

What was built, the decisions that were not obvious, the commands run in the ticket worktree and their results. Every
build and test ran through the lane's build-queue wrapper (`test_lifecycle.py run … --resource build`) with the
worktree as cwd, on this macOS host (JDK 17-23, the repo's Gradle wrapper).

## Decisions

- **The "join lookup" is POST /groups/join/{linkId}.** msgr-server (src/groups/routes.ts) has no non-joining invite
  lookup or preview route, and a group's name lives only in its end-to-end-encrypted state, so nothing can name a group
  before joining it. Like iOS (MSGR-31.12-IOS, `GroupInvitePreviewModel`), the preview offers Join, and the join POST is
  the lookup whose 410 is now the typed `GroupFailure.InviteExpired` (never `Rejected(410)`); `GroupInvitePreview` makes
  Expired terminal (no Join). The server answers an unknown or reset link **404** today (`NotFound`; msgr-server
  src/groups/routes.ts "no such invite link"), not 410, so since review round 2 the preview reads that 404 as Expired too
  ("This invite is no longer valid", no Join; GroupInviteExpiredTest's 404 case, red against the round-2 code, which
  showed "Couldn't join the group" and offered Join again).
- **AC1 and AC4 as amended.** Review round 2 found "Join <group>" unreachable in production and expiry unknowable
  before the Join tap; the ticket's criteria were amended to match what the relay allows: AC1's group chip reads
  "Join group" (an invite QR carries only a link id; the name is end-to-end encrypted until you join), and AC4 is "when
  Join is tapped … the preview says the invite is no longer valid and offers no Join", proven by a stubbed 404 from the
  join POST. Review round 3 aligned the proofs: CameraQrLookupsRule no longer stubs the group-name seam, so
  CameraQrChipTest asserts the shipped "Join group" chip and the generic "Group invite" preview title; app JVM
  CameraQrTest pins that production names no group; the expired copy reads "This invite is no longer valid".
- **Chip names are local.** "Add <name>" reads this device's contacts by username (no request; the profile name when
  known, else the username itself); a group invite has no name source, so it reads "Join group". The instrumented AC1
  test answers the username's naming seam ("Mara Okafor") through `CameraQrLookups`, the same replaceable-seam pattern
  as `CameraSessions.factory`. A request is made only after a tap on a msgr code's chip.
- **Review round 1.** The QR sheets draw the theme background behind the status bar, so while one shows the status
  bar follows the theme (`ThemeStatusBarIcons`) instead of the camera's forced light icons; instrumented
  CameraQrSheetStatusBarTest reads the window's flag under `CameraStatusBarIcons` (dark icons over a light-theme
  sheet, light in dark, the camera's light icons back when it closes) and is red with the call removed. A username tap opens only
  the account the chip named: when a local contact holds the username and the relay resolves it to another account,
  nothing is opened or remapped ("could not be found"; `usernameOpens`). The chip reads "Looking up <name>…" while the
  relay runs. The safety-number scan computes one chat's number at a time and stops at the first match
  (`SafetyNumberMatch.firstOf`). Frames are decoded at most every 100 ms, and not for 500 ms after one found a code
  (`QrAnalysisPace`), so the shared Default worker is no longer busy for the whole camera session.
- **One decoder.** LinkScanSession's ZXing decode moved into `ui/camera/QrFrameDecoder`, which the link-a-device
  scanner and the camera's `CameraQrAnalysis` share; the fake camera's fixture frames are decoded by that same class.
- **One confirm step.** :core `LinkConfirmation` holds the scanned target and sends nothing until `confirm`; MSGR-7.2's
  confirm page became the shared `LinkDeviceConfirm` composable over it, used by LinkDeviceRoute and by the camera.
- **AC3's "failing network interceptor".** MsgrHttp allows no interceptor (CLAUDE.md), and the app makes background
  relay requests at launch, so "zero relay requests" would be false for reasons unrelated to the QR code. The test
  instead replaces every network-capable seam of the QR path with one that fails and records its call (none is called),
  and checks no relay request carries the URL. Intent monitoring is a blocking `Instrumentation.ActivityMonitor` that
  matches every activity start (espresso-intents is not a dependency; no dependency was added).
- **Safety number.** The camera has no conversation, so the code is compared with every direct chat's safety number
  (`SafetyNumberMatch.firstOf` over `MessagingRuntime.safetyNumber`); the result is shown, never written as verified.
- **Design.** design/msgr/Camera.dc.html was read: it draws no QR chip or camera-origin sheet. The chip follows the
  ticket's written values (the `.chip` fill, 15dp radius, 44dp, white 13sp/600, centred above the zoom pills, whose
  chip is 44dp tall with its bottom at 204dp per CameraDimens); the 8dp gap above the pills and 14dp side padding are
  not specified and reuse the top row's gap and the Flash chip's end padding. All new values are in CameraDimens' QR
  block. The link sheet is MSGR-7.2's confirm screen; the group preview and safety result use its settings layout and
  tokens.

## Commands and results

| Check | Command (through the wrapper) | Result |
| --- | --- | --- |
| New :core tests | `./gradlew :core:test --tests` QrClassificationTest, UsernameLinksTest, SafetyNumberMatchTest, GroupInviteExpiredTest, GroupLinkJoinTest, CameraLinkConfirmGateTest, DeviceLinkFlowTest, SafetyNumbersTest | pass (new: 6 + 2 + 4 + 3 + 2 cases) |
| AC4 mutant | the 410 branch disabled, `--tests GroupInviteExpiredTest` | **red**: 3 run, 2 failed; restored, green |
| App JVM | `./gradlew :app:testDebugUnitTest --tests app.msgr.android.ui.camera.CameraQrTest` | pass (7 cases) |
| Compile | `:app:compileDebugKotlin`, `:app:compileDebugAndroidTestKotlin`, `:app:compileDebugUnitTestKotlin` | pass |
| Lint | `:core:detekt :app:detekt :core:ktlintCheck :app:ktlintCheck`, `:app:lintDebug` | pass |
| Review round 3 | `:core:test --tests GroupInviteExpiredTest`, `:app:testDebugUnitTest --tests …CameraQrTest`, `:app:compileDebugAndroidTestKotlin`, `:app:ktlintCheck` | pass (instrumented CameraQrChipTest left to the lane gate) |

Not run in the implementation step: the instrumented suites (CameraQrChipTest, CameraQrNonMsgrTest,
CameraQrShutterTest and the LinkDevice* suites the shared confirm step touches) and the full gate; both are the lane's
gate phases (`instrumented` via `scripts/ci/ui-tests.py --mode focused`). The real-device scans are pending in
docs/manual-tests.md.
