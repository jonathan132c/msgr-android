# MSGR-11.65-ANDROID — implementation evidence

Ticket: six review nits from MSGR-6.4-ANDROID (Add members). The acceptance criteria are that each nit is either
addressed in the diff or declined with a reason, the gate passes, and nothing changes beyond the nits. Nits 1, 3, 4, 5
and 6 are addressed. Nit 2's column half is addressed (the read selects only the picker's columns); its row filter is
declined, for the reason given below.

## The nits and what changed

| # | Nit | Change |
| --- | --- | --- |
| 1 | `AddMembersRoute` re-read the contacts table on every discovery progress tick: `produceState(…, runtime, run)` was keyed on the whole `DiscoveryState`, and every lookup publishes a new `Running` | The read is keyed on the last finished run only: `discovery.filterIsInstance<DiscoveryState.Done>()` collected as state (initial `null`). `Running` ticks never reach the key. The read happens once at open, and again when a run finishes. A `Failed` run no longer triggers a re-read either; it records no matches, so nothing is lost. New default-production seam `readContacts: suspend (MessagingRuntime) -> List<ContactProfile>` (the existing `LongParameterList` suppression comment is extended) so the test can count reads |
| 2 | `contactsNow()` loads every contacts row and column, while the Contacts tab uses only rows with an e164 | **Columns addressed; the row filter declined.** `contactsNow()` now runs its own `PICKER_QUERY`, which selects only what the picker reads: aci, name, username, e164, contact_name and the nickname. The profile key, about text, avatar file/id/time and fetch time stay in msgr.db and are left at `ContactProfile`'s defaults; `contact()` still reads every column through `CONTACT_QUERY`. No new projection type: the picker keeps `ContactProfile`. `ProfileDaoTest.contactsReadsOnlyThePickersColumns` pins it (red before the change: `unread columns left out expected:<[null, null, null, null]> but was:<[ProfileKey, About Ada, …, 4]>`), and `everyContactReadsBackWithItsContactNameAndNumber` pins the contact name and the kept no-number rows. **Declined: the `WHERE e164 IS NOT NULL` row filter.** The same list feeds `byAci` (`AddMembersRoute`, `AddMembersRules.recentCandidates(…, byAci::get, …)`). That is how Recent chats names a peer by profile name or username, and how search matches their username, whether or not discovery ever matched their number. Filtering the rows would change Recent chats names and search results, a behavior change AC2 rules out |
| 3 | `AddMembersContent` rebuilt and sorted `roster`, `byAci`, `recent`, `blocked`, `discovered`, `names`, `rows` and `chips` on every recomposition, including each keystroke | Each value is now `remember`ed, keyed on exactly what it is computed from. A keystroke rebuilds `rows` only, and a toggle rebuilds `rows` and `chips`. `now()` is read inside `rows`' `remember`, so the "Messaged today/yesterday" day bucket follows a rebuild of the rows (open, tab, query, selection or data change) rather than every recomposition. This edge is part of the nit itself |
| 4 | `MembersAddedRow` JSON-decoded its body on every recomposition | `remember(message.body) { AddMembersRules.namesOf(message.body) }`. A row that scrolls out of the `LazyColumn` and back is composed again and decodes once more; `remember` cannot span that, and the KDoc says so |
| 5 | Screen readers could still reach the picker behind the confirm sheet: the scrim has only `pointerInput`, no semantics barrier | While `ui.confirming`, the picker `Column` carries `Modifier.semantics { hideFromAccessibility() }`, as `ChatListMenuLayer` does (MSGR-11.53). The sheet is a sibling, so it stays reachable. The done state, which has the same gap, was not part of this nit and is unchanged |
| 6 | No in-progress indication while the add runs, and Cancel stays live | While `ui.busy`: an 18dp spinner sits inside the confirm button before its label, tagged `AddMembersTags.PROGRESS` with no semantics of its own, and the label becomes "Adding…" (new `add_members_adding` string). Inside the button, the sheet keeps its height and TalkBack hears "Adding…" once (review round 1's two nits: a separate described spinner announced it twice and grew the sheet by its height). Cancel is disabled, the scrim's tap is keyed on `busy` and ignored, and `onCancel()` / `BackHandler` do nothing (Back is still consumed, so it does not leave the screen mid-add). The sheet closes when the add's outcome arrives, as before. The spinner's size, stroke and gap are new MsgrDimens tokens |

Files: `app/src/main/kotlin/app/msgr/android/ui/group/AddMembersRoute.kt`, `…/ui/group/AddMembersScreen.kt`,
`…/ui/group/AddMembersOverlays.kt`, `…/ui/group/AddMembersTags.kt`, `…/ui/conversation/MessageBubble.kt`,
`…/db/ProfileDao.kt`, `…/ui/theme/MsgrDimens.kt`, `app/src/main/res/values/strings.xml`; tests
`app/src/androidTest/kotlin/app/msgr/android/AddMembersRouteTest.kt`, `AddMembersScreenTest.kt`,
`AddMembersFlowTest.kt` (now `createAndroidComposeRule<ComponentActivity>()` so it can press Back), `AddMembersFixture.kt`
(an optional `gate` that holds the add), `ProfileDaoTest.kt`.

## Tests

| Test | Pins |
| --- | --- |
| `AddMembersRouteTest.theContactsAreReadOnceAtOpenAndOnceWhenADiscoveryRunFinishesNotOnEachTick` | Nit 1. Production route over msgr.db with a counting `readContacts`. Three `Running` ticks are each published, and the composition settles on each one; then `Done`. The Done read's own count is the barrier, and after it the total must be exactly 2 |
| `ProfileDaoTest.contactsReadsOnlyThePickersColumns` | Nit 2's columns. A contact with a profile key, about text, avatar and fetch time reads back from `contactsAsync()` with its name and username and none of those four; `contact()` still has the key and the about text |
| `ProfileDaoTest.everyContactReadsBackWithItsContactNameAndNumber` | Nit 2. `contactsAsync()` returns a discovered contact with its `contactName` and number, and also a contact with no number (username only). The second clause is what the declined filter would have dropped |
| `AddMembersScreenTest.whileTheConfirmSheetIsOpenThePickerIsHiddenFromAccessibilityAndTheSheetIsNot` | Nit 5. With the sheet open, LIST, SEARCH, ADD and a row match `HideFromAccessibility` on themselves or an ancestor (ChatListMenuModalityTest's matcher), while SHEET, CONFIRM and CANCEL do not. After Cancel, the list is not hidden |
| `AddMembersFlowTest.whileTheAddRunsTheSheetShowsProgressAndCancelScrimAndBackLeaveItOpen` | Nit 6. The add is held by a `CompletableDeferred` gate, after the add is recorded (the signal waited on). While it is held, the sheet's bounds equal its bounds before Confirm (red with the old separate spinner: top 1740 → 1556 px), exactly one node reads "Adding…", and a Cancel tap, a scrim tap and Back each leave the sheet in place. PROGRESS exists (unmerged tree, inside the button), CONFIRM reads "Adding…" and is disabled, and Cancel is disabled. Releasing the gate (the add's own completion, not a sleep) ends in the done state, with one call made |
| `AddMembersFlowTest.backClosesTheSheetWhenNoAddIsRunning` | Nit 6's boundary: when no add is running, Back still closes the sheet, with no call made (unchanged behavior) |

**Nits 3 and 4 have no mechanical red.** Both fixes only stop pure computations (`:core` `AddMembersRules` calls and
one JSON decode) from repeating. Nothing outside them can observe how often they run unless a counter is threaded into
production code, and that would be production surface beyond the nit. They are covered for no behavior change only:
the existing search, tab, selection, sheet and done-state tests, and the transcript test `theTranscriptShowsYouAddedMaraAndJonas`,
all stay green.

## Commands and results

Every command went through
`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode read --phase <phase> --timeout <s> --resource device -- <command>`
on macOS, with the Gradle managed device `mediumPhoneApi35` (headless emulator, `app/build.gradle.kts`).

1. Phase `preflight`: `./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.AddMembersScreenTest`.
   Run before any production fix, to prove the emulator boots: 6 tests, 0 failed, `BUILD SUCCESSFUL`.
2. Phase `red`: the five new tests, run with only the no-behavior seams in place (the `readContacts` parameter with its
   production default, the `PROGRESS` tag constant, the fixture's `gate`) and the production logic at base:
   `./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.AddMembersRouteTest#theContactsAreReadOnceAtOpenAndOnceWhenADiscoveryRunFinishesNotOnEachTick,app.msgr.android.ProfileDaoTest#everyContactReadsBackWithItsContactNameAndNumber,app.msgr.android.AddMembersScreenTest#whileTheConfirmSheetIsOpenThePickerIsHiddenFromAccessibilityAndTheSheetIsNot,app.msgr.android.AddMembersFlowTest#whileTheAddRunsTheSheetShowsProgressAndCancelScrimAndBackLeaveItOpen,app.msgr.android.AddMembersFlowTest#backClosesTheSheetWhenNoAddIsRunning`.
   Result: 5 tests, 4 failed, `BUILD FAILED`, exit 1:
   - nit 1: `contacts reads after open, 3 ticks and Done expected:<2> but was:<5>` (one read per tick)
   - nit 2: `contact name expected:<Ada Lovelace> but was:<null>`
   - nit 5: `Failed to assert the following: ((HideFromAccessibility is defined) || (hasAnyAncestorThat(HideFromAccessibility is defined)))`
   - nit 6: `Failed: assertExists. Reason: Expected exactly '1' node but could not find any node that satisfies: (TestTag = 'add_members_sheet')` (the sheet closed on the Cancel tap during the held add)
   - `backClosesTheSheetWhenNoAddIsRunning` passed (it is the unchanged boundary).
3. Phase `green`, after the fixes. This covers the whole touched surface: `./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.AddMembersScreenTest,app.msgr.android.AddMembersFlowTest,app.msgr.android.AddMembersRouteTest,app.msgr.android.GroupInfoScreenTest,app.msgr.android.ProfileDaoTest`.
   Result: 44 tests, 0 failed, `BUILD SUCCESSFUL`. The run includes every pre-existing AddMembers test (confirm, cancel,
   403, network retry, key-share failure, add more, transcript, the route's one-PATCH and no-request-on-typing checks),
   unedited.
4. Phase `static`: `./gradlew --continue :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:detekt :app:lintDebug`.
   The first attempt failed lint: `StateFlowValueCalledInComposition` on a `discovery.value` used as `collectAsState`'s
   initial value. The initial value is now `null`, and a run that finished before the screen opened arrives as the first
   collected `Done`. The re-run returned `BUILD SUCCESSFUL`, exit 0.
5. Phase `green-route`: `AddMembersRouteTest` again after that change: `BUILD SUCCESSFUL`, exit 0.

## Repair: `AddMembersRouteTest` DONE timeout in the full instrumented run

The repair gate's full `instrumented` phase (482 tests, cold emulator) failed on
`AddMembersRouteTest.confirmingSendsOnePatchWithBothAsMemberAndWritesOneYouAddedRow`:
`ComposeTimeoutException: Condition still not satisfied after 10000 ms`. In isolation the class is green, 4 of 4. That
run's logcat shows the wait. `msgr.keys: prekey_refresh_unexpected_status` logs at 14:39:37.758, then
`msgr.groups: group_members_added` follows at 37.880, 12.2 s after the test started at 26.402. The activity's start
fires `PreKeySync`'s foreground refresh. On the fresh msgr.db it generates the whole initial key set (100 one-time and
100 Kyber-1024 pre-keys) while holding the protocol lock that `GroupRuntime.addMembers` waits for. On a loaded
emulator that background work fills the 10 s DONE wait. This was not observed red locally: the gate log is the only
red. The cause is read from the green run's log ordering. The fix is in the test only: `open()` runs
`PreKeySync.sync` to completion before opening the route. That call waits for a refresh already running, and the
relay's 404 backs off every later trigger. So no key generation falls inside a wait. Production code is unchanged.

The full gate, `./gradlew build check`, is the lane's Gate step and was not run here. The gate does not run
instrumented tests, so the AC1 proofs are runs 2 and 3 above.
