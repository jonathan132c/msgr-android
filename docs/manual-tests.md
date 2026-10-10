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

## MSGR-3.8-ANDROID — app lock and screenshot block

Protects: with **App lock** on, no chat content is visible after the app has been in the background for more than
30 s until the device owner authenticates (BiometricPrompt, biometric or device credential); with **Block
screenshots** on, the system cannot capture the chat list. The automated tests pin the rule with a fake clock
(`AppLockTest`), the flag on an emulator window (`PrivacyFlagSecureTest`) and the lock view replacing the shell, but
not the real system prompt, the real background timing or the system screenshot service — this step does.

Preconditions:

- A **real device** (not an emulator) with a screen lock (PIN, pattern or password) set, and ideally a fingerprint or
  face enrolled; a **debug** build installed (`./gradlew :app:installDebug`); a registered account, so the app opens
  on the chat list.
- A stopwatch.

Actions:

1. Open **Settings → Privacy**. Turn **App lock** on; the biometric/device-credential prompt appears — authenticate.
   The switch reads on.
2. Press **Home** to background the app. Start the stopwatch and wait **31 s** (no less).
3. Tap the msgr icon to foreground it, watching the screen from the first frame.
4. Authenticate. Go to **Settings → Privacy** and turn **Block screenshots** on, then tap the **Chats** tab.
5. On the chat list, attempt a system screenshot (Power + Volume down).
6. Repeat steps 2-3 after force-stopping the app while it is backgrounded (`adb shell am kill app.msgr.android`), to
   check the cold-start lock.

Expected observation:

- At step 3 (and step 6) the biometric/device-credential prompt — over the "msgr is locked" view — appears **before
  any chat content is visible**: no chat title, preview or tab bar is shown at any point before authenticating. A
  cancelled prompt leaves the lock view with its **Unlock** button.
- At step 5 the system **refuses the screenshot** (a "Can't take screenshot" toast/notice, or a black image depending
  on the OEM) and **no image of the chat list is saved** to the gallery.

Record: date, device model + Android version, app commit, and the outcome of each expected observation in the PR or
release notes.
