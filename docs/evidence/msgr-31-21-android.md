# MSGR-31.21-ANDROID — Camera from a conversation

One camera route, three openers (the chat list, a conversation, Stories). A conversation's review has no "Send to" sheet:
one Send button that delivers the capture to that conversation only. Everything below says what was RUN and what was
NOT; the lane's Gate phase is the only producer of AC5.

## Design of record and what is derived

Read: `subprojects/boards/MSGR/design/msgr/CameraSend.dc.html` (the chat list's review: the 330dp "Send to" section, the
options row 12dp above it, the 14/16/30 padding, 26dp top corners, 50dp radius-17 Send). It draws NO conversation mode and
`Conversation.dc.html` draws no Camera button, so two pieces are DERIVED from existing values and need design confirmation
(docs/manual-tests.md, MSGR-31.21):

- The composer's Camera control: the attach button's 44dp / 15dp neutral-fade `ComposerButton`, the chat list's camera
  glyph, between the field and the mic, shown while the draft is blank and no edit is open.
- The conversation review's panel: the sheet's own section geometry minus title, search and list. `CameraSendDimens.directBarHeight`
  = `sheetTop + sendHeight + sheetBottom` = 94dp, the same 26dp top corners and theme background, the same Send. The capture
  area ends where the panel starts; the options row stays 12dp above it.

No literal dp or colour was added to a composable; the one new value lives in `ui/theme/CameraSendDimens.kt`.

## Decisions

- `destination` is a QUERY argument with a default (`chats`): a path segment (`chats/camera/{destination}`) could collide
  with `chats/{conversationId}/contact|timer|group|safety-number`, and a plain `navigate("chats/camera")` stays valid.
- The route constants keep their names, so `FULL_SCREEN_ROUTES`, `EDGE_TO_EDGE_ROUTES`, ShellTabBar and every
  `popBackStack(MsgrRoutes.CAMERA, inclusive = true)` caller keep matching by the same string. MsgrNavHost.kt got a
  two-constant edit only (523 lines, unchanged size class).
- An unparseable token is refused loudly (`camera_destination_invalid`, event name only, then the camera pops). A reviewer
  may prefer a crash; either way there is no quiet fall back to the sheet.
- The conversation row is read by the review itself (`rememberDirectChat`), not handed over the route, so a route argument
  never carries a conversation title or a recipient. Contacts, targets and the Stories switch are not read in this mode.
- `SendSheetRules.conversationPlan` is the ONE rule for a conversation-entry send: `story = false`, `chats = [row]`, no
  contacts; `CaptureSendPlan`'s view-once-with-story guard can therefore never fire from it.
- Stories' camera passes `stories` and is otherwise unchanged (today's full sheet, pop back to Stories). The next piece
  must reuse this route.

## Commands run in the ticket worktree (through the kit's test lifecycle wrapper)

| What | Command | Result |
| --- | --- | --- |
| :core compile | `./gradlew -q :core:compileKotlin` | green |
| :core tests | `./gradlew :core:test --tests=app.msgr.core.camera.CameraDestinationTest --tests=app.msgr.core.camera.SendSheetRulesTest --tests=app.msgr.core.messaging.CaptureSendConversationTest` | BUILD SUCCESSFUL |
| :app JVM tests | `./gradlew :app:testDebugUnitTest --tests=app.msgr.android.ui.camera.CameraSendStateTest --tests=app.msgr.android.ui.nav.CameraRouteArgsTest` | green after fixing a JUnit4 argument order in CameraRouteArgsTest (first run: 1 failed, that test's own assertNull message order) |
| androidTest compile | `./gradlew :app:compileDebugAndroidTestKotlin` | green |
| lint + test compile | `./gradlew :app:detekt :core:detekt :app:ktlintCheck :core:ktlintCheck :app:lintDebug :app:compileDebugAndroidTestKotlin :app:compileDebugUnitTestKotlin` | BUILD SUCCESSFUL, after fixing findings (detekt long-parameter/line-length, ktlint import order and body expressions, lint ModifierParameter) |

Source size: the largest touched files are ConversationScreenTest.kt (677), CameraReviewScreen.kt (524), MsgrNavHost.kt (527),
ConversationRoute.kt (561): warnings at most, none over the 700/800 failure line.

## NOT run here (honest gaps)

- The instrumented classes (CameraConversationReviewScreenTest, CameraConversationSendFlowTest, CameraNavigationTest,
  CameraChatListEntryTest, ConversationScreenTest additions) COMPILE but were not executed on the managed device in the
  implement step; the lane's `instrumented` gate phase (`scripts/ci/ui-tests.py --mode focused`) is their producer. Nothing
  about their pass is claimed.
- The base-green receipt for CameraChatListEntryTest (run on eeca2fd before the change) and the per-test mutant reds
  (conversation wiring sending `ChatList`; review ignoring `direct`; onSent popping to CHATS; conversationPlan returning
  every chat; `stories` parsed as ChatList; the composer button wired to a no-op) were NOT recorded. They are the follow-up
  receipts to take on the device before relying on those tests; until then those tests are unproven against a mutant.
- `build/ui-selection.json` will list `:core`, MsgrNavHost.kt, ShellChatWiring.kt and ShellStoriesWiring.kt as
  unmapped-or-shared coverage gaps (only ShellCameraWiring.kt was mapped to `Camera*`). That is reported, not hidden: the
  full UI suite stays pending for the nightly.
- Real phone, TalkBack and the artboard comparison of the two derived pieces: docs/manual-tests.md (pending).

## Files

Production: core `camera/CameraDestination.kt` (new), `camera/SendSheetRules.kt`; app `ui/nav/MsgrNavHost.kt` (two
constants), `ShellCameraWiring.kt`, `ShellChatWiring.kt`, `ShellStoriesWiring.kt`; `ui/camera/CameraDirectSend.kt` (new),
`CameraReviewScreen.kt`, `CameraSendState.kt`, `CameraTags.kt`; `ui/theme/CameraSendDimens.kt`; `ui/conversation/Composer.kt`,
`ConversationUiState.kt`, `ConversationRoute.kt`, `ConversationTags.kt`; strings `conversation_open_camera`,
`camera_send_direct`; `scripts/ci/ui-policy.json`.
Tests: core CameraDestinationTest, SendSheetRulesTest, CaptureSendConversationTest; app JVM CameraSendStateTest,
CameraRouteArgsTest; instrumented as above plus `CameraTestSupport.openCameraFromConversation` and the test-only
`ShareRelay.failUploadUrl`.
