#!/usr/bin/env bash
# Signal pin for the detekt gate (AGENTS.md): ForbiddenMethodCall silently no-ops without type resolution, so a
# green `./gradlew detekt` alone proves nothing. Compile the committed bad fixture (config/detekt/fixtures/bad/)
# into :app's debug source set and REQUIRE detekt to fail naming it. Exit 0 = the gate is honest.
set -u
cd "$(dirname "$0")/../.."
log=$(mktemp)
./gradlew detekt -PdetektFixtures=true --console=plain >"$log" 2>&1
status=$?
cat "$log"
if [ "$status" -eq 0 ]; then echo "ERROR: detekt passed with the bad fixture compiled in"; exit 1; fi
grep -E "BadLogUsage\.kt:[0-9]+" "$log" | grep -q ForbiddenMethodCall \
  || { echo "ERROR: detekt failed, but not on BadLogUsage.kt ForbiddenMethodCall"; exit 1; }
echo "OK: detekt fails on the fixture, naming file and line"
