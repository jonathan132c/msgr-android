#!/usr/bin/env bash
set -u
./gradlew connectedDebugAndroidTest --console=plain -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.PrivacyScreenTest,app.msgr.android.LinkPreviewRoundTripTest
result=$?
if [ "$result" -ne 0 ]; then
  mkdir -p app/build/reports/androidTests
  adb exec-out run-as app.msgr.android cat files/preview-failure.png > app/build/reports/androidTests/preview-failure.png || true
fi
exit "$result"
