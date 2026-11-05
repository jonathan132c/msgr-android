# MSGR-11.90-ANDROID — implementation evidence

Ticket: four review nits left from MSGR-18.1-ANDROID (contact profile). Acceptance: each nit is addressed in the diff
or declined with a reason, the gate passes, and nothing beyond the nits changes. All four nits are addressed; nothing is
declined.

## The nits and what changed

| # | Nit | Change |
| --- | --- | --- |
| 1 | Voice/Video stay enabled while the safety-number check loads, and if it fails: `safetyNumberChanged` was `produceState(false, …)`, and `Messaging.guarded` returns null on failure, which read as "no change" | `ContactProfileRoute` holds the check's answer as `Boolean?`: null while there is no runtime, while the first check runs, and when its last run failed (guarded's null now stays null instead of being folded into `pending != null`). `callsEnabled = known != null && CallPolicy.canCall(row, known)`. The check is a defaulted seam `safetyNumberChanged: suspend (MessagingRuntime, String) -> Boolean` (default `pendingKeyChange(peer) != null`, the old expression). `core/calls/CallHistory.kt` (CallPolicy) is untouched |
| 2 | TalkBack reads the avatar initials between Back and the name heading | The no-photo initials `Text` gets `Modifier.clearAndSetSemantics {}`, matching the photo branch's `contentDescription = null`. Layout and drawing unchanged |
| 3 | No loading or error state: blank title and "Block " until the row loads, or forever if msgr.db never opens | The route opens ConversationDao itself through a defaulted `load` seam (`ContactState.openConversations`, the same `MsgrDb.get(context).conversations` on `MsgrDb.dispatcher` as `rememberConversationDao`, now logging `contact_conversations_open_failed`). The row flow is wrapped (`LoadedConversation`), so "not read yet" and "read: no such conversation" stay apart. Until the first row emission the route composes the new `ContactProfileStatus` INSTEAD of `ContactProfileScreen`: a spinner (`LoadingSpinner`, shared with Backups / Linked devices) while the open runs, and once the open finished with null "Could not load this contact" (polite live region) plus a ≥48dp `Try again` (`MsgrDimens.contactProfileRowMinHeight`) that bumps an attempt counter and re-runs the open — the MSGR-11.30 BackupsRoute pattern. Back stays reachable in both. A conversation msgr.db does not have renders the screen exactly as before |
| 4 | Disabled Voice/Video keep a full-strength surface fill; only glyph and label dim | `ActionButton`'s `.alpha(...)` moved before `.clip(...).background(MsgrColors.surface)`, the MSGR-11.30 BackupsButtons fix, with its explanatory comment |

New tags `ContactProfileTags.LOADING` / `LOAD_FAILED` / `RETRY`; new strings `contact_loading`, `contact_load_failed`,
`contact_retry`. `ContactProfileScreen` and `ContactProfileUiState` keep their shape.

Behavioral edge that is part of nit 1, not beyond it: with no messaging runtime at all (no credential, or the build
failed — both logged), Voice/Video are now disabled, where before `canCall(row, false)` could enable them; a call needs
that runtime anyway.

Files: `app/.../ui/contact/ContactProfileRoute.kt`, `ContactProfileScreen.kt`, `ContactProfileStatus.kt` (new),
`ContactProfileTags.kt`, `ContactState.kt`, `app/src/main/res/values/strings.xml`,
`app/src/androidTest/.../ContactProfileScreenTest.kt`, `ContactProfileRouteStatesTest.kt` (new), `CLAUDE.md`.

## Tests

| Test | Layer | Pins |
| --- | --- | --- |
| `ContactProfileScreenTest.aDisabledVoiceButtonsFillIsDimmedAndTheEnabledOneHasTheFullSurfaceFill` | instrumented | nit 4: the Voice button's pixels cut from a root capture — enabled mostly `MsgrColors.surface`; disabled mostly surface at `DISABLED_CONTENT_ALPHA` over the background, almost none full surface |
| `ContactProfileScreenTest.withNoPhotoTheInitialsAreDrawnButAreNotAnAccessibilityNode` | instrumented | nit 2: no node with the initials text in the unmerged tree (under the avatar or anywhere); accent pixels still drawn on the tile (root capture); the title is still the heading |
| `ContactProfileRouteStatesTest.aHeldOpenIsASpinnerAFailedOneOffersTryAgainAndTryAgainLoadsTheProfile` | instrumented | nit 3: latch-held open → LOADING, no ROOT/TITLE/BLOCK/"Block"; open → null → error text, no profile, `Try again` measured ≥ `MsgrDimens.contactProfileRowMinHeight` (48dp; 44dp before review round 1); tap → real msgr.db open → title "Mara Okafor"; two opens |
| `ContactProfileRouteStatesTest.aConversationMsgrDbDoesNotHaveStillRendersTheProfileNotTheLoadingState` | instrumented | nit 3's boundary: a settled not-found row renders the screen (ROOT), no loading/error |
| `ContactProfileRouteStatesTest.voiceAndVideoStayDisabledWhileTheSafetyNumberCheckRunsAndEnableOnceItSettlesUnchanged` | instrumented | nit 1: with the check entered and held by a latch, Voice/Video disabled, Message enabled; settled `false` → both enabled (AC2: the settled case is unchanged) |
| `ContactProfileRouteStatesTest.voiceAndVideoStayDisabledWhenTheSafetyNumberCheckFails` | instrumented | nit 1: a throwing check (guarded → null) leaves Voice/Video disabled |

The route tests compose `ContactProfileRoute` directly (`createAndroidComposeRule<ComponentActivity>`) over the real
msgr.db and messaging runtime, so they live in their own class: `ContactProfileRouteTest` drives MainActivity through
an empty compose rule and cannot set content. Existing suites are unmodified.

Pre-fix signal: the two screen tests compile against the base code and are the nits' assertion reds. The four route
tests need the new `load` / `safetyNumberChanged` parameters, so against the base code they cannot compile — their
pre-fix signal is a compile failure by construction, not an assertion red.

## Commands and results

Every command went through
`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <forge> --cwd <worktree> --mode read --phase <phase> --timeout <s> --resource <build|device> -- <command>`.
Device runs used the Gradle managed device `mediumPhoneApi35` (each run also executes the `:app:forceStopRelaunch`
finalizer, green every time).

### Nits 2 and 4, pre-fix reds

`ContactProfileScreen.kt` put back to the base code (initials without `clearAndSetSemantics`, `.alpha()` after the
fill), the new tests in place. Phases `screen-prefix-red`, `-2`, `-3`, `-4`:
`./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ContactProfileScreenTest`.
Final result (phase `screen-prefix-red-4`): 8 tests, 2 failed, `BUILD FAILED`, exit 1:

- `withNoPhotoTheInitialsAreDrawnButAreNotAnAccessibilityNode` — `Did not expect any node but found '1' node that
  satisfies: ((hasAnyAncestorThat(TestTag = 'contact-profile-avatar')) && (Text … contains 'MO')) … Text = '[MO]'`.
- `aDisabledVoiceButtonsFillIsDimmedAndTheEnabledOneHasTheFullSurfaceFill` — `enabled: only 9.57E-5 of the button is
  the surface #FF171C1F; 311x168 px, commonest #FF0F1315=50708, #FFC8F169=460, #FFEEF1EC=312`.

What the nit-4 red showed: with alpha after the fill, the captured button (cut from a capture of the ROOT, not the
node) has no surface fill at all — background, glyph and label only — so the first runs' single-pixel and
node-capture variants of the test could not tell dimmed from full strength. The final test therefore pins the exact
dimmed composite: enabled ≥ 25 % of the button's pixels are `MsgrColors.surface`; disabled ≥ 25 % are
`surface` at `DISABLED_CONTENT_ALPHA` over `MsgrColors.background`, and under 2 % are full `surface`. The pre-fix
code fails it (as above); the post-fix code passes it. This test was not re-run against the base code after its last
edit (the dimmed-composite assertions); the recorded red is from the enabled assertion, which the base code fails
regardless.

### Post-fix

Phase `postfix-contact-2` (`--resource device`):
`./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ContactProfileScreenTest,app.msgr.android.ContactProfileRouteStatesTest,app.msgr.android.ContactProfileRouteTest,app.msgr.android.ContactProfileNicknameTest,app.msgr.android.NicknameSheetTest,app.msgr.android.ConversationAcceptGateTest,app.msgr.android.CallsPolicyTest`.
Result: exit 0; `TEST-mediumPhoneApi35-_app-.xml` reports 28 tests, 0 failures, 0 errors, 0 skipped — the two new
screen tests, the four new route tests, and unmodified ContactProfileScreenTest (6), ContactProfileRouteTest (5),
ContactProfileNicknameTest (1), NicknameSheetTest (4), ConversationAcceptGateTest (3), CallsPolicyTest (3).

### Compile and static checks

- Phase `compile` / `recompile-*` (`--resource build`): `./gradlew :app:compileDebugKotlin :app:compileDebugUnitTestKotlin
  :app:compileDebugAndroidTestKotlin` and `:app:compileReleaseKotlin` — exit 0 with `allWarningsAsErrors`.
- Phase `style-11-90` (`--resource device`): `./gradlew :app:ktlintCheck :app:detekt --continue` → exit 1 on the first
  draft (route CyclomaticComplexMethod 15, two line-length / comment-placement findings in ContactProfileStatus, one
  body-expression wrap in the new test); fixed by moving the safety-number state into `rememberSafetyNumberChanged`
  and re-wrapping. Final phase `style-11-90-r5` (`--resource device`), on the final sources:
  `./gradlew :app:ktlintCheck :app:detekt --continue` → `BUILD SUCCESSFUL`, exit 0.

:core is untouched (no `core/` path in the diff), so `:core:test` and CallHistoryTest are unaffected. The full gate,
`./gradlew build check`, is the lane's Gate step and was not run here.

## Review round 1

The four review nits, all addressed:

| Review nit | Change |
| --- | --- |
| Calls stay enabled on the old "no change" answer while a row write re-asks the check (`produceState` keeps its value across key changes) | `rememberSafetyNumberChanged` sets `value = null` at the start of every producer run. New test `voiceAndVideoDisableAgainWhileARowWriteReAsksTheSafetyNumberCheck`: first answer `false` → enabled; `ConversationDao.setMuted` re-asks, held on a latch → Voice/Video disabled; settled `false` → enabled |
| `openConversations` duplicates ChatListRoute's `openDao` | ChatListRoute's opener is now `internal openConversationDao(context, failureEvent)`, the one copy; `rememberConversationDao` passes its old event, `ContactState.openConversations` delegates with `contact_conversations_open_failed`. The androidTest's private third copy is gone; the test uses the production `openConversations` |
| `StatusHeader` copies the screen's private `Header` | `Header(onBack: () -> Unit)` is internal in ContactProfileScreen.kt and called from both the screen (`actions::onBack`) and `ContactProfileStatus`; `StatusHeader` is deleted |
| The Try again size test checks 44dp, the code promises 48dp | Asserts against `MsgrDimens.contactProfileRowMinHeight` |

Round-1 runs (all `--resource device`, Gradle managed device, `--rerun` so the tests re-execute, `-x
:app:forceStopRelaunch`):

- `./gradlew :app:ktlintCheck :app:detekt :app:compile{Debug,DebugUnitTest,DebugAndroidTest}Kotlin --continue` → exit 0
  (after two line-wrap fixes in ContactState.kt).
- `ContactProfileScreenTest,ContactProfileRouteStatesTest` → 13 tests, 0 failed, `BUILD SUCCESSFUL`; again after the
  red below → exit 0. Both runs include `voiceAndVideoStayDisabledWhenTheSafetyNumberCheckFails`.
- Pre-fix red of the new re-ask test: with `value = null` removed from `rememberSafetyNumberChanged`,
  `…ContactProfileRouteStatesTest#voiceAndVideoDisableAgainWhileARowWriteReAsksTheSafetyNumberCheck` → exit 1,
  `AssertionError: Failed to assert the following: (is not enabled)` at `assertIsNotEnabled`; restored → green.

The review's AC1 red: `voiceAndVideoStayDisabledWhenTheSafetyNumberCheckFails` failed once on bf41f6a with
`CalledFromWrongThreadException … Expected: main Calling: DefaultDispatcher-worker-9`, and the 3x rerun did not
re-execute (`UP-TO-DATE`). The cause is unproven: the receipt has only the first frame (`ViewRootImpl.checkThread`),
the test's throwing check runs on the composition's main-thread coroutine and is caught by `Messaging.guarded`, and
nothing in this diff moves view work to a `DefaultDispatcher`/IO worker. It is the same signature as the unexplained
`ImageViewerLifecycleTest` red in docs/evidence/msgr-11-43-android.md. A pre-change 3x `--rerun` of the class was queued
in repair round 1 but did not get a device slot and was stopped. Repair round 2 ran it three times on the round-1 fix
set (phase `targeted`, `--resource device`):
`./gradlew :app:mediumPhoneApi35DebugAndroidTest --rerun --console=plain -x :app:forceStopRelaunch -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ContactProfileScreenTest,app.msgr.android.ContactProfileRouteStatesTest`.
Each run re-executed the tests (`Starting 13 tests on mediumPhoneApi35`, not `UP-TO-DATE`) and ended `Finished 13
tests`, 0 failed, `BUILD SUCCESSFUL`: 3 of 3 green, 39 test executions, each including
`voiceAndVideoStayDisabledWhenTheSafetyNumberCheckFails`. The wrong-thread red did not reproduce, so its cause stays
unproven and no code was changed on a guess for it.

The review's AC2 red is the `:app:forceStopRelaunch` finalizer (OnboardingForceStopTest / NoteToSelfForceStopTest,
"stage ended before publishing its pid"), which this diff does not touch. Base `main` (29f872ac) CI is also red on
`full / instrumented` and `full / build`, and the round-1 repair gate's red was the same finalizer failing on the host
(`emulator group … unsignalable (EPERM probing after SIGTERM)`), not a test. The force-stop tests are left unchanged;
the full gate is the lane's Gate step.
