---
name: quality-gate
description: Use when checking that a change is ready: runs msgr-android's gate as eight phases — `check` (compile, detekt, ktlintCheck, Android lint with warnings as errors, debug + release APKs, no unit tests), the release APK's store-proxy check, the detekt bad-fixture signal pin, the :core / :app debug / :app release JVM unit suites, the unit-coverage floors, and the instrumented tests on a Gradle Managed Device emulator.
---

!`git status --short`

## Phase manifest — declare EXACTLY these rows, in this order, from the repo root

| name | kind | argv | cwd | what it proves |
|---|---|---|---|---|
| `check` | check | `./gradlew build check -x test -x testDebugUnitTest -x testReleaseUnitTest -x unitCoverageReport -x coverageCheck --console=plain --max-workers=2 '-Dorg.gradle.jvmargs=-Xmx4g -Dfile.encoding=UTF-8'` | `.` | compiles both modules; runs `:core:detekt`, `:app:detekt`, `:core:ktlintCheck`, `:app:ktlintCheck`, `:app:lintDebug` (warnings as errors) and the root `uiScheduleCheck`; assembles debug + release. The unit suites and coverage are the phases below |
| `r8-store-proxies` | check | `python3 scripts/gate/r8-store-proxies.py` | `.` | reads the release APK `check` just assembled and REQUIRES every store handed to `dbHopping` (keys/DbHop.kt) to survive R8 as an interface under its own name — debug builds are not minified, so no test sees a release that cannot build its store proxies (2026-10-17..11-01: Messaging.get() threw on every call, no mail was ever fetched) |
| `detekt-fixture` | check | `bash scripts/gate/detekt-fixture.sh` | `.` | runs `./gradlew detekt -PdetektFixtures=true` with the committed bad-Log fixture compiled in and REQUIRES it to fail naming `BadLogUsage.kt:<line>` — the signal pin that the ForbiddenMethodCall rule is live |
| `core-unit` | test | `./gradlew --console=plain :core:test` | `.` | the :core JUnit 5 suite |
| `app-unit` | test | `./gradlew --console=plain :app:testDebugUnitTest` | `.` | the :app JVM suite (`app/src/test`) on the debug variant |
| `app-release-unit` | test | `./gradlew --console=plain :app:testReleaseUnitTest` | `.` | the :app JVM suite on the release variant (`app/src/test` + `app/src/testRelease`) |
| `coverage` | test | `./gradlew --console=plain coverageCheck` | `.` | the combined :core + :app debug unit coverage against `coverage-baseline.json`'s floors (`scripts/ci/coverage.py`); needs `core-unit` and `app-unit` |
| `instrumented` | test | `python3 scripts/ci/ui-tests.py --mode focused --receipt build/ui-selection.json -- ./gradlew mediumPhoneApi35DebugAndroidTest --console=plain` | `.` | boots a headless emulator (Gradle Managed Device, API 35) and runs mandatory smoke/native contracts plus changed-feature UI tests under `app/src/androidTest` — the Compose-screen, FLAG_SECURE, Keystore and network-policy criteria live here |

`check` excludes exactly the unit-test and coverage tasks (`-x`) because the unit suites are their own phases: the lane's narrow gate runs only the unit tests a ticket added or changed (`<phase>-changed` rows, `--tests=<Class>`) and leaves the whole suites to GitHub-hosted CI. Never exclude anything else from `check`.

GitHub-hosted CI (`.github/workflows/claude-quality-gate.yml`) runs every phase except `instrumented`: no UI/instrumented suite runs in CI or nightly. Locally, the lane runs `instrumented` only when the staged change touches its `paths` in `.claude/gate-plan.json` (`suite: "ui"`). `instrumented` is slow (first run downloads the system image; later runs boot in ~1–2 min) — that is the cost of actually executing the UI criteria instead of only compiling them.

## Iterating

While working on one module these are faster, but they are NOT gate phases and the gate always finishes on the manifest above:
- `./gradlew :core:test --tests=<Class>`
- `./gradlew :app:lintDebug`
- `./gradlew detekt ktlintCheck`
- `./gradlew :app:assembleDebug :app:assembleRelease`

Reports: lint `app/build/reports/lint-results-debug.html`; unit tests `core/build/reports/tests/`, `app/build/reports/tests/`; coverage `build/reports/jacoco/unitCoverageReport/`; instrumented `app/build/reports/androidTests/managedDevice/`.

A non-zero exit is red. Fix the reported failure and do not bypass it: never skip a unit-test phase, never widen the lint disable list, never turn off warningsAsErrors, never loosen `config/detekt/detekt.yml`, never `@Suppress` a detekt rule without a comment naming why.

---

The gate is exactly the eight-row manifest above. A red result is fixed, never bypassed.

The committed UI policy uses the merge-base against origin/main plus working changes. Shared, unmapped, deleted or missing-history changes use the full suite. Acceptance proofs remain required. `make gate UI_TEST_MODE=full` is the complete final gate; `make ui-full` runs all instrumentation. The runner and policy are generated from gantry tools/ui-regression; regenerate canonical sources rather than hand-editing copies.
