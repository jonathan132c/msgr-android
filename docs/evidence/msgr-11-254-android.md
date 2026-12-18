# MSGR-11.254-ANDROID — implementation evidence

Fast follow: the two review nits from MSGR-31.7-ANDROID, both addressed (not declined).

## Nits, cause and decision

1. **HD default read on the main thread** (`MediaConfigSync.hdDefault`). `MsgrSettingsStore.load` hops to IO only to open
   the file the first time; once the instance exists it returns on the caller's thread, and `mediaHdDefault()`
   (`contains` + `getBoolean`: an EncryptedSharedPreferences AES-SIV key encryption plus a value decryption) always ran
   back on the caller. `SeedHdDefault`'s `LaunchedEffect` runs on the composition's Main dispatcher, so the read was on
   Main on every path, while the KDoc of `CameraSendState.seedHd` and this ticket's parent evidence
   (`msgr-31-7-android.md`) said "off the main thread". Addressed: the read is now `withContext(io)`.
2. **The HD and View once toggles duplicate one composable.** `CameraHdToggle` copied `CameraViewOnceToggle` almost line
   for line (the ticket's `:195` does not exist, the file has 92 lines; the whole-composable duplication it describes
   is what was read). Addressed: both draw through one `CameraPillToggle`.

## Change

- `app/.../messaging/MediaConfigSync.kt`: `hdDefault(context)` delegates to an `internal` seam
  `hdDefault(io = Dispatchers.IO, store)` whose body is `withContext(io) { HdDefaults.resolve(fetched = null, cached =
  store().mediaHdDefault()) }`; the store is opened with the synchronous `MsgrSettingsStore.get` because it is already
  on IO. KDoc says why.
- `app/.../ui/camera/CameraPillToggle.kt` (new): `CameraPillToggle`; `CameraPillLook.kt` (new):
  `CameraPillLook(shape, glyphStyle, frame, inner)`.
  The chain is `modifier.then(frame).then(surface).toggleable(..).semantics{..}.testTag(tag).then(inner)`, which is
  element for element what each toggle shipped (`Modifier.then(Modifier)` is the identity).
- `CameraHdToggle.kt`, `CameraViewOnceToggle.kt`: thin wrappers (same names, signatures, strings, tags, KDoc).
  `SeedHdDefault` and `productionHdDefault` stay in `CameraHdToggle.kt`.
- `CameraSendState.kt` (KDoc), `CameraHdToggle.kt` (`SeedHdDefault` KDoc): the off-Main claim now names the IO hop.
- `app/src/test/.../messaging/MediaConfigHdDefaultTest.kt` (new): the settings store over a `SharedPreferences` that
  records the thread of every `contains`/`getBoolean`.
- docs: this note, `msgr-31-7-android.md` (one clause), CLAUDE.md's HD section and docs/evidence list.

## Nit 1: pre-fix red

The literal pre-fix `hdDefault(context)` cannot run on the JVM: `EncryptedSharedPreferences` needs AndroidKeyStore and
`MsgrSettingsStore.instance` is private. So the red is taken against the PRE-FIX BEHAVIOUR over the extracted seam: the
seam first held `HdDefaults.resolve(fetched = null, cached = store().mediaHdDefault())` with no `withContext`, which
reads on the caller exactly as `load(context)` did once the instance existed. Wrapper phase `nit1-red`,
`:app:testDebugUnitTest --tests app.msgr.android.messaging.MediaConfigHdDefaultTest`: 3 tests, 2 failed.

- `the stored HD default is read on the io dispatcher, never the caller's thread` FAILED: `the threads that read the
  settings: [Test worker @coroutine#1, Test worker @coroutine#1] (the caller was Test worker)`.
- `the production default dispatcher is IO` FAILED: the same two reads on `Test worker @coroutine#1`, not
  `DefaultDispatcher-worker-*`.
- `the value contract is unchanged` passed (absent -> false, true -> true, false -> false).

## Nit 1: post-fix results

Wrapper phase `nit1-green` (`withContext(io)` added): `MediaConfigHdDefaultTest`, `CameraHdDefaultTest`,
`MsgrSettingsStoreTest`, `CameraSendStateTest`: BUILD SUCCESSFUL, all green. Every read lands on `hd-default-io` (injected)
or a `DefaultDispatcher-worker` thread (default). The seeding rules (`seedHd` never overrides a tap or a send) are
unchanged, and a race stays as documented: a Send before the read lands goes with HD off.

## Nit 2: no behaviour change

A behaviour-preserving refactor has no pre-fix red. The proof is the same eight instrumented classes (HD and View once
semantics, measured 44dp bounds, fill and ink pixels, the disabled no-grow press frame, the enabled 1dp growth, motion
off flat, key feedback, launch seeding, the review screen) green on the unchanged toggles and green after the
extraction, on mediumPhoneApi35: CameraHdScreenTest, CameraViewOnceScreenTest, CameraHdPressTest,
CameraViewOncePressTest, PressIndicationSweepTest, PressKeyFeedbackTest, CameraHdDefaultLaunchTest,
CameraReviewScreenTest.

Baseline (wrapper phase `nit2-baseline`, `:app:mediumPhoneApi35DebugAndroidTest` with those eight classes, taken on the
tree with the IO hop in place and the two toggle files still unedited): 31 tests on mediumPhoneApi35_0, 0 failed.

Post-extraction run: NOT taken as a separate targeted run. Wrapper phase `nit2-post` queued behind two other sessions
for the single emulator slot and was withdrawn after it had not started; nothing ran, so no result is claimed. The same
classes run in the lane Gate's `instrumented` phase (ui-policy.json maps `ui/camera/**` and `MediaConfigSync.kt` to
`app.msgr.android.Camera*`), which is the acceptance producer. Until that receipt exists, nit 2's no-behaviour-change
claim rests on the green baseline, the unchanged modifier chain (see Change) and a compiling `androidTest` source set
(`:app:compileDebugAndroidTestKotlin` green).

Lint and compile on the touched module (wrapper phases `lint-compile*`, `lint3`): `:app:ktlintCheck`, `:app:detekt`
(debug and release), `:app:lintDebug`, `:app:compileDebugUnitTestKotlin` and `:app:compileDebugAndroidTestKotlin` green.
detekt first flagged the new file (`MatchingDeclarationName` for a class beside the composable, and two over-long
lines); `CameraPillLook` moved to its own file and the lines were rewrapped.

## Gate

The full gate (every phase of `.claude/gate-plan.json`, instrumented included because the diff touches `app/src/main`)
is run by the lane's Gate phase.
