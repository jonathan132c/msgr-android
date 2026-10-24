#!/usr/bin/env bash
set -uo pipefail
mkdir -p dispatcher-diagnostic
adb logcat -c
adb logcat -v threadtime > dispatcher-diagnostic/logcat.txt 2>&1 &
log_pid=$!
trap 'kill "$log_pid" 2>/dev/null || true' EXIT
timeout --signal=TERM --kill-after=15s 12m ./gradlew connectedDebugAndroidTest --console=plain \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.PrivacyFlagSecureTest,app.msgr.android.FlagSecureTest,app.msgr.android.FlagSecureRegisteredTest
code=$?
adb shell dumpsys activity processes > dispatcher-diagnostic/processes.txt 2>&1 || true
printf '%s\n' "$code" > dispatcher-diagnostic/exit-code.txt
exit "$code"
