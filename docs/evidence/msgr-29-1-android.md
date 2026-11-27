# MSGR-29.1-ANDROID — a photo as a conversation's chat background

Every command ran from this worktree through the kit's queue wrapper
(`test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode read --phase <name> --resource build`).
JVM: JDK 17 toolchain, no emulator. Device: Gradle managed device `mediumPhoneApi35` (the gate's UI run).

## Decisions

- Storage: the re-encoded JPEG sits in msgr.db (migration 0021 `conversation_backgrounds`), so the chosen photo is
  only ever on disk inside SQLCipher. Bounded by `ChatBackgroundStore.MAX_IMAGE_BYTES` (1 MiB, half of Android's
  2 MiB CursorWindow); `ChatBackgroundImage` downsamples to ≤1600 px and re-encodes at JPEG 85 after ImageSanitizer's
  upright, metadata-free pass, so a picked photo is far below it. Not archived by secure backups (BackupArchive's
  record set never names the table) and deleted with its conversation (`ConversationDao.delete` → `dropBackground`).
- Background long-press vs bubble long-press: the bubble's `detectBubbleLongPress` runs on the Initial pass and
  now claims each press it watches (`BubblePresses`); the list container's `backgroundLongPress` runs on the Main pass,
  after every child, and ignores a claimed or consumed press — so one gesture can never open both. Acceptance round 1
  found the claim on the full-width row (MSGR-5.6), which left almost no background in a full chat; the long-press now
  sits on an inner wrapper around the bubble and its reaction chips (`ConversationTags.bubble(id)`), so the background
  is the space beside a bubble, between and above rows, and the bubbleless system rows (timer change, call,
  safety-number notice). The row keeps its tag and its "Message options" accessibility action. (Measured on mediumPhoneApi35: a short chat's rows
  sit at the top of the list, so its empty band is below them; the test picks the larger measured band.)
- Picker: `ActivityResultContracts.PickVisualMedia` with `ImageOnly` (no permission, no manifest change). Tests answer
  it through `LocalActivityResultRegistryOwner`, the seam `rememberLauncherForActivityResult` reads; production has
  no test-only seam.
- Header: a third 44dp button (three dots). The timer subtitle is now one line with an ellipsis, so the narrower
  name block cannot wrap it out of the 56dp header on a 320dp phone.
- Legibility (task 5): bubbles (with their times), the header and the composer already draw on opaque `MsgrColors`
  surfaces; the photo is drawn only inside the list's area, under the rows. No alpha was introduced.

## Pre-change reds

- :core — with the updated MsgrMigrationsTest/SchemaMigratorTest and the new contract tests but before migration
  0021 existed, `./gradlew :core:test --tests 'app.msgr.core.db.*' --console=plain -q` failed to compile:
  `MsgrMigrationsTest.kt:82:37 Unresolved reference 'CONVERSATION_BACKGROUNDS'` (red).
- :app — ConversationBackgroundRouteTest, SqlChatBackgroundStoreContractTest and ChatBackgroundImageTest name tags,
  types and the `MsgrDb.backgrounds` store that do not exist before the change (`ConversationTags.BACKGROUND_AREA`,
  `OVERFLOW_BUTTON`, `CHAT_BACKGROUND`, `BACKGROUND_OPTIONS`, `SqlChatBackgroundStore`, `ChatBackgroundImage`):
  against the pre-change code they do not compile, i.e. red — before the change no overflow button, no background
  option and no background node exist on the conversation screen.

## Post-change results

- `./gradlew :core:test --tests 'app.msgr.core.db.*' --tests 'app.msgr.core.conversation.*' --console=plain -q` —
  green (MsgrMigrationsTest incl. the new 0021 test, SchemaMigratorTest, InMemoryChatBackgroundStoreContractTest).
- `./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=`
  `ConversationBackgroundRouteTest,SqlChatBackgroundStoreContractTest,ChatBackgroundImageTest,`
  `ConversationReactionDismissTest,ConversationLinksTest` (resource device) — 28 tests, 26 green, 2 red: both
  ConversationBackgroundRouteTest cases that long-press the background (AC1, AC5-sheet) failed in the TEST's own
  `uncoveredPoint` (`no uncovered band above the messages: Rect(0, 147, 1080, 2200) vs Rect(42, 189, 1038, 344)`): a
  short chat's rows sit at the top of the list, not the bottom as the helper assumed. Every other case — AC2 (measured
  bounds, ImageOnly request, the stored photo's colour), cancel, AC3, AC4, AC5 from the overflow menu, the store
  contract (reopen, 1 MiB, delete with the conversation), the image test, and the bubble-long-press / link / reaction
  regressions — passed.
- After the helper picks the larger measured band (above or below the rows):
  `-Pandroid.testInstrumentationRunnerArguments.class=ConversationBackgroundRouteTest,ConversationScreenTest,`
  `ConversationRetentionTest` — 22 / 22 green (all seven background cases, incl. AC1 both directions and AC5 from the
  sheet; ConversationScreenTest and the scroll/fling ConversationRetentionTest unchanged with the new list-container
  pointer handler).
- Lint: `./gradlew :core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck :app:lintDebug` — first run flagged
  MatchingDeclarationName (BubblePresses moved to its own file) and one MaxLineLength (KDoc shortened); second run's
  only finding was two ktlint function-signature wraps in the new androidTest files (core detekt/ktlint, app detekt
  and `:app:lintDebug` green); after the fix `./gradlew :app:ktlintCheck :app:detekt` — green.

## Acceptance round 1 — a long-press beside a bubble

AC1 now also long-presses the measured empty span beside the "Yes, reading it now." bubble inside its own row
(`besideBubble`) and expects BACKGROUND_OPTIONS and no MESSAGE_MENU; the bubble half presses `bubble(id)`.
ConversationReactionDismissTest and ConversationReactionScaleTest open the menu on `bubble(CALL)` too: the centre of
the full-width row is now background. `./gradlew :app:mediumPhoneApi35DebugAndroidTest -x :app:forceStopRelaunch
-Pandroid.testInstrumentationRunnerArguments.class=ConversationBackgroundRouteTest,ConversationReactionDismissTest,`
`ConversationReactionScaleTest,ConversationLinksTest,ImageViewerTest` — 23 tests, all green. `./gradlew
:app:ktlintCheck :app:detekt` — first run flagged TooManyFunctions on ConversationTags (the new `bubble` builder made
12; suppressed with its reason), then green.

## Pending

The real system photo picker sheet and a true process force-stop + relaunch cannot be driven by these tests; they are
the MSGR-29.1-ANDROID step in docs/manual-tests.md. The narrowPhoneApi35 (320dp) header with its third button was not
run locally.
