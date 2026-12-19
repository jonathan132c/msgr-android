# MSGR-11.281-ANDROID — the three MSGR-31.11 review nits

Docs and one test comment only: no Kotlin, no `scripts/ci/ui-policy.json`, no behaviour change.

## Code facts the corrected text rests on

- `ShellCameraWiring.kt:79-83`: for Stories the camera's picker button navigates `storyComposeRoute(StoryComposeTab.Photo)`
  with `popUpTo(MsgrRoutes.CAMERA) { inclusive = true }`, so the composer REPLACES the camera.
- `StoryComposeRoute.kt:77-80`: the picker's result is `if (uri != null) state.pickPhoto(...)`; a cancelled pick
  (`uri == null`) does nothing and the composer stays open. `:90` is the `ImageOnly` request; `:92-94` launches it only
  when `captureId == null && state.tab == StoryComposeTab.Photo`.
- `ShellStoriesWiring.kt:48`: `onMyStory` navigates `storyComposeRoute(StoryComposeTab.Text)`, so no picker launches.
  `:74`: the composer's `onClose` is `popBackStack()`, which lands on Stories.

## Nit 1 — manual step 5 and two sibling sentences were wrong

Claim fixed: the picker is "photos and videos" and "Cancel the picker: A lands on Stories", and "Close/cancel and Post
both land on the Stories tab".

Decision: **fixed.** docs/manual-tests.md MSGR-31.11 step 5 now names the Photo tab's ImageOnly picker, says a cancelled
pick leaves A on the composer's Photo tab with no camera beneath, and that Close then lands on Stories (pick-and-post
landing on Stories is unchanged, and correct). The same "Close/cancel" wording is corrected in CLAUDE.md (MSGR-31.11
section) and docs/evidence/msgr-31-11-android.md Decision 3. The rejected-alternative sentence ("cancel returns to it")
is about the other design and stays.

Existing behavioural proof of the corrected claim (re-executed in the run below, it is selected as
`CameraStoriesPickerTest`): `theStoriesCamerasPickerButtonOpensTheStoryComposersPickerInPlaceOfTheCamera` asserts the
ImageOnly request, the route sequence STORIES, CAMERA, STORY_COMPOSE with STORIES beneath, and that a cancelled pick
leaves STORY_COMPOSE open. The real system photo picker stays a pending manual step.

## Nit 2 — the My story card does not open a picker

Claim fixed: "The My story card (`onMyStory`) still opens the composer's picker directly."

Decision: **fixed.** The card opens the New story composer on its Text tab (`ShellStoriesWiring.kt:48`); no picker
launches (`StoryComposeRoute.kt:92-94`). Corrected in CLAUDE.md and docs/evidence/msgr-31-11-android.md Decision 1; this
now matches CLAUDE.md's own later sentence about the card.

## Nit 3 — the camera send-path rule covers the whole Camera family, and no instrumented run on the final selection

Part A, the rule is wider than the four files need.
Decision: **declined, reason written where the nit applies.** The comment is in test/test_ui_camera_policy.py (the
`CameraPolicyTest` docstring and above `test_the_camera_send_path_drops_no_class_the_camera_family_selects`), because
ui-policy.json is JSON and `inventory()` refuses unknown top-level keys, so it can hold no comment. Repair rounds 14 and
17 found every narrowing dropped suites that drive these four files directly, so for them the rule equals Camera*, and
the pin turns red by name if an edit narrows it. No assertion changed, no test added, ui-policy.json is byte-identical.
Considered alternative: deleting the redundant rule would select the same set, but it edits an instrumented `paths`
entry and adds a gate-selection change this ticket does not need.

Part B, no instrumented run on the final selection.
Decision: **fixed by running it**, on the clean tree before any edit (head 2dfd07b, dirty false), through the gate's own
wrapper with only `--base 8f75ddb` (the first parent of 2dfd07b, so the selection is MSGR-31.11's):

```
python3 .claude/hooks/test_lifecycle.py run --workspace <WT> --cwd <WT> --mode read --phase msgr-31-11-final-plan --timeout 600 --resource device -- python3 scripts/ci/ui-tests.py --mode focused --base 8f75ddb --plan-only --receipt build/ui-selection-31-11-final-plan.json
python3 .claude/hooks/test_lifecycle.py run --workspace <WT> --cwd <WT> --mode read --phase msgr-31-11-final-instrumented --timeout 7200 --resource device -- python3 scripts/ci/ui-tests.py --mode focused --base 8f75ddb --receipt build/ui-selection-31-11-final.json -- ./gradlew mediumPhoneApi35DebugAndroidTest --console=plain
```

Results (receipt build/ui-selection-31-11-final.json): `base` 8f75ddb13c10aa362e7fcbfc9ec3067852338311, `head`
2dfd07bdc3325305248da49a024846c298fc02fb, `dirty` false, `complete` true, `exitCode` 0, `executionState` completed,
114 selected classes (the plan-only receipt has the same policySha256, 082e83d0…, and the same 114). Gradle:
`mediumPhoneApi35 Tests 521/521 completed. (0 skipped) (0 failed)`, `force_stop_relaunch: green
(build/force-stop-relaunch.json)`, `BUILD SUCCESSFUL in 12m 49s` (`:app:forceStopRelaunch` ran as the finalizer).

## Signal and pre-fix red

No executable red exists for documentation text or a comment, so no test was added (rubrics/fix-cause.md: a test that
passes before the fix pins nothing). The signal is the stale-text search, run on the clean tree and again after the edits:

| command | before | after |
| --- | --- | --- |
| `rg -n 'picker directly' CLAUDE.md docs/evidence/msgr-31-11-android.md` | 2 hits | 0 |
| `rg -n 'photos and$' docs/manual-tests.md` | 1 hit (line 1925) | 0 |
| `rg -n 'Cancel the picker: A lands on Stories' docs/manual-tests.md` | 1 hit (line 1927) | 0 |
| `rg -n 'Close/cancel' CLAUDE.md docs/evidence/msgr-31-11-android.md` | 2 hits | 0 |

Policy pins, unchanged assertions: `python3 test/test_ui_camera_policy.py` (through the lifecycle wrapper) printed
`Ran 4 tests ... OK` after the comment-only change.

Also corrected: docs/evidence/msgr-31-11-android.md Status said the instrumented result "on this tree is recorded in
repair round 13", which ran an earlier, narrower selection; it now points here. No repair-round entry was touched.

## Still pending

The 31.11 real-device steps (the real system photo picker, a second phone seeing the story, TalkBack, the artboard
comparison) stay pending in docs/manual-tests.md; no local check establishes them.
