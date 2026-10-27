# MSGR-11.58-ANDROID — implementation evidence

Ticket: one review nit left from MSGR-3.16-ANDROID (the typing row's shimmer). Acceptance: the nit is addressed in
the diff or declined with a reason, the gate passes, and nothing beyond the nit changes. The nit is addressed; nothing
is declined.

## The nit and what changed

| # | Nit | Change |
| --- | --- | --- |
| 1 | `TypingIndicator.kt:138` — the shimmer built a new gradient `Brush` (and with it a new shader) on every frame: `Modifier.shimmer` read `clock.elapsedMs()` inside its `drawWithContent` lambda and called `Brush.horizontalGradient(…, startX = span.startX, endX = span.endX)` there, so every frame of the infinite transition allocated both | `Modifier.shimmer` uses `drawWithCache`. The cache block builds ONE `Brush.horizontalGradient` per layout size with the same five stops, in band-local coordinates (`startX = 0f`, `endX = TYPING_SHIMMER_SIZE * size.width` — the band's width depends only on the text's width; the clock only moves it). `onDrawWithContent` still reads the clock (the draw-phase-only invalidation is intended and kept), computes the span through the unchanged `TypingMotion.shimmerFraction`/`shimmerSpan`, and draws the cached brush under `translate(left = span.startX)` over `Offset(-span.startX, 0f)` + `size`, `BlendMode.SrcIn` as before. One `Brush` instance also lets Compose's `ShaderBrush` reuse its shader for an unchanged size |

The stored nit text (ticket task and the board's draft) is cut off mid-sentence after "…re-run on every frame of the
infinite transition for"; the full sentence is on MSGR-3.16-ANDROID's PR review thread. The stored prefix names the
defect (a new Brush and shader every frame) completely; the PR thread should be checked for any further expectation
before shipping.

### Why the pixels are unchanged

The old gradient ran from `span.startX` to `span.endX` in the text's coordinates; the new one runs from 0 to the band
width in a space translated by `span.startX` — the same placement. Outside that range a linear gradient clamps to its
end stops (the default `TileMode.Clamp`), and both end stops (`0f` and `1f`) are `typingShimmerBase`, exactly as
before, so the area outside the band is the base color in both versions. The drawn rectangle still covers exactly the
text's bounds (`-span.startX` in translated space = 0 in the text's), and `SrcIn` still limits the paint to the
glyphs.

Unchanged: `TypingMotion` (all math), `TypingDot`, `rememberTypingClock`, `rememberMotionEnabled`, `TypingRow`,
`ConversationTags`, and the offscreen compositing layer.

Files: `app/src/main/kotlin/app/msgr/android/ui/conversation/TypingIndicator.kt`, `CLAUDE.md` (evidence index),
this file.

## Fix-cause signal

A per-frame allocation is not observable through any existing seam, and adding an allocation-counting seam to
production code would itself change behavior beyond the nit (AC2). So there is no runnable pre-fix red. The signal is
the pre-fix source itself: `Brush.horizontalGradient(…)` constructed inside the `drawWithContent` lambda that re-runs
on every clock frame (base `TypingIndicator.kt` lines 135-146). The fix is applied on that reading; the proofs below
are behavior-preservation proofs, not a red/green pair.

## Tests

No test was added or changed. The existing suites pin the observable behavior at the right boundaries:

| Test | Layer | Pins |
| --- | --- | --- |
| `TypingAnimationTest` | :app JVM | shimmer offset at 0/900/1800 ms, -1.5 x width start, band width, dot peaks 150 ms apart, 1200 ms period (the math the new draw still calls) |
| `ConversationTypingTest` | instrumented | description/live region/hidden dots, measured dot peaks and period, stillness at scale 0, no frame work once typing stops |

## Commands and results

Every command goes through
`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode read --phase <phase> --timeout <s> --resource <build|device> -- <command>`.

1. Phase `postfix-jvm` (`--resource build`):
   `./gradlew :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:testDebugUnitTest --tests app.msgr.android.ui.conversation.TypingAnimationTest`.
   Result: see the implementer's report for this round.

The instrumented `ConversationTypingTest` and the full gate `./gradlew build check` are the lane's Gate/Acceptance
steps and were not run in the Implement phase.
