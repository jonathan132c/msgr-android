# Manual tests

Checks that cannot be automated honestly (they need a real device, a real SMS, or a human reading output). Each
step names the ticket it protects, the exact actions, and the expected observation. A step fails on ANY deviation.

## MSGR-3.2-ANDROID — logcat leak check

Protects: registration must never write the phone number, the verification code, the registration-lock PIN or the
device password to the system log. The structural guarantee is `app.msgr.core.log.Logger` (event names only, no
message parameter), detekt's `ForbiddenMethodCall` ban on `android.util.Log`/`println`/`System.out` outside
`app.msgr.android.log`, and `MsgrHttp` having no interceptor (no `HttpLoggingInterceptor`). This step checks the
running app, including anything a library logs on our behalf.

Preconditions:

- A **real device** (not an emulator), USB debugging on, a **debug** build installed (`./gradlew :app:installDebug`;
  debug is the build whose `MsgrLogger` writes to logcat, so it is the stricter test).
- A server reachable at the build's `MSGR_BASE_URL`, and two numbers you control: one fresh, one that already has a
  registration lock with a PIN you know.
- No stored credential: `adb shell pm clear app.msgr.android`.

Actions:

1. Launch the app, then capture logcat filtered to the app's pid only:
   `adb logcat -c && adb logcat --pid=$(adb shell pidof -s app.msgr.android) | tee msgr-3.2-logcat.txt`
2. On the phone screen pick the country, enter the **fresh** number, tap **Continue** (this requests a code).
3. When the SMS arrives, enter the 6-digit code and tap **Verify**; the app lands on the chat shell.
4. `adb shell pm clear app.msgr.android`, relaunch, and restart the capture from step 1 (the pid changed), appending:
   `adb logcat --pid=$(adb shell pidof -s app.msgr.android) | tee -a msgr-3.2-logcat.txt`
5. Register the **registration-locked** number: enter it, request and enter its code, then on "This number has a
   registration lock" enter a wrong PIN once (expect "Wrong PIN"), then the correct PIN.
6. Stop the capture, then search it for each secret in every form it could take. The device password is never
   shown to you, so search for its shape instead (32 random bytes = 43 base64url characters):
   `grep -n -e '<number as typed>' -e '<E.164 number>' -e '<national digits>' -e '<code>' -e '<PIN>' -e '<wrong PIN>' msgr-3.2-logcat.txt`
   `grep -n -E '[A-Za-z0-9_-]{43}' msgr-3.2-logcat.txt`

Expected observation:

- **No line** of `msgr-3.2-logcat.txt` contains the phone number (as typed, in E.164, or as bare national digits),
  the verification code, either PIN, or the device password. Both `grep`s print nothing and exit 1 (a 43-character
  hit must be explained as something other than the password before the step passes).
- Lines from the app's own tags, if any, are constant event names only (no values).

Record: date, device model + Android version, app commit, and the grep exit code in the PR or release notes.
