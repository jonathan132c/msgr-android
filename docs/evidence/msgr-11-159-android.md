# MSGR-11.159-ANDROID — keep Stories race hooks out of release execution

`StoriesRaceProbe.beforeFollow` and `beforeInsert` previously ran unconditionally when populated. The former could
suspend the privacy follower before it adopted a stored Stories value; the latter could block an accepted story's
insert on the receiving thread.

Both paths now check `BuildConfig.DEBUG` before accessing callbacks. `followMessagingSettings` adds its probing
`onEach` only in debug, then shares one `stateIn(scope)` between `SettingsMessagingPrefs` and `MessageSounds` as
before. `probed` returns the existing `dbHopping` store directly in release. Debug retains the callback signatures
and placement used by `StoriesOffRaceTest`: before settings adoption and before the database hop on insertion.
The initial stored read, database dispatcher, second clear after the follower reads off, cancellation of superseded
clears, and receiver's post-insert switch check retain their existing paths.

## Regression coverage

`app/src/testRelease/kotlin/app/msgr/android/messaging/StoriesRaceProbeReleaseTest.kt` uses the real production
bindings with Robolectric's plain `Application`, mocked database collaborators and an in-memory recording table:

- An installed follower callback waits on a controlled `CompletableDeferred`. Following initially stored Stories-off
  must return within the named bound, then follow on/off/on writes and sounds updates, with zero callback calls.
- An installed insert callback throws if called. An accepted live story must return `StoryStored`, insert exactly
  once on a different thread from the caller, and leave the expected row.
- A duplicate retains its existing viewed row; an injected store failure propagates as the same exception instance.
- Turning Stories off inside the recorded insert must return `StoryDropped(SettingOff)` and delete that live row.
  The fixture is hours inside its 24-hour lifetime, so expiry cannot explain an empty table.

The settings probe is released and both callbacks reset during cleanup. Owned coroutine jobs are cancelled and
joined within a named timeout, and the prior process-wide sound-switch value is restored. Against the unguarded
code, the settings case would time out and the insertion cases would reach the throwing callback; this is a static
review of their failure signals, not an executed pre-fix result.

`InAppSoundsFollowTest` extends its existing production-binding case in both variants: Stories, receipts, typing and
sounds are initially stored off, honored when following returns, and follow on/off/on writes while the storage
subscription count stays one. Each step awaits the preferences' Stories signal and the sound flow's own emission;
there are no sleeps. Cleanup also joins the owned followers.

Existing `StoriesClearOnceOffTest` and instrumented `StoriesOffRaceTest` remain unchanged for workflow regression
coverage of explicit clearing and the two debug race windows.

## Validation status

The required planning-context read passed with the supplied digest and returned an empty feedback string. The
effective ticket spec and instance config were read successfully; ANDROID has no additional forbidden scope and
there is no ticket contract record.

No setup, build, test, lint or lifecycle-wrapper command was run in this implementation step, as instructed. The
controller owns execution because lifecycle process inspection is blocked in the macOS sandbox. No pre-fix failure,
post-fix pass, or gate receipt is claimed.

Targeted checks for the controller, through its lifecycle wrapper:

- Release: `:app:testReleaseUnitTest --tests app.msgr.android.messaging.StoriesRaceProbeReleaseTest
  --tests app.msgr.android.notify.InAppSoundsFollowTest`.
- Debug: `:app:testDebugUnitTest --tests app.msgr.android.notify.InAppSoundsFollowTest`.
- Compilation and static checks: `:app:compileDebugUnitTestKotlin :app:compileReleaseUnitTestKotlin
  :app:compileDebugAndroidTestKotlin :app:detekt :app:ktlintCheck :app:lintDebug :app:lintRelease`.
- Packaging: `:app:assembleDebug :app:assembleRelease`.

Expected release test report:
`app/build/test-results/testReleaseUnitTest/TEST-app.msgr.android.messaging.StoriesRaceProbeReleaseTest.xml`.
The workflow separately owns the existing clearing/device regressions and the complete repository gate.
