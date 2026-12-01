# MSGR-28.3-ANDROID — implementation evidence

Ticket: receive text, URLs and images from the Android share sheet via a conversation picker; the share entry point is
the single owner of the handoff and leaves no plaintext copy.

## What changed

- `AndroidManifest.xml`: two ACTION_SEND intent-filters on MainActivity (text/plain; image/*), each with an
  "Exposes only this" comment. No ACTION_SEND_MULTIPLE, no new component, no permission.
- `share/PendingShare.kt`: the one owner of the handoff. `ShareIntake.classify` (pure) accepts text/plain with
  non-blank EXTRA_TEXT up to 64 KiB, or an image type with a content: EXTRA_STREAM. Unreadable extras are refused.
  One share is held in memory only. `choose`, `consume` and `take` use compareAndSet, so exactly one conversation
  takes a share exactly once and a newer share replaces an older one. It does no I/O and prints no content.
- `MainActivity.forwardOpenRequest`: an ACTION_SEND goes to `PendingShare.offer`, unless the intent was replayed
  from Recents (FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY, the rule the call launch already used).
- `ui/share/`: `SharePickerSheet` (every chat except blocked ones and unanswered requests; rows ≥ 44dp; Cancel),
  `ShareEffects` (in MsgrShell beside GroupJoinEffects, so only after the app lock and onboarding) and `ReceiveShare`
  (in ConversationRoute, active only while the screen is resumed). `ShareTags`, three strings.
- `AttachmentController.onSharedImage`: the shared photo opens in the existing preview sheet only when the provider's
  own type is an image type. The user still taps Send, so the existing gates and encrypted send apply.
- `scripts/ci/ui-policy.json`: share/ and ui/share/ map to `app.msgr.android.Share*`.

Deviations from the plan:
- No separate ShareResolutionTest class. The manifest proof is the Robolectric `ShareIntentTest` on the JVM (red
  without the filters, below), and every instrumented share first asserts that the package manager resolves the
  implicit intent to MainActivity (`resolvedShareIntent`).
- The system chooser is driven through `Instrumentation.getUiAutomation()`'s accessibility tree. UiAutomator was not
  added: it is not in the Gradle cache, and the platform API is enough.
- No credential check in MainActivity. A share that arrives before registration or onboarding waits in memory. The
  picker shows only when MsgrShell composes, so it never shows without a registered, onboarded account.
- Out of scope: if the process dies between the share and Send, the share is dropped. It is never persisted.

## Commands and results

All runs used the lifecycle runner (`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace msgr-android
--cwd <worktree> --mode read --phase <phase> ...`).

Device runs used the Gradle managed device the lane's gate uses (`mediumPhoneApi35`, Android 15, API 35) on a macOS
Apple-silicon host. Targeted runs passed `-x forceStopRelaunch` so the MSGR-3.17 force-stop finalizer did not hold
the device. They are iteration evidence. The gate's own `instrumented` phase selects these classes through
`scripts/ci/ui-tests.py` (plan-only check: ShareFlowTest, SharePlaintextLeakTest and ShareSheetDriveTest are in the
focused selection).

### 1. Manifest filters: pre-change RED, then green (JVM)

Phase `app-unit`: `./gradlew :app:testDebugUnitTest --tests app.msgr.android.share.ShareIntentTest`, with both new
filters' action temporarily renamed (`SENDX_MUTANT`), which is the pre-change resolution. Result: 4 tests, 1 failed,
`the manifest offers msgr for shared text and images only` → `AssertionError: text/plain`. With the filters restored:
4/4 passed. `PendingShareTest`: 9/9 passed.

### 2. Instrumented, iteration runs

- Run 1 (`share-ui-targeted`): 4 of 7 failed. The text tests failed at `the launch's pre-key refresh never reached
  the relay` (the shared 10 s bound). Logcat showed the launch's pool generation still running past it on a cold
  install (`prekey_refresh_failed (IllegalStateException)` only at teardown). The first drive-test version failed
  with "No compose hierarchies found". Photo flow, Cancel and the photo leak test passed.
- Run 2 (`share-ui-targeted-2`): settling the refresh before the pick was not enough at 10 s (3 flow tests red, same
  message). Both leak tests passed. The tests now use `awaitSharePreKeyRefresh` (a 45 s named bound, same signal:
  PUT /v1/keys reached the relay, then PreKeySync.mutex free).
- Run 3 (`share-ui-targeted-3`): ShareFlowTest 4/4 and SharePlaintextLeakTest 2/2 passed. The drive test found the
  "msgr" node in `com.android.intentresolver`, but each injected tap was dropped: `InputDispatcher: Not sending
  touch gesture to … ActivityRecordInputSink com.android.intentresolver/.ChooserActivity because it has config
  NO_INPUT_CHANNEL`. That held for three attempts after the target's bounds were stable (run 4, same line three
  times). Superseded by the acceptance repair in section 6: msgr is now chosen in the chooser by an accessibility
  click, which does not go through input dispatch.

### 3. AC2 mutant: RED (the assertion bites)

Phase `share-ac2-mutant-red`. A temporary, uncommitted line in `AttachmentController.onSharedImage` copied the
shared Uri to `cacheDir/shared-copy.jpg`. It was removed as soon as the APK was packaged. Result:
`SharePlaintextLeakTest.aSharedPhotoLeavesNoPlaintextCopyAndIsStoredOnlyEncrypted` FAILED with `plaintext copies of
the shared content: [original photo in /data/user/0/app.msgr.android/cache/shared-copy.jpg, plaintext JPEG at
/data/user/0/app.msgr.android/cache/shared-copy.jpg]`. The text leak test passed, as expected, since the mutant
touched only photos.

### 4. Final targeted run (mutant reverted)

Phase `share-ui-final`: `./gradlew mediumPhoneApi35DebugAndroidTest -x forceStopRelaunch
-Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ShareFlowTest,app.msgr.android.SharePlaintextLeakTest,app.msgr.android.ShareSheetDriveTest`
finished with 7 tests, 0 failed, 0 skipped, `BUILD SUCCESSFUL`, exit 0. That covers ShareFlowTest 4/4 (text, URL,
photo, Cancel), SharePlaintextLeakTest 2/2 (photo, text) and ShareSheetDriveTest 1/1 (msgr listed in the system
chooser). Report: `app/build/reports/androidTests/managedDevice/debug/allDevices/index.html`.

### 5. Lint and compile

Phase `share-lint-4`: `./gradlew -q --continue :app:detekt :app:ktlintCheck :app:compileDebugAndroidTestKotlin
:app:testDebugUnitTest --tests …PendingShareTest --tests …ShareIntentTest` exited 0. Earlier runs of the same phase
fixed detekt ReturnCount in `PendingShare.offer`/`take` and three KDoc lines over the length limit. `:app:lintDebug`
passed in `share-lint` (warnings as errors).

The full `/quality-gate` is the lane's own Gate step and was not run here.

### 6. Acceptance repair: msgr chosen inside the system share sheet (AC1)

Acceptance found that ShareFlowTest launched MainActivity directly, so choosing msgr in the share sheet was never
driven. ShareFlowTest's text, URL and photo cases now hand the resolved share, made implicit again (no package, no
component), to `Intent.createChooser` through `ShareSheet.choose` (ShareSheetDriveTest.kt). The driver finds msgr's
node in `com.android.intentresolver`, performs `ACTION_CLICK` on msgr's own clickable row, and waits for the
MainActivity the chooser launched to be resumed. That click is the accessibility path TalkBack uses: the chooser's
own view click runs, without injected input. The picker, composer or preview sheet, and the encrypted send follow
unchanged. Cancel still launches directly, because it covers the picker and not the chooser.

Iteration runs (`share-chooser-ui`, `-2`): the first chooser of a run lists msgr before it takes clicks, because it
rebuilds the list as shortcuts load and the found node goes stale. That click returns false. Clicking further up the
tree reached the sheet's dismiss area and closed the chooser. A failed choose also left its chooser open. The next
test's `createChooser` (NEW_TASK, an equal intent) then brought that old task forward, so the next test clicked the
earlier test's text share. The driver now retries only the row's own click on a freshly found node, bounded by
`CHOOSE_TIMEOUT_MS`, and presses Back when a choose fails.

Final run, phase `share-chooser-ui-3`: `./gradlew mediumPhoneApi35DebugAndroidTest -x forceStopRelaunch
-Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ShareFlowTest,app.msgr.android.ShareSheetDriveTest`
ran 5 tests with 0 failed and printed `BUILD SUCCESSFUL`. In each of the text, URL and photo test logcats, the chooser
logged `ChooserActivity: onTargetSelected() returned true` exactly once. The lifecycle wrapper still exited 125
("command exited while owned descendants were still running", a Gradle/emulator descendant), so that receipt counts
as incomplete, not as a green gate. Phase `share-chooser-lint` (`:app:detekt :app:ktlintCheck
:app:compileDebugAndroidTestKotlin`) exited 0.

### 7. Review round 1

- AC1: the review's two `verify:ac1:share-sheet-flow-gmd` receipts exited 1. Re-running the exact argv on this
  worktree's unchanged head (5f0450c) ran 5 tests with 0 failed and printed `BUILD SUCCESSFUL`, so that failure was not
  reproduced here; the share classes were run again after the fixes below.
- A shared photo's provider type is asked for once, on IO (`AttachmentController.onSharedImage`), never on the main
  thread, and the preview opens directly instead of asking `getType` again through `onPickedMedia`.
- A shared Uri that is not an image, has no type, or whose type is refused now shows "Couldn't open attachment"
  instead of opening an empty composer silently (`isSharedImage`, app JVM SharedImageTypeTest).
- The picker opens msgr.db itself (`ShareEffects`, over the shared `openConversationDao`): a spinner while it opens,
  "Could not load your chats" with Try again after a failed open (`ShareTags.LOADING` / `FAILED` / `RETRY`;
  instrumented SharePickerStatesTest).
- After the fixes: `:app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:ktlintCheck :app:detekt
  :app:lintDebug` and `:app:testDebugUnitTest --tests …SharedImageTypeTest` exited 0. The first device run of the four
  Share* classes had 9 of 10 green: SharePickerStatesTest's empty-list case looked up the sheet before any compose
  root was registered ("No compose hierarchies found"). The test now hosts the sheet over a surface and waits, bounded,
  for that root. The re-run of ShareFlowTest, ShareSheetDriveTest, SharePickerStatesTest and SharePlaintextLeakTest
  ran 10 tests with 0 failed and printed `BUILD SUCCESSFUL`.
