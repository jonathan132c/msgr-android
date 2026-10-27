# MSGR-2.11-ANDROID — implementation evidence

Ticket: an added contact's name shows "unknown" instead of their profile name, username or contact name. AC1: the
title is the profile name, else the username, else the device contact name. AC2: a user added from contacts is never
shown as "unknown" while any of those three exists.

## The symptom as it exists in this code

There is no literal "unknown" in the app's code or resources (`rg -in unknown app/src/main core/src/main` finds no
user-facing title fallback). The real symptom is the fallback itself: before this change the one title rule,
`ContactTitle.of`, was name → username → number → aci, and nothing on the device ever read an address-book name. A
contact found through Find contacts with no profile name (or no profile key yet) and no username was therefore titled
by their bare number — or, where no number was joined, by the raw account id — on the chat list, the conversation
header, Find contacts, calls and notifications. That is the "unknown" the reporter saw; this record keeps the two
apart rather than claiming a string fix.

## What changed

- `:core` `profile/ContactTitle.kt`: the chain is now name → username → **contactName** → e164 → aci. The device
  contact name ranks below the profile name and the username (AC1) and above the number and the aci, which stay as
  last resorts so a contact with nothing else is titled exactly as under MSGR-2.8. This placement is a deliberate
  reading: the ticket names three sources and is silent on the number; a human name beats a number.
- `:core` `profile/ProfileStore.kt`: `ContactProfile.contactName` (toString stays flags-only);
  `ProfileStore.recordDiscovered(aci, e164, contactName, at)` — a null clears an older name, so a renamed or removed
  card stops titling the contact on the next run. `InMemoryProfileStore` mirrors it.
- `:core` `db/MsgrMigrations.kt`: NEW migration `ALTER TABLE contacts ADD COLUMN contact_name TEXT`; 0008 is
  untouched. First written as 0014; renumbered to 0015 when merging main, because MSGR-2.14-ANDROID shipped 0014
  (`contacts.avatar_id` + `avatar_at`) first and a shipped migration is never edited. The runs below predate that
  renumbering.
- `:app` `db/ProfileDao.kt`: reads/writes `contact_name`; `recordDiscoveredAsync`/`recordDiscoveredNow` take
  `List<DiscoveredRecord(aci, e164, contactName?)>`. The MSGR-11.24 invariants are kept: one transaction, the retitle
  inside it, one version bump per batch. ConversationDao is unchanged (`directConversationNow` already titles a new
  conversation through `ProfileDao.titleNow`, so it picks up the new chain).
- `:app` `contacts/ContactsReader.kt`: `entries()` projects NUMBER, NORMALIZED_NUMBER and DISPLAY_NAME (replaces
  `numbers()`), same permission guard.
- `:app` `contacts/ContactNames.kt` (new, pure): `byE164` keys each named book row by the E.164 that
  `PhoneNumbers.normalize` — the same function and national normalizer discovery uses — gives its number;
  `join` attaches to each match the name of its OWN number, or null.
- `:app` `contacts/ContactDiscoveryRuntime.kt`: `ContactDiscovery.run` still receives numbers only; the names are
  joined to the matches after the run and go only to `ProfileDao`.
- Privacy wording relaxed in the same diff (MSGR-2.8 said "numbers only"): AndroidManifest READ_CONTACTS comment,
  ContactsReader KDoc, CLAUDE.md, docs/manual-tests.md. No new permission, no new prompt; names are stored only in
  SQLCipher's `contacts.contact_name`, never logged (every new type prints flags only), never uploaded, never sent to
  discovery. The user-facing copy "names never do [leave your phone]" stays true. Reviewers: this is a deliberate
  change to a stated MSGR-2.8 invariant and is flagged for sign-off.

Accepted behaviour: an address-book rename takes effect at the next Find contacts run; a stored name persists after
READ_CONTACTS is revoked (as the stored number does); a contact found only by username has no number to join a name
to, so it shows the username.

## Tests

- `ContactTitleTest` (:core): existing order pins kept (now with `contactName = null`); new — profile name beats
  username beats contact name; the reported repro (no name, no username → the contact name, never the number or aci);
  trimming; blank contact name absent; the exhaustive 8-row presence table of (name, username, contactName) with and
  without a number (AC2); `ContactProfile.title` reads the new field and `toString` stays flags-only.
- `MsgrMigrationsTest` (:core): contiguous, CONTACT_NAME last, its exact statement, no older migration mentions
  `contact_name` (after the merge with main: 1..15, 0014 = CONTACT_AVATAR_IDENTITY, 0015 = CONTACT_NAME).
- `ProfileSyncTest` (:core): call site updated, behaviour unchanged.
- `ContactNamesTest` (:app JVM, new): own-number join, national-format book number joins the E.164 match, a match
  without a named number gets null (never another contact's name), blank names absent / first named card wins,
  non-normalizable numbers dropped, flags-only toString.
- `FindContactsUiStateTest` (:app JVM): a match titled by its address-book name shows it over the number.
- `ProfileDaoTest` (instrumented): the chain end to end through msgr.db with retitles; the reported repro
  (`aContactAddedFromDeviceContactsIsTitledByTheirContactName`: batch with names → new and existing conversations
  titled by the book name, column round-trips); a later run without a name clears it; the name survives a reopen;
  the one-write batch pin now also carries a name that loses to a username.
- `ChatListScreenTest` (instrumented): a contact known only by the book name is listed by it (not the aci or number),
  and the conversation opened from that row is headed by it. Text presence only — no layout change, no geometry.
- `FindContactsScreenTest` (instrumented): the match row shows the book name with the number beneath.

## Commands and results

All runs go through the canonical lifecycle runner
(`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <forge> --cwd <worktree> --mode read --phase <phase> --timeout <s> --resource build|device -- <command>`).

Device runs used the Gradle managed device the gate uses (`mediumPhoneApi35`: Android 15, API 35, headless), on a
macOS Apple-silicon host, with the lifecycle's `--resource device`.

### 1. Pre-fix — RED (phase `msgr-2-11-prefix-red`)

The new signature, tests and storage in place, with the title rule reduced to the pre-fix chain — a seam that
drops the contact-name slot: `listOf(name, username, e164, contactName.takeIf { false })`, i.e. name → username →
number → aci exactly as shipped by MSGR-2.8. Restored immediately after the run.

```
./gradlew --continue :core:test --tests app.msgr.core.profile.ContactTitleTest :app:testDebugUnitTest --tests app.msgr.android.ui.contacts.FindContactsUiStateTest :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ProfileDaoTest,app.msgr.android.ChatListScreenTest --console=plain
```

Result: `BUILD FAILED`, Gradle exit 1.

| Suite | Result |
| --- | --- |
| ContactTitleTest | 7 run, 5 failed — every new case; each `expected: <Ada Lovelace> but was: <+15555550100>` (e.g. the presence table's `name=false username=false contactName=true` row). The 2 pre-existing order pins passed. |
| FindContactsUiStateTest | 6 run, 1 failed — the new address-book-name match case. |
| ProfileDaoTest (device) | 11 run, 3 failed: `aContactAddedFromDeviceContactsIsTitledByTheirContactName` — `titles expected:<{…=Ada Lovelace, …=Charles Babbage}> but was:<{…=+15555550100, …=+15555550101}>`; `aContactsTitleFollowsNameThenUsernameThenContactName…` — `title with a contact name expected:<Ada (book)> but was:<+15555550100>`; `aContactNameSurvivesAReopen` — `title expected:<Ada Lovelace> but was:<+15555550100>`. `aLaterRunWithoutAContactNameClearsTheOldOne` passed (a control: its expected title is the number either way) and the existing MSGR-2.8/11.24 tests passed. |
| ChatListScreenTest (device) | 11 run, 1 failed — `aContactKnownOnlyByTheirAddressBookNameIsListedAndHeadedByIt`: `ComposeTimeoutException: Condition still not satisfied after 10000 ms` waiting for the row to read "Ada Lovelace". |

The reported symptom is reproduced: a contact known only through the address book is titled by the bare number in
msgr.db, the chat list and Find contacts. Against the code as it shipped (before the new parameter existed) the new
tests do not compile at all; the seam is the honest assertion-level red.

### 2. Post-fix (phase `msgr-2-11-postfix`)

```
./gradlew --continue :core:test --tests app.msgr.core.profile.ContactTitleTest --tests app.msgr.core.db.MsgrMigrationsTest --tests app.msgr.core.profile.ProfileSyncTest --tests app.msgr.core.discovery.ContactDiscoveryTest --tests app.msgr.core.discovery.DiscoveryClientTest --tests app.msgr.core.calls.CallHistoryTest :app:testDebugUnitTest --tests app.msgr.android.contacts.ContactNamesTest --tests app.msgr.android.ui.contacts.FindContactsUiStateTest --tests app.msgr.android.contacts.DiscoveryDispatcherTest :core:ktlintCheck :app:ktlintCheck :core:detekt :app:detekt :app:lintDebug :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ProfileDaoTest,app.msgr.android.ChatListScreenTest,app.msgr.android.FindContactsScreenTest,app.msgr.android.ConversationRouteTest --console=plain
```

Result: `BUILD SUCCESSFUL`, Gradle exit 0. ktlint, detekt (core + app, debug + release) and `lintDebug` clean.

| Suite | Passed | What it pins |
| --- | --- | --- |
| ContactTitleTest | 7/7 | the chain (AC1), the presence table (AC2), trimming/blanks, flags-only toString |
| MsgrMigrationsTest | 17/17 | 0014, 1..14 contiguous, nothing older edited |
| ProfileSyncTest | 8/8 | number-only fallback unchanged |
| ContactDiscoveryTest | 7/7 | discovery request bodies stay hashes only (no name reaches the wire) |
| DiscoveryClientTest | 4/4 | discovery wire shapes unchanged |
| CallHistoryTest | 6/6 | call-history title fallback unchanged |
| ContactNamesTest | 6/6 | own-number join, normalization, null for unnamed, flags-only toString |
| FindContactsUiStateTest | 6/6 | Find contacts shows the recorded title |
| DiscoveryDispatcherTest | 2/2 | the paced run's own thread (MSGR-11.24) |
| ProfileDaoTest (device) | 11/11 | storage, retitle, the repro, one write per batch |
| ChatListScreenTest (device) | 11/11 | row and conversation header read the address-book name |
| FindContactsScreenTest (device) | 13/13 | match row shows the name with the number beneath |
| ConversationRouteTest (device) | 2/2 | conversation route unchanged |

Artifacts: `core/build/test-results/test/*.xml`, `app/build/test-results/testDebugUnitTest/*.xml`,
`app/build/outputs/androidTest-results/managedDevice/debug/mediumPhoneApi35/`.

Static check: `rg -in '"unknown"|>unknown<|unknown contact' app/src/main core/src/main` — one hit, a code comment in
`AttachmentUploader.kt` about an unknown size; no rendered title.

### 3. The gate

The full `./gradlew build check` is the lane's own Gate step and was not run here. The manual MSGR-2.11 step in
docs/manual-tests.md (a real address book and the permission dialog) is outstanding and is recorded in the PR.
