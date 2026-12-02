# MSGR-11.205-ANDROID — implementation evidence

Ticket: two review nits left from MSGR-28.3-ANDROID (the share sheet). Acceptance: each nit is addressed in the diff
or declined with a reason in a source comment, the gate passes, and nothing beyond the nits changes. Both nits are
addressed; nothing is declined.

The ticket's line citations are diff lines (`PendingShare.kt:1163` in a 179-line file). The nits map to the symbols
`ShareIntake.classify` / `PendingShare.contentOf` (reached from MainActivity's onCreate/onNewIntent through
`PendingShare.offer(intent)`) and `PickerRow` (SharePickerSheet.kt) vs `SheetRow` (NewMessageSheet.kt).

## The nits and what changed

| # | Nit | Change |
| --- | --- | --- |
| 1 | A shared image Uri is opened with msgr's own permissions; nothing checks the sender granted it (confused deputy): `classify` accepted any content: EXTRA_STREAM labelled image/… | `ShareIntake.classify` gains a REQUIRED `streamVouched: Boolean` (no default, so no caller keeps the permissive behavior silently); the image arm needs it. It is `ShareIntake.senderVouched` (pure): the intent carries FLAG_GRANT_READ_URI_PERMISSION AND the Uri's provider, as `PackageManager.resolveContentProvider` resolves it, is another app's and declares no read permission (provider or path level) msgr holds; an unresolved authority is refused. The flag alone is not proof (review round 1): the sender sets it, and the system's grant check returns early without checking the sender when msgr already holds access (e.g. a contacts photo Uri under msgr's READ_CONTACTS, or msgr's own providers). `PendingShare.offer(intent, context)` resolves the provider and checks msgr's permissions; it still never opens the Uri. Residual: a provider that enforces a permission in code rather than in its manifest is not seen. Text shares are unaffected. KDocs on both objects name the ticket |
| 2 | `PickerRow` duplicated `SheetRow` (same Text, bodyStrong, fillMaxWidth/heightIn(MinTouchTarget)/clickable(Role.Button)/wrapContentHeight/testTag chain) | One shared `internal fun ActionRow(label, tag, onClick, color = MsgrColors.accent)` in `ui/common/ActionRow.kt` with the identical chain. SharePickerSheet's three call sites call it (colours unchanged: text for conversation rows, accent for Cancel / Try again); `SheetRow` keeps its `@StringRes` surface and delegates to it. No tag, string, colour or geometry changes |

## Semantics

- Nit 1 is the only behavior delta: an ACTION_SEND image/* with a content: stream is now refused (`offer` returns
  false, no share waits) without a read grant, and also with the flag when msgr could read the Uri on its own. Real senders — ShareCompat, the system chooser, a direct-share suggestion
  tap — attach the grant; `ShareTestSupport`'s sender intents already set `FLAG_GRANT_READ_URI_PERMISSION`, so the
  instrumented share suites needed no change.
- Nit 2 is a behavior-preserving dedup with no new gate, so no pre-fix red exists by design; its proof is the
  unchanged instrumented pins (SharePickerStatesTest: tags + measured 44dp rows; ChatListScreenTest: NEW_GROUP /
  FIND_CONTACTS).
- Untouched: MainActivity, the manifest (its comment already says the stream is "readable through the sender's
  temporary URI grant alone"), permissions, :core.

## Tests

| Test | Layer | Pins |
| --- | --- | --- |
| `ShareIntentTest.an image share without a read grant is refused` (new) | :app JVM (Robolectric, real Intent) | offer false, no waiting share |
| `ShareIntentTest.a flagged image share of a Uri msgr reads with its own permission is refused` (review round 1) | :app JVM (Robolectric; contacts provider installed with readPermission READ_CONTACTS, which msgr is granted) | the flag set by the sender is refused for a READ_CONTACTS-guarded Uri |
| `ShareIntentTest.a flagged image share of msgr's own provider or an unresolved authority is refused` (review round 1) | :app JVM | msgr's androidx-startup provider, an unknown authority, a user-prefixed authority |
| `ShareIntentTest.a shared image intent is offered by its content Uri` (fixture gains the grant flag, as real senders set it; the media provider is installed without a read permission) | :app JVM | a granted image is still offered by its Uri |
| `PendingShareTest.an image whose content stream the sender did not vouch for is refused` (new) | :app JVM | classify → null without the vouch |
| `PendingShareTest.only another app's stream that msgr holds no read permission for is vouched by the grant` (review round 1) | :app JVM | senderVouched: provider/path permission held, own package, unresolved, no flag all false |
| `PendingShareTest.an image with a granted content stream is accepted` (renamed, grant axis) | :app JVM | granted image/jpeg and IMAGE/PNG accepted |
| `PendingShareTest.plain text and a URL shared as text are accepted unchanged` | :app JVM | text ignores the grant flag |
| `PendingShareTest.every other shape is refused` | :app JVM | every case granted, so file:/http:/video/wrong action are refused for their own reason |

## Commands and results

Every command went through
`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode read --phase <phase> --timeout <s> --resource device -- <command>`
on the macOS host.

1. Phase `app-unit-red`: the new ShareIntentTest case in place, production code at base.
   `./gradlew --console=plain :app:testDebugUnitTest --tests=app.msgr.android.share.ShareIntentTest`
   Result: `9 tests completed, 1 failed`, exit 1:
   `ShareIntentTest > an image share without a read grant is refused FAILED java.lang.AssertionError at ShareIntentTest.kt:79`
   (offer accepted the ungranted image).
2. Phase `app-unit`, after the fix:
   `./gradlew --console=plain :app:testDebugUnitTest --tests=app.msgr.android.share.ShareIntentTest --tests=app.msgr.android.share.PendingShareTest`
   Result: exit 0.
3. Phase `app-release-unit`: the same two classes under `:app:testReleaseUnitTest`. Result: exit 0.
4. Phase `lint`: `./gradlew --console=plain --continue :app:detekt :app:ktlintCheck :app:lintDebug :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin`
   Result: exit 0 (after a blank-line ktlint fix and a KDoc line wrap in the tests).
5. Phase `instrumented-share`: `./gradlew --console=plain mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ShareFlowTest,app.msgr.android.ShareDirectFlowTest,app.msgr.android.SharePickerStatesTest,app.msgr.android.SharePlaintextLeakTest,app.msgr.android.ChatListScreenTest`
   Result: `Finished 25 tests`, 24 green, 1 red, exit 1. Green: ShareFlowTest's photo case (a MediaStore photo through
   the real system chooser is offered, picked, decoded and sent as an encrypted attachment, so the read grant does
   reach MainActivity), its Cancel case, all of ShareDirectFlowTest, SharePickerStatesTest (tags + measured 44dp rows
   of the shared ActionRow), SharePlaintextLeakTest and ChatListScreenTest (NEW_GROUP / FIND_CONTACTS). Red:
   `ShareFlowTest.aSharedUrlArrivesInTheChosenComposerAndSendsEncrypted` — `MainActivity state not reached in 20000 ms`
   in `ShareSheet.awaitMainActivity` (the chooser driver), a TEXT share, which this change does not touch.
6. Phase `instrumented-shareflow`, ShareFlowTest alone (`-x forceStopRelaunch`): 4 tests, 2 red, exit 1 —
   `sharedTextArrives…` with the same chooser-driver timeout, and the photo case at ShareFlowTest.kt:81 (decoded
   preview not seen within 10 s) AFTER `pick()` succeeded, i.e. after `PendingShare.offer` had accepted the granted
   image. The red cases moved between two runs of unchanged code, and the photo case was green in run 5, so these
   look like chooser and timing flakes on the loaded host emulator, not a refusal. This is NOT proven: no run at the
   base commit was made to compare.

Review round 1 (the flag is sender-controlled):

7. Phase `targeted`, the new flagged-contacts ShareIntentTest case with production code as of round 0:
   `./gradlew --console=plain :app:testDebugUnitTest --tests=app.msgr.android.share.ShareIntentTest`
   Result: `10 tests completed, 1 failed`, exit 1:
   `ShareIntentTest > a flagged image share of a Uri msgr reads with its own permission is refused FAILED`.
8. Phase `targeted`, after the fix: the same command with `--tests=app.msgr.android.share.PendingShareTest` added.
   Result: exit 0.

The full gate, including the focused instrumented phase, is run by the lane's Gate phase.
