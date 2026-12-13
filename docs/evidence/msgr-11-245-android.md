# MSGR-11.245-ANDROID — implementation evidence

Fast follow: one review nit from MSGR-34.5-ANDROID, addressed (not declined).

## Nit and cause

`ChatTimeFormatter` built its month-date labels with `DateTimeFormatter.ofPattern("MMM d", locale)` on the default
`Locale.UK`. en-GB's CLDR data spells September "Sept", so a September chat read "Sept 9" while every other month read
as three letters ("Dec 3"). The MSGR-34.5 evidence note (docs/evidence/msgr-34-5-android.md) recorded this and the
ticket only pinned December.

## Decision

The month text now comes from a fixed three-letter table, not from locale data: `appendText(MONTH_OF_YEAR, SHORT_MONTHS)`
on a `DateTimeFormatterBuilder`, followed by the unchanged `" d"` / `" d, yyyy"` pattern letters. Rejected:
`Locale.ENGLISH`/`Locale.US`. That would still read two separate datasets (the JDK's CLDR in JVM tests, Android's ICU on
devices), which is how "Sept" got past a JVM-only proof. A fixed table makes the JVM test prove the text the device
shows. Cost: the month ignores the injected `locale`; no production caller injects a non-default one
(ChatListRoute, CallsRoute use the default). The weekday still follows the injected locale.

The same formatter renders the Calls tab (CallsRoute), so September dates there change from "Sept" to "Sep" too.
CallsScreenTest derives its expectation from the formatter and is unaffected.

## Change

- `core/.../chatlist/ChatListFormat.kt`: `monthDay` / `monthDayYear` built by `monthFormatter(rest)`; private companion
  `SHORT_MONTHS: Map<Long, String>`; class KDoc states why. `time`, weekday, "Yesterday", `CalendarDays`, the
  constructor signature and the `Locale.UK` default are untouched.
- `core/.../chatlist/ChatListFormatTest.kt`: three tests (September this year, September in a prior year, and a
  twelve-month sweep with one assertion message carrying every actual label).
- docs: this note, a pointer in msgr-34-5-android.md, and CLAUDE.md's chatlist/ entry.

## Pre-fix red (production code unchanged)

`./gradlew --console=plain :core:test --tests=app.msgr.core.chatlist.ChatListFormatTest`, through the lifecycle wrapper
(phase core-unit, worktree cwd): 23 tests, 3 failed, the 20 existing cases green.

- `a date in September reads as the three-letter Sep, not en-GB's Sept`: `a September date this year formatted as Sept 9`
  (expected `Sep 9`).
- `a September date in a prior year reads as Sep with its year`: `Sept 30, 2025` (expected `Sep 30, 2025`).
- `every month of the year reads as its three-letter short form`: `month labels were [Jan 15, Feb 15, Mar 15, Apr 15,
  May 15, Jun 15, Jul 15, Aug 15, Sept 15, Oct 15, Nov 15, Dec 1]` — only September differs, the other eleven months
  were already correct and stay pinned as no-change checks.

## Post-fix results

- `:core:test --tests ...ChatListFormatTest --tests ...CalendarDaysTest`: BUILD SUCCESSFUL (23 + CalendarDaysTest,
  0 failures).
- `:core:detekt :core:ktlintCheck :core:compileTestKotlin`: clean (a first detekt MaxLineLength and a ktlint
  function-signature finding in the new KDoc/function were fixed).
- Not run: the instrumented phase is not selected (core/src/main and core/src/test are not among its `paths`).
  ChatListTimeColumnTest ("Dec 3", "Dec 6, 2025") renders identically through the fixed table, but no September case ran
  on a device; equivalence is by construction (no platform month data is read).
- Full lane gate: run by the workflow's Gate phase.
