# MSGR-11.62-ANDROID — implementation evidence

Fast follow for MSGR-2.11-ANDROID: two review nits on PR #66. AC1: each nit is addressed in the diff or declined in
the PR description with a reason. AC2: the gate passes and nothing beyond the two nits changes.

## Nit 1 — a name deleted from the address book kept titling the contact

`ProfileStore.recordDiscovered`'s KDoc said "a null clears an older one, so a renamed or removed address-book entry
stops titling the contact on the next run". Half of that was true. A renamed entry that lost its name is still
matched by the next run, which records it with a null name and so clears the old one. A deleted entry is not matched
at all, though. Its number is no longer in the book, so discovery never returns its account, `recordDiscovered` is
never called for it, and `contacts.contact_name` kept titling the chat. `ProfileDao.recordDiscoveredNow` also
returned early on an empty run, so emptying the whole book changed nothing.

### Change

- `:core` `profile/ProfileStore.kt`: new seam method `clearContactNamesExcept(found: Set<String>)`. It clears the
  address-book name of every contact not in `found` and touches nothing else (number, username, profile and key
  stay). `InMemoryProfileStore` implements it. The `recordDiscovered` KDoc now says what the code does: a null name
  clears a renamed entry, and a deleted entry is cleared by `clearContactNamesExcept` after a complete run.
- `:app` `db/ProfileDao.kt`: `recordDiscoveredAsync(found, complete = false)` / `recordDiscoveredNow(found, at,
  complete)`. When `complete` is true, the run's existing single transaction also clears the name of every unmatched
  contact (`UPDATE contacts SET contact_name = NULL WHERE aci = ?` for each named aci not in the run) and retitles
  those direct conversations together with the matched ones. `version` and the chat list are each still bumped once.
  A complete empty run now clears every name. An incomplete empty run, or a complete run with no name to clear,
  still writes and announces nothing. The returned titles are still only the run's matches, which is what Find
  contacts shows. `clearContactNamesExcept` is the same reconciliation in its own transaction.
- `:app` `contacts/ContactDiscoveryRuntime.kt`: passes `complete = result.complete && ContactsReader.granted(app)`.
  The permission is checked before the book is read. A run that the rate limit cut short
  (`DiscoveryRunResult.Done.complete == false`) did not look up every number. A run without READ_CONTACTS reads the
  book as empty. Neither clears any name. No request changes: names still never leave the device.

### Pre-fix red

`:core`: `ContactNameReconciliationTest` was written against the seam with `InMemoryProfileStore`'s
`clearContactNamesExcept` as an empty body. That is the shipped behaviour, because nothing cleared an unmatched name.

```
python3 .claude/hooks/test_lifecycle.py run ... --phase red-core-reconcile --resource build -- \
  ./gradlew :core:test --tests app.msgr.core.profile.ContactNameReconciliationTest --console=plain
```

`BUILD FAILED`, 2 tests, 2 failed:
`a contact whose address-book entry was deleted is no longer titled by its old name()` (AssertionFailedError at
ContactNameReconciliationTest.kt:27, the deleted entry's name was kept) and `an emptied address book clears every name
and nothing else()` (ContactNameReconciliationTest.kt:42).

`:app` (instrumented, `ProfileDaoTest`): three new cases.
- `aCompleteRunClearsTheContactNameOfAnEntryDeletedFromTheAddressBook`: a named entry is dropped from a complete
  run. Its contact_name is cleared across a reopen, its number is kept and the chat is retitled to the number. A
  still-matched name and a username-only contact are untouched.
- `anIncompleteRunKeepsTheContactNameOfAnEntryItDidNotMatch`: incomplete runs, empty or not, clear nothing.
- `aCompleteRunOverAnEmptiedAddressBookClearsEveryNameOnce`: one announcement per DAO, and none when no name is
  left.

**Not yet run on a device.** The pre-fix red (ProfileDao without the clear, i.e. `found.isEmpty()` early return and no
`clearContactNamesNow`) and the post-fix green are still outstanding.

### Post-fix

**Pending.** Three submissions of the post-fix check went through the canonical lifecycle and each ended
`waiting-for-capacity` (exit 125) with no command started, because the host's test queue was saturated: phases
`green-targeted` and `green-core-compile` (cancelled or deferred while queued) and `green-core-compile-2` (deferred
at the 900 s queue deadline). The command was:
`./gradlew :core:test --tests app.msgr.core.profile.ContactNameReconciliationTest --tests
app.msgr.core.profile.ProfileSyncTest --tests app.msgr.core.profile.ContactTitleTest --tests
app.msgr.core.chatlist.ChatListFormatTest :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin`.
The lane's Gate step (`./gradlew build check` plus the instrumented phase) is the first execution of the post-fix code.

## Nit 2 — the ConversationRouteTest wait was tripled on an unproven cause

### What is known

The only failure on record is one run of the MSGR-2.11 lane gate's instrumented phase (427 tests). It was
`ComposeTimeoutException: Condition still not satisfied after 10000 ms` while waiting for the seeded `mara` row, a
timer running out rather than a failed assertion, and the "Chats" heading was already up. The same wait in the next
test took 1.3 s. That round could not make it red: 3/3 and 8/8 local runs at the 10 s bound passed
(docs/evidence/msgr-2-11-android.md section 6). The cause is unproven.

### Measurement in this round

The plan was 8 runs of `ConversationRouteTest` with the bound back at 10 s under `test/flake_hunt.sh`, with CPU hogs
running. The managed emulator needs the machine's exclusive device reservation. This round did not get it. Even build-class checks deferred at the queue
deadline (see nit 1, post-fix), so no hunt was launched. **No new measurement exists.** This is an unproven round
for nit 2, and the decision below rests only on the MSGR-2.11 record above.

### Decision

The nit is **addressed in the diff**. Nothing about it is declined.

- The unproven widening is gone. `COLD_LAUNCH_TIMEOUT_MS` (30 s) is deleted. No wait in `ConversationRouteTest` is
  wider than the shared 10 s `ASYNC_TIMEOUT_MS`.
- `awaitSeededRow` is two named steps, each at the shared bound. First the activity is up (`awaitNode(heading("Chats"))`).
  Then the seeded row is present (`awaitNode(chatRow("mara"))`). Both tests use it. A timeout names the step that
  stalled.
- Risk, stated plainly: for `openingTheSeededConversationShowsItUnderFlagSecure` this is the same wait it had before
  MSGR-2.11 (heading, then the row at 10 s), and the one recorded miss ran out in that row step with the heading
  already up. So the recorded red is possible again under the same load. The other test,
  `aMessageForAnotherConversationDoesNotMoveTheOpenOne`, gains the heading step, so its row wait no longer also covers
  the activity launch. This round accepts that risk instead of keeping a bound that has no evidence behind it.
- An earlier attempt in this round kept the 30 s bound and declined the revert. The PR description for this lane is
  built by the delivery engine from the ticket. Nothing in the worktree reaches it, so a decline could not appear
  there, and the acceptance check failed AC1 on that. This revert replaces that decline.
- Cause: still unproven. No loaded measurement exists (see above). If the gate's instrumented phase or a later loaded
  `flake_hunt.sh` run misses the row step at 10 s, that failure names the msgr.db emission step, which is the
  evidence the next round needs.
