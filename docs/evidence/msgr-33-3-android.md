# MSGR-33.3-ANDROID — disband a group from Group info

Host: macOS, JDK 17, Gradle 8.11.1 wrapper. Every command ran from the worktree through the lane's
`test_lifecycle.py run …` wrapper.

## What changed

- **Rule** — `GroupInfoState.canDisband` = an admin of an active group (`GroupInfoRules.state`).
- **Wire** — `GroupClient.disband`: DELETE /groups/{id}; 2xx → Done, 403 → NotAllowed, 404 → NotFound after
  `onGroupGone` (MSGR-33.13's wipe), no answer → NetworkUnavailable. Contract proposal contracts/msgr-33-3-android.yaml.
- **Order** — `groups/GroupDisband`: record + active roster read first; a non-admin refused with no request; DELETE;
  any failure returned with nothing sent or wiped; after the 204 one `Content.GroupDisband` 1:1 to every roster aci
  (own aci included); then the one `GroupWiper`, even after a lost 1:1 leg (the relay already deleted the group).
- **Own devices** — `MessageSender.sendToSelf` sends a groupDisband to the own siblings unwrapped (never a sentSync),
  through the existing sibling fan-out (SelfSync's device list, MSGR-11.31's unserved cache).
- **UI** — `GroupDisbandSection.kt`: `DisbandButton` (below "Leave group", admins only), its dialog with progress,
  `DisbandErrorDialog` with two distinct messages; `DisbandOutcomes.error` maps the outcome; `GroupInfoRoute` returns
  to the chat list on Done/NotFound.

## Signal before the diff (pre-fix and mutant reds)

The new API (`canDisband`, `GroupClient.disband`, `GroupDisband`) does not exist before the change, so the new tests
cannot compile against the pre-change tree — that compile failure is their pre-fix red. Each behaviour is additionally
pinned by a mutant that compiles and goes red:

| Mutant | Command | Red |
| --- | --- | --- |
| `canDisband = active` (i.e. gated like canLeave) | `./gradlew :core:test --tests …GroupPermissionsStateTest` | `canDisband is true only for an admin of an active group` — GroupPermissionsStateTest.kt:126 (the member case) |
| no groupDisband to the own siblings (`sendToSelf` branch disabled) | `./gradlew :core:test --tests …GroupDisbandSendTest` | `a 204 sends one vector-shaped groupDisband …` — GroupDisbandSendTest.kt:134 (devices addressed: A2 missing) |
| wipe moved before the fan-out | same | same test — GroupDisbandSendTest.kt:140 ("the wipe comes after every document") |

Each mutant was reverted before the green runs below.

## Results

- `./gradlew :core:test --tests 'app.msgr.core.groups.*' :app:testDebugUnitTest --tests …GroupDisbandWipeTest
  --tests …GroupWipeTest --tests …DisbandOutcomesTest :app:compileDebugAndroidTestKotlin` — BUILD SUCCESSFUL: every
  core groups test green (GroupDisbandSendTest's six cases, GroupPermissionsStateTest, and the MSGR-33.13
  GroupDisbandTest, GroupOwnDevicesTest/GroupOwnDeviceCacheTest and GroupMessagingTest regressions), the app real-DAO
  GroupDisbandWipeTest (204 / 403 / no answer), GroupWipeTest and DisbandOutcomesTest green, GroupDisbandScreenTest
  compiled.
- GroupDisbandSendTest's 204 case asserts every addressed item is an ordinary `ciphertext` envelope (each session was
  answered once from the far side first), the documents are exactly
  `{"groupId":"<id>","kind":"groupDisband","timestamp":1800000000000,"v":1}`, and B.1, B.2, C.1 and A.2 each answer
  `GroupWiped` through their production receive path.
- `./gradlew --continue :core:detekt :app:detekt :core:ktlintCheck :app:ktlintCheck :app:lintDebug
  :core:compileTestKotlin :app:compileDebugUnitTestKotlin` — exit 0 (after suppressing detekt LongParameterList on
  GroupRuntime's constructor, with its reason, as the class already does for TooManyFunctions).
- The instrumented GroupDisbandScreenTest (AC1/AC2 and the two AC4 messages) runs in the gate's `instrumented` phase on
  the mediumPhoneApi35 managed device; it was compiled, not run, in this implementation step.

## Not claimed

The live cross-device disband needs MSGR-33.1-SERVER's DELETE route on the relay; it is the pending step
"MSGR-33.3-ANDROID — Disband a group across devices" in docs/manual-tests.md.
