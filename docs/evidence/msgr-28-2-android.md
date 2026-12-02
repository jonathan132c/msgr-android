# MSGR-28.2-ANDROID — implementation evidence

Ticket: publish recent conversations as sharing shortcuts so they appear as direct-share targets in the Android share
sheet's suggestion row; a tap shares straight into that conversation without the picker, through the existing share
entry point and encrypted send; shortcut metadata carries only name, avatar and routing ids.

## What changed

- `res/xml/shortcuts.xml` (new) + MainActivity's `android.app.shortcuts` meta-data in AndroidManifest.xml (with an
  "Exposes only this" comment): one `<share-target>` (MainActivity; text/plain and image/* — exactly the two existing
  SEND filters; category `app.msgr.android.category.SHARE_TARGET`). The SEND filters are byte-identical. No new
  component, export or permission.
- :core `chatlist/ShareShortcutRules.kt` (new, pure): `isEligible` (not blocked, not a request, not Note to Self, a
  stored title) and `published(rows, max)` (eligible chats with a message, newest first, ties by id, capped;
  `MAX_PUBLISHED` = 8).
- :app `share/ShareShortcuts.kt` (new): the process-wide publisher over `ConversationDao.conversations` →
  `published` → distinct → 500 ms debounce → `ShortcutManagerCompat.setDynamicShortcuts` (full replace; rank = order;
  long-lived, locus id, Person name, category; launcher-menu tap = ACTION_VIEW + MessageNotifier.EXTRA_CONVERSATION_ID).
  Fields: stored title, icon, conversation id — never preview, draft or message text. Started in MsgrApp.onCreate and
  on every app foreground; with no device credential it removes every dynamic shortcut and ends. `published`
  (StateFlow of the last published ids) is the signal tests wait on.
- :app `share/ShareShortcutIcons.kt` (new): in-memory adaptive icon from the already-decoded avatar
  (`AvatarBitmaps.cache.peekLatest`) or ChatListFormat initials on the avatar tile; nothing read from or written to disk.
- `share/PendingShare.kt`: `offer(intent)` also reads `ShortcutManagerCompat.EXTRA_SHORTCUT_ID` into the new nullable
  `Share.requestedConversationId` (unvalidated; ShareIntake, choose/take/consume unchanged).
- `ui/share/ShareEffects.kt`: `rememberDirectShare` re-derives a requested id against msgr.db
  (`dao.conversation(id)` + `ShareShortcutRules.isEligible`) and then does exactly what a picker pick does
  (`PendingShare.choose` + `onOpenConversation`), so ReceiveShare, the app lock, onboarding and the encrypted send are
  unchanged. While it resolves no picker is composed; a refusal logs `share_direct_refused` and shows the picker with
  nothing chosen. The choose + navigate run on the main thread after `navigationReady`, which `ui/nav/MsgrNavHost.kt`
  supplies (section 4).

Deviations from the plan:
- No `DeviceCredentialStore` change: the store holds no Context, so instead the publisher re-checks the credential
  before every publish and withdraws all shortcuts (`removeAllDynamicShortcuts`) when it is gone — covering both
  `clear()` and `markInvalid()` at the next conversation change or app start/foreground.
- The rule lives in a new :core file, not beside `shareTargets` (which is in :app's SharePickerSheet.kt, untouched).
- The driven suggestion-row tap is a case of ShareDirectFlowTest (it needs that class's relay and compose rule);
  ShareSheetDriveTest.kt only gains the `ShareSheet.chooseDirect` driver and a label parameter on `awaitTarget`.
- A launcher long-press tap on a published shortcut opens the conversation (ACTION_VIEW + the notification's
  conversation extra) rather than an empty ACTION_SEND, which would be refused.

## Commands and results

All runs used the lifecycle runner (`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <worktree>
--cwd <worktree> --mode read --phase <phase> --resource device -- …`).

### 1. JVM

- `core-unit`: `./gradlew -q :core:test --tests=app.msgr.core.chatlist.ShareShortcutRulesTest` → 4 tests, 0 failed.
- `app-unit`: `./gradlew -q :app:testDebugUnitTest --tests=app.msgr.android.share.ShareIntentTest
  --tests=app.msgr.android.share.PendingShareTest` → ShareIntentTest 8/8 (4 new), PendingShareTest 11/11 (2 new).
- `lint`: `./gradlew -q --continue :app:compileDebugAndroidTestKotlin :app:compileDebugUnitTestKotlin
  :app:compileReleaseUnitTestKotlin :app:detekt :core:detekt :app:ktlintCheck :core:ktlintCheck :app:lintDebug` →
  exit 0 (earlier runs fixed one ktlint function-signature, one function-expression-body and one detekt
  MaxLineLength finding).

### 2. Instrumented, targeted (post-change green)

Device: Gradle managed device `mediumPhoneApi35` (Android 15, API 35) on a macOS Apple-silicon host. Phase
`instrumented-targeted`: `./gradlew mediumPhoneApi35DebugAndroidTest --console=plain -q
-Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ShareShortcutsPublishTest,app.msgr.android.ShareDirectFlowTest`
→ `OK (7 tests)` in 62.9 s (app/build/outputs/androidTest-results/managedDevice/debug/mediumPhoneApi35/testlog/
test-results.log): ShareShortcutsPublishTest 2/2, ShareDirectFlowTest 5/5 — none assumption-skipped. The driven case
`aPublishedShortcutTappedInTheSystemShareSheetSharesStraightIntoThatChat` ran for real on this image: its logcat shows
`msgr.share: share_shortcuts_published`, then `shortcutManager#getShareTargets finished with 1 shortcuts` and
`ChooserActivity: stat to first shortcut time: 1966 ms`, and the test chose the "Mara Okafor" target in
`com.android.intentresolver` and found the shared text in Mara's composer with no picker composed. This is an
iteration run; the gate's own `instrumented` phase selects both classes through `scripts/ci/ui-tests.py`
(plan-only check: ShareDirectFlowTest and ShareShortcutsPublishTest are in the focused selection via `Share*`).
The same Gradle invocation ran the `forceStopRelaunch` finalizer on its own AVD: all five proofs (MSGR-3.17, 3.20,
20.4, 25.2 x2) green with the publisher now starting in MsgrApp.onCreate (`build/force-stop-relaunch.json`).

### 3. Pre-change reds (mutants, reverted)

This is new behaviour, so "pre-change" is the production code with the feature switched off. Phase
`share-direct-mutant-red`, two temporary, uncommitted edits — `ShareShortcuts.run` returning at once (the publisher
dormant: no shortcut is ever published) and `rememberDirectShare` ignoring `requestedConversationId` (the shell as
MSGR-28.3 left it: every share goes to the picker) — then
`./gradlew mediumPhoneApi35DebugAndroidTest -x forceStopRelaunch
-Pandroid.testInstrumentationRunnerArguments.class=…ShareShortcutsPublishTest#recentChatsArePublishedAsSharingShortcutsAndFollowNewMessages,…ShareDirectFlowTest#aDirectShareOfTextLandsInThatComposerWithoutThePickerAndSendsEncrypted`
→ `Tests run: 2, Failures: 2`:
- `AssertionError: published share shortcuts within 20000 ms expected:<[c-mara, c-family, c-jonas]> but was:<null>` —
  the wait is on the publisher's own signal, so a dormant publisher is red, not silently green;
- `ComposeTimeoutException: Condition still not satisfied after 30000 ms` — the shared text never reached Mara's
  composer (the picker was waiting). The helper now rethrows this as an AssertionError naming whether the picker
  showed.
Both edits were reverted before the next run.

### 4. Intermittent crash: navigation off the main thread (production fix)

Three later runs (`share-ui-final`, `share-ui-final-2`, `share-ui-final-3`, all six Share* classes) crashed the
process — once in the text case, twice in the driven case — always at teardown with `Unable to destroy activity …
State must be at least 'CREATED' to be moved to 'DESTROYED' in component NavBackStackEntry … route=chats/{conversationId}`,
which hid the test's own failure. A diagnostic run (`share-diag`, a temporary log of the exception caught in
`awaitWithoutPicker`, since removed) showed the real cause: `IllegalStateException: Method setCurrentState must be
called on the main thread` from `NavController.navigate` ← `openConversation` ← `rememberDirectShare`
(ShareEffects.kt), on a `LimitedDispatcher` worker — the LaunchedEffect resumed after `dao.conversation(id).first()`
on msgr.db's dispatcher thread and navigated from there, leaving the new entry INITIALIZED. Fix in
`rememberDirectShare`: after the re-derivation the choose + navigate run in `withContext(Dispatchers.Main.immediate)`,
after awaiting `navigationReady` (MsgrNavHost passes `navController.currentBackStackEntryFlow.first()`, the same guard
NotificationEffects uses, because Scaffold can compose the effect before its NavHost installs the graph). The picker
path is unchanged: a tap already runs on the main thread. Two attempts that addressed timing only (a `waitForIdle` in
the test, then the `navigationReady` wait alone) still crashed (`share-ui-final-2`, `share-ui-final-3`); the
`waitForIdle` was removed.

### 5. Final targeted run

Phase `share-ui-final-4`: `./gradlew mediumPhoneApi35DebugAndroidTest -x forceStopRelaunch
-Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ShareShortcutsPublishTest,app.msgr.android.ShareDirectFlowTest,app.msgr.android.ShareFlowTest,app.msgr.android.SharePlaintextLeakTest,app.msgr.android.ShareSheetDriveTest,app.msgr.android.SharePickerStatesTest`
→ `OK (17 tests)` in 86.2 s, none skipped — the MSGR-28.3 share suites unchanged and green beside the new ones,
including the driven suggestion-row tap. After the fix: `lint-5` (`:app:compileDebugAndroidTestKotlin
:app:compileDebugUnitTestKotlin :app:compileReleaseUnitTestKotlin :app:detekt :app:ktlintCheck :app:lintDebug
:core:detekt :core:ktlintCheck`) exit 0; `app-unit-2` (`:app:testDebugUnitTest :app:testReleaseUnitTest` for
ShareIntentTest + PendingShareTest) exit 0.

Not run here: the full gate (the lane's Gate phase owns it), and the attended real-phone suggestion row
(docs/manual-tests.md, MSGR-28.2-ANDROID, pending).
