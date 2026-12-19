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

## MSGR-3.4-ANDROID — pre-key upload on registration and refresh on foreground

Protects: the :app triggers around `PreKeyManager`, which unit tests in `:core` cannot reach — the initial upload
right after registration, its retry on the next foreground, and the hourly-throttled refresh on every foreground.

Preconditions: a debug build on a device or emulator, a server at the build's `MSGR_BASE_URL` with MSGR-1.5-SERVER's
`/keys` routes, and access to that server's request log.

Actions:

1. `adb shell pm clear app.msgr.android`, launch, register a number; the app lands on the chat shell.
2. Within a few seconds the server logs one authenticated `PUT /keys` from the new device (100 + 100 one-time keys,
   a signed pre-key and a last-resort Kyber key).
3. Background the app (Home) and foreground it again within the hour: the server logs NO `/keys` request.
4. Retry: `adb shell pm clear app.msgr.android`, then make the server (or a proxy in front of it) answer 503 to
   `/keys` only, register, then lift the block and background/foreground the app: the server logs
   `GET /keys/count` followed by `PUT /keys` (the pending initial upload, retried without overfilling).
5. With the debug build, `adb logcat -s msgr.keys` shows only constant event names (e.g. `prekey_refresh_offline`).

Expected observation: exactly the requests above; no key bytes or base64 strings in logcat.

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
7. With the app locked, remove the device screen lock in system Settings, return to msgr (the lock view now says
   "This device has no screen lock. Set one in your device settings to unlock msgr.", **Unlock** is disabled, and an
   **Open device settings** button is shown), then set a screen lock again and switch back to msgr.
   1. Repeat step 7, but this time tap **Open device settings**: the device's security (or, on OEM builds without
      one, the top-level) settings open. Set a screen lock there and press **Back** to return to msgr.

Expected observation:

- At step 3 (and step 6) the biometric/device-credential prompt — over the "msgr is locked" view — appears **before
  any chat content is visible**: no chat title, preview or tab bar is shown at any point before authenticating. A
  cancelled prompt leaves the lock view with its **Unlock** button.
- If msgr.db fails to open at a cold start (logged as `settings_db_open_failed`), the app holds a **blank surface**
  while it retries the open (about 8 s in total), then shows a **could-not-open message with Try again** (logged as
  `settings_open_gave_up`); Try again restarts the retries. It never shows the shell, chat list or tab bar until App
  lock's value has been read (MSGR-11.15-ANDROID).
- At step 7 (and its sub-step), on returning after setting the screen lock again, **Unlock** is enabled, the **Open
  device settings** button is gone, and the prompt opens — without force-stopping the app.
- On an **API 28-29** device (MSGR-11.15-ANDROID), a Class 2 (weak) biometric — e.g. API 29 face unlock — never
  unlocks: with a fingerprint enrolled the prompt accepts only the fingerprint and offers **Use PIN, pattern or
  password**, which opens the device's confirm-credential screen; with only face unlock (or no biometric) the
  confirm-credential screen opens directly. A correct PIN/pattern/password unlocks; Back leaves the lock view.
- At step 5 the system **refuses the screenshot** (a "Can't take screenshot" toast/notice, or a black image depending
  on the OEM) and **no image of the chat list is saved** to the gallery.
- With **Block screenshots** off, the shell may hold FLAG_SECURE for its first frames, until the setting has been read
  (secure until read, MSGR-11.15-ANDROID); a screenshot a moment after the chat list appears succeeds.

Record: date, device model + Android version, app commit, and the outcome of each expected observation in the PR or
release notes.

## MSGR-11.7-ANDROID — chat-list badges and request banner with TalkBack and large text

Protects: TalkBack announces a chat row's unread and mention badges by meaning ("2 unread messages", "You were
mentioned") rather than a bare number or "@", without losing the row's title and preview; and the message-request
banner grows with the system font size instead of clipping its subtitle. The instrumented tests pin the labels and
the banner bounds (`ChatListScreenTest`, `ChatListBannerTest`), but not what a real TalkBack build speaks — this
step does.

Preconditions: a device or emulator with TalkBack installed; a debug build with at least one conversation that has
unread messages, one with a mention, and one pending message request.

Actions:

1. Turn TalkBack on and open the **Chats** tab. Swipe to the row with unread messages, then to the mention row.
2. Turn TalkBack off. In system Settings → Display → Font size, choose the largest size, and return to the chat list.

Expected observation:

- At step 1 TalkBack reads the row's title and preview, then "N unread messages" (or "You were mentioned"); it never
  reads a lone number or "at".
- At step 2 the request banner is taller than at the default size and both its lines are inside the card; the
  subtitle may end in an ellipsis but is not cut off at the top or bottom.

Record: date, device model + Android version, TalkBack version, app commit, and the outcome of each expected
observation in the PR.

## MSGR-3.7-ANDROID — background wake

Protects: a message sent to a backgrounded app wakes it through FCM (the push carries no content — only
`data["wake"] = "1"`), the app fetches and decrypts the envelope itself (GET /messages) and posts a notification with
the sender and body, without ever writing the body or the envelope guid to the system log. The unit tests pin the
fetch, ack and dedupe rules (`MailboxFetcherTest`, `LiveDeliveryDedupTest`, `WebSocketClientTest`) and the
instrumented test pins the socket upgrade (`LiveDeliveryUpgradeTest`), but not a real FCM delivery, Doze, or what the
platform and Firebase log on our behalf — this step does.

Preconditions:

- Two **real devices** (not emulators; FCM on emulators is unreliable), USB debugging on for device A, a **debug**
  build installed on A (`./gradlew :app:installDebug`; debug is the build whose `MsgrLogger` writes to logcat, so it is
  the stricter test), built with a **real** `app/google-services.json` for the Firebase project the server sends
  through (a build carrying the committed placeholder never receives a push).
- A server at the build's `MSGR_BASE_URL` running MSGR-1.7-SERVER (WebSocket + mailbox) and MSGR-1.8-SERVER (push wake)
  with FCM credentials configured.
- Device A registered as account A, with notifications allowed (accept the prompt on first open of the chat list);
  device B registered as account B, which has already exchanged one message with A (so A shows B's name).
- A stopwatch, and a distinctive message body you have never sent before, e.g. `wake-check-<today's date>`.

Actions:

1. On device A, open msgr, then press **Home** to background it. Wait **40 s** (past the 30 s socket grace, so the
   socket is closed and only a push can deliver).
2. Capture logcat filtered to the app's pid only:
   `adb logcat -c && adb logcat --pid=$(adb shell pidof -s app.msgr.android) | tee msgr-3.7-logcat.txt`
   (if the process was killed in the background, `pidof` prints nothing: start the capture unfiltered with
   `adb logcat | tee msgr-3.7-logcat.txt` and filter by the pid shown in the first msgr line).
3. On device B, send the distinctive body to account A and start the stopwatch.
4. On device A, watch the status bar; stop the stopwatch when the notification appears. Tap it.
5. Repeat steps 1-4 with **Settings → Privacy → App lock** on (authenticate when asked).
6. Stop the capture. Find the envelope guid in the server's log (or its database) for that delivery, then search the
   capture for both secrets:
   `grep -n -e 'wake-check-' -e '<envelope guid>' msgr-3.7-logcat.txt`

Expected observation:

- At step 4 a notification appears **within 10 s** of the send, titled with B's name and showing the body; tapping it
  opens msgr on the conversation with B (after the app-lock prompt, if on).
- At step 5 the notification reads only "msgr" / "New message": no sender, no body.
- The `grep` at step 6 prints nothing and exits 1: logcat contains **neither the message body nor the envelope guid**.
  Lines from the app's own tags, if any, are constant event names only.

Record: date, both device models + Android versions, app commit, server commit, the stopwatch readings, and the grep
exit code in the PR or release notes.

## MSGR-3.11-ANDROID — notification previews setting, lock screen and a real process restart

Protects: **Settings → Privacy → Show message previews in notifications** (on by default) decides whether a
new-message notification shows the conversation title and the text decrypted on the device, or only "msgr" /
"New message"; the lock-screen (public) version is always the generic one; the choice survives the process being
killed. `NotificationPreviewTest` drives the real drain → decrypt → notify path on an emulator (on, off, app lock, an
empty message, a reopened msgr.db, the tap target, a content-free wake push, and — MSGR-11.39 — the Privacy switch
redacting a notification already shown) and reads the posted notification back from the shade, but it cannot look at a real lock screen or kill the process between the toggle and the push — this
step does.

Preconditions: the MSGR-3.7 two-device setup above (a real `google-services.json`, a server with push), device A with
a **secure** screen lock (PIN/pattern) and **Settings → Notifications → Notifications on lock screen** set to show all
content, and a distinctive body, e.g. `preview-check-<today's date>`.

Actions:

1. On device A, open msgr → Settings → Privacy; confirm the previews switch is **on**. Lock the phone. From device B,
   send the body. Look at A's lock screen, then unlock and pull down the shade.
2. On A, leave step 1's notification in the shade and turn the previews switch **off**; pull down the shade and look
   at that notification (MSGR-11.39-ANDROID). Force-stop msgr (`adb shell am force-stop app.msgr.android`, or Settings →
   Apps → msgr → Force stop), so the next push starts a new process. Lock the phone and send the body again from B.
   Look at the lock screen, then unlock, pull down the shade and expand the notification.
3. Tap the notification from step 2.
4. (MSGR-3.18-ANDROID) Back in msgr, turn the previews switch **on** again and do NOT force-stop or restart the
   app. Background it (Home) and lock the phone, send a new body from B, then unlock and pull down the shade.

Expected observation:

- Step 1: the lock screen shows only "msgr" / "New message"; unlocked, the shade shows B's name and the body.
- Step 2: as soon as the switch is off, step 1's notification in the shade shows only "msgr" / "New message" (no
  name, no body, expanded or not), keeps its time, and does not sound or pop up again. After the new push, both the
  lock screen and the unlocked, expanded shade show only "msgr" / "New message" — no name, no body.
- Step 3: msgr opens on the conversation with B (after the app-lock prompt, if on).
- Step 4: the lock screen still shows only "msgr" / "New message"; unlocked, the shade shows B's name and the new
  body — the switch took effect for the next message without a restart. `NotificationPreviewTest`'s
  `previewsToggleTakesEffectForTheNextIncomingMessageWithoutRestart` pins the same on → off → on sequence in one
  process on an emulator; this step is its real-device, real-push counterpart.

Record: date, device models + Android versions, app commit, and the four observations in the PR or release notes.

## MSGR-5.4-ANDROID — voice message

Protects: hold-to-record, playback and the speed label on real audio hardware — what the instrumented tests
cannot drive (they pin the strings, `VoiceSpeedTest` pins the speed cycle and `MessagePreviewTest` the chat-list
line, but no emulator records a real microphone or plays to a real speaker).

Preconditions:

- A **real device** with a working microphone and speaker, a debug build installed (`./gradlew :app:installDebug`),
  registered, with a conversation open to a second registered account (any device) that has exchanged one message.
- The microphone permission not yet granted (Settings → Apps → msgr → Permissions → Microphone → "Ask every time" or
  not allowed), so the first-use prompt is exercised.

Actions:

1. In the conversation, with the message field empty, press and hold **Record voice message** once; accept the
   microphone prompt when it appears and release.
2. Press and hold **Record voice message** again for **3 s** (count it on a stopwatch), speaking while you hold, then
   release.
3. Tap **play** (Play voice message) on the voice note you just sent.
4. Tap the speed label (the "0:03 · 1x" text) on the same bubble.
5. Go back to the chat list and read the conversation's preview line.

Expected observation:

- At step 1 the system asks for microphone access once; nothing is sent from that first, permission-granting press.
- At step 2 the composer shows "Recording · release to send" while held; after release the sent bubble reads
  **"0:03 · 1x"**.
- At step 3 **playback plays**: your recording is heard, and the button turns to pause until it ends.
- At step 4 the speed label cycles to **"1.5x"** (the bubble reads "0:03 · 1.5x"); a further tap gives "2x", then
  "1x" again.
- At step 5 the chat list preview reads **"Voice message · 0:03"**.

Record: date, device model + Android version, app commit, and the stopwatch reading in the PR or release notes.

## MSGR-2.6-ANDROID — safety-number QR scan between two phones, and a key change

Why manual: the instrumented tests drive the "Verify safety number" screen through its scanner callback, never a real
camera, and the key-change test runs on one device. This step proves the real CameraX + ML Kit path reads the other
phone's code (the same Base64 payload iOS must read, docs/safety-number.md) and that a reinstall raises the notice.

Preconditions:

- Two devices with cameras, a debug build of this commit on both, registered as accounts A and B, which have already
  exchanged at least one message each way.
- Camera permission NOT yet granted on device A (Settings → Apps → msgr → Permissions, or a fresh install).

Actions:

1. On both devices open the conversation with the other and tap the name in the header: "Verify safety number" opens.
2. Read the 12 groups aloud: they are identical on both devices.
3. On A tap **Scan**. Deny the camera prompt: A explains that comparing the 60 digits still works, with **Cancel**
   under it. Tap Cancel, then Scan again and allow it (or grant from Settings and return: the viewfinder opens).
4. Point A's camera at B's QR code. Then point it at A's own code on a screenshot-free second screen (or at any other QR
   code, e.g. a URL).
5. On A switch **Mark as verified** on; go back: the check badge shows next to B's name in the header and in the chat
   list.
6. On device B, clear app data (or reinstall) and register account B again; send A a message.
7. On A open the conversation.

Expected observation:

- Step 4: B's code shows "Safety numbers match"; any other code shows "Safety numbers do not match", and the switch
  does not move by itself in either case.
- Step 7: "Your safety number with B has changed" sits just above B's new message, the badge is gone (header and chat
  list), the composer is replaced by "Accept new safety number", and nothing can be sent until it is tapped; after
  tapping it, sending works and the contact is not verified until the numbers are compared again.
- Logcat (debug build) shows only constant event names (`identity_changed`); never digits, payloads or keys.

Record: date, both device models + Android versions, app commit, and the outcome of each step in the PR.

## MSGR-2.8-ANDROID — contacts permission, profile name and discoverability

Why manual: the contacts permission dialog, a real address book and two registered devices exchanging a first
message cannot be driven by the JVM tests (which pin the rules: `DiscoveryPromptTest`, `ContactDiscoveryTest`,
`ProfileSyncTest`, `ProfileKeyShareTest`, `DiscoverabilitySyncTest`) or by an emulator without a SIM.

Preconditions:

- Two **real devices** A and B with debug builds installed (`./gradlew :app:installDebug`), each registered to its own
  number against the same msgr-server, and B's address book holding A's number (any format, e.g. national).
- On B the contacts permission not yet granted (Settings → Apps → msgr → Permissions → Contacts → "Don't allow").

Actions:

1. On B, open the chat list → **New message** → **Find contacts**; **deny** the contacts prompt.
2. On B, force-stop the app, launch it again, receive a message from anyone, and leave it in the background a minute.
3. On B, open **New message** → **Find contacts** again; this time **allow** access, and wait for the run to finish.
4. On A, open **Settings** → **Profile**, enter the name "Ada Test", pick a photo, tap **Save**.
5. On B, tap A's match (or open New message → A's username) and send A a message; on A, reply once.
6. On A, open **Settings** → **Privacy** → **Who can find me by number** → **Nobody**. On B, open **Find contacts**
   again (wait a minute first: discovery is limited to two lookups a minute).

Expected observation:

- At step 1 the screen shows the explanation and an **Allow access** button; the app keeps working.
- At step 2 **no contacts prompt appears** at launch, on the message or in the background.
- At step 3 the prompt appears exactly once; after allowing, A is listed as a match — by the name B's address book
  gives A's number (MSGR-2.11-ANDROID), with the number beneath; by the number alone when the card has no name.
- At step 5 B's chat list shows A as **"Ada Test"** with A's photo in the avatar tile (MSGR-2.14-ANDROID; the
  initials "AT" until the photo has been fetched) once A's first reply (which carries A's profile key) arrives;
  before that B shows A's username, else B's address-book name for A, else the number — never the profile name.
- At step 6 A's Privacy row reads Nobody (only after the server accepted it; offline, a notice says it failed and the
  row is unchanged), and B's new run **no longer lists A**.

Record: date, both device models + Android versions, app commit, and the msgr-server commit in the PR or release notes.

## MSGR-2.11-ANDROID — added contact titled by profile name, then username, then contact name

Why manual: the contacts permission dialog and a real address book cannot be driven by the tests, which pin the rule
(`ContactTitleTest`), the join from a match back to its address-book name (`ContactNamesTest`), its storage and
retitling (`ProfileDaoTest`) and the chat-list row and conversation header (`ChatListScreenTest`).

Preconditions:

- Two **real devices** A and B with debug builds installed, registered against the same msgr-server.
- A has **no profile name** (Settings → Profile left empty) and **no username** (Settings → Username not set up), and
  A's number is discoverable (Privacy → Who can find me by number → Everyone).
- B's address book holds A's number under the name **"Ada Book"**. B has never chatted with A.

Actions:

1. On B, open **New message** → **Find contacts**, allow access if asked, and wait for the run to finish.
2. On B, tap A's match, send A the message "hi", then go back to the chat list.
3. On B, open the conversation with A.
4. On A, set up the username `ada.07`; on B, start a chat with A from **New message** by that username.
5. On A, set the profile name "Ada Test"; send B a message (it carries A's profile key).
6. Throughout, on B: `adb logcat --pid=$(adb shell pidof app.msgr.android)`.

Expected observation:

- At step 1 A's match reads **"Ada Book"** with A's number beneath — never "unknown", the number alone or an id.
- At step 2 B's chat list shows A's row as **"Ada Book"** with initials "AB".
- At step 3 the conversation header reads **"Ada Book"**.
- At step 4 the row and header read **"ada.07"** (the username outranks the contact name).
- At step 5, once A's message arrives, they read **"Ada Test"** (the profile name outranks both).
- Logcat never carries "Ada Book", A's number or any other contact name; only constant event names.

Accepted behaviour, not a defect: renaming A in B's address book changes the title at B's next Find contacts run, not
before, and deleting A's entry clears the name at B's next complete run (MSGR-11.62-ANDROID; a run cut short by the
rate limit clears nothing); the stored name stays in msgr.db (SQLCipher, never uploaded) after the contacts permission is revoked, as the
discovered number already did; a contact found only by username has no number to join a name to and falls back to the
username.

Record: date, both device models + Android versions, app commit, and the outcome of each step in the PR.

## MSGR-2.14-ANDROID — profile pictures between two phones, and a changed picture

Why manual: the instrumented `ProfilePictureFlowTest` drives both clients against a local TLS relay. It does not use
the real msgr-server or its object store (signed S3 URLs), and the photo picker cannot be driven there.

Preconditions:

- Two **real devices** A and B with debug builds, registered against the same msgr-server. A and B have exchanged a
  message both ways, so each holds the other's profile key.

Actions:

1. On A, open **Settings** → **Profile**, pick a photo, tap **Save**.
2. On B, open the conversation with A, go back to the chat list, then open the conversation again.
3. On A, pick a **different** photo and **Save**. Wait more than one hour (the refresh window).
4. On B, open the conversation with A, then go back to the chat list.
5. On A, tap **Remove photo** and **Save**. Wait more than one hour. On B, open the conversation with A.

Expected observation:

- At step 2 B shows A's photo in the conversation header and in A's chat-list row. It never shows a broken image or an
  error.
- At step 4 the header, and then the chat-list row, show A's NEW photo. A second open inside the hour shows the photo
  B already had, which is expected.
- At step 5 B shows A's initials again, with no error.

Record: date, both device models + Android versions, app commit, and the msgr-server commit in the PR or release notes.

## MSGR-2.16-ANDROID — profile picture from a portrait camera photo (pending)

Why manual: the instrumented `ProfileAvatarOrientationTest` feeds `AvatarImage.prepare` a built fixture with each EXIF
orientation. It cannot drive the system Camera app or the photo picker, and it uses neither the real msgr-server nor its
object store. Status: pending until a human runs it.

Preconditions:

- Two **real devices** A and B with debug builds of this commit, registered against the same msgr-server. A and B have
  exchanged a message both ways, so each holds the other's profile key.

Actions:

1. On A, open the system **Camera** app, hold the phone upright (portrait), and take a photo.
2. In msgr on A, open **Settings** → **Profile**, pick the photo just taken from the picker, tap **Save**.
3. On A, look at the picture on the Profile screen.
4. On B, open the conversation with A, go back to the chat list, then open the conversation again. If B already had a
   picture of A, wait more than one hour first (the refresh window).

Expected observation:

- The picture is upright, never turned sideways, on A's Profile screen, in B's conversation header and in A's chat-list
  row on B.

Record: date, both device models + Android versions, app commit, the msgr-server commit, and the photo's stored EXIF
Orientation value read with any EXIF viewer. A value of 1 means the camera already wrote upright pixels, so the photo
does not exercise the fix; take another with a camera that writes Orientation 6.

## MSGR-5.6-ANDROID — reactions, edits, pins, message requests and blocking between two phones

The unit and instrumented tests prove each rule; this proves the round trip on real devices (A and B, each
registered, never having messaged each other).

1. From B, send A a first message. On A, open the chat list.
2. On A, tap the "1 message request" row and open B's request. Wait 30 s.
3. On A, tap **Accept**.
4. On A, long-press B's message: react 👍, then ❤; pin it; on B, edit that message within 24 h.
5. On B, pin three more messages, one at a time.
6. On A, open a second request from a third phone C and tap **Report**; then open **Settings → Privacy → Blocked
   users** and tap **Unblock** next to C.

Expected observation:

- At step 1 A's main list does NOT show B; only the request row does. At step 2 A shows B's message above **Accept /
  Block / Report** with no composer, and B's message stays at one tick (no delivery or read receipt, no typing).
- At step 3 A's composer appears and B's ticks move to delivered at once (one receipt for every held message).
- At step 4 B sees one reaction chip that changes from 👍 to ❤, A's copy shows "Edited · HH:mm", and both banners read
  "Pinned: … · 1 of 1".
- At step 5 the banner reads "N of 3" and tapping it cycles N and scrolls to that message; the first pin is gone.
- At step 6 A shows "Reported on this device and blocked", C's row leaves the chat list, a message C sends meanwhile
  never appears; after Unblock C's conversation shows again. Killing and reopening A keeps the block state (GET
  /accounts/blocks reconciles it on foreground).

Record: date, device models + Android versions, app commit, and the msgr-server commit in the PR or release notes.

## MSGR-6.2-ANDROID — a group across three devices, an invite link with approval

Why manual: three registered devices on a live msgr-server (MSGR-6.1-SERVER's group routes), an App Link opened from
another app and the host's `/.well-known/assetlinks.json` cannot be driven by the JVM tests (which pin the rules:
`GroupMessagingTest`, `GroupPatchRetryTest`, `GroupPermissionsStateTest`, `GroupLinkJoinTest`) or by the instrumented
`GroupInfoScreenTest`.

Preconditions:

- Three devices A, B and C with debug builds (`./gradlew :app:installDebug`), each registered against the same
  msgr-server with MSGR-6.1-SERVER deployed; A has a direct chat with B. For the App Link, the server publishes
  assetlinks.json for MSGR_PUBLIC_BASE_URL's host (otherwise use the `msgr://g/<id>` form).

Actions:

1. On A, **New message** → **New group**, name it "Tenants Union", pick B, tap **Create**; send "hello".
2. On A, open the group's header → Group info; under **Invite link** turn **Admin approval** on, tap **Create link**,
   then **Copy**, and send the link to C by any other means.
3. On C, open the link (or `adb shell am start -a android.intent.action.VIEW -d "msgr://g/<linkId>"`); a
   "Join this group?" dialog appears and nothing is sent until you tap **Join** (Cancel joins nothing).
4. On A, reopen Group info; tap **1 request** → **Approve**. Send "welcome".
5. On B, open Group info and check the Permissions rows are disabled (a member); on A set **Send messages** → **Admins only**.
6. On A, long-press C → **Remove**; send "after".

Expected observation:

- At step 1 B shows the group row with initials "TU" and "hello"; the relay's stored state never shows the name.
- At step 3 C shows the group as "Group" with **Waiting for an admin to approve** and no composer.
- At step 4 A sees C under requests; after Approve, C sees the name "Tenants Union" and receives "welcome".
- At step 5 B's composer is replaced by **Only admins can send messages**.
- At step 6 B receives "after" and C does not.

Record: date, the three device models + Android versions, app commit, and the msgr-server commit.

## MSGR-6.4-ANDROID — add people to a group, one of them with two devices

Why manual: the JVM `GroupAddMembersFlowTest` proves one PATCH, the group key on every new device and the "You added"
row over FakeGroupServer, and the instrumented `AddMembersScreenTest` / `AddMembersFlowTest` drive the screen over
fakes. Neither uses a live msgr-server with MSGR-1.14-SERVER deployed, a real READ_CONTACTS dialog or a member whose
second phone is linked.

Preconditions:

- Devices A, B and C (C with a second, linked device C2 — MSGR-7.2) on debug builds, registered against one
  msgr-server; A is admin of "Tenants Union" with B as a member; A has direct chats with B and C; C is in A's address
  book and discoverable. READ_CONTACTS has never been granted on A.

Actions:

1. On A, Group info → **Add members**. Check Recent chats lists C with a "Messaged …" line and B as **Already in this
   group** (checked, dimmed, a tap changes nothing).
2. Type C's username in **Search name or username** with the network off (airplane mode); the list filters. Turn the
   network on again.
3. Open **Contacts**: **Find contacts** shows, and no number is on screen. Tap it, allow the permission; once discovery
   finishes, C shows "In your contacts" and is already checked if picked under Recent chats.
4. Pick C, tap **Add 1 person** → **Add to group**.
5. On A, set the Permissions row **Add members** → **Admins only**; then on B (a member) open Group info.

Expected observation:

- At step 4 A shows "1 person added" and the group transcript gains "You added <C's first name>"; C and C2 both open
  the group and decrypt A's next message.
- At step 5 B sees no **Add members** button.

Record: date, device models + Android versions, app commit, and the msgr-server commit.

## MSGR-8.2-ANDROID — relayed video call

Protects: that "Always relay calls" really routes a call's media through the TURN relay — so the peer never learns
this device's IP address — and that video flows both ways over it. The unit tests pin the rule (`TurnClientTest`:
RELAY and exactly the served URIs) and the screen (`CallScreenTest`), but no emulator gathers real ICE candidates
across two networks or captures a real camera.

Preconditions:

- **Two real devices on different networks** (for example A on Wi-Fi, B on mobile data with Wi-Fi off), each with a
  **debug** build installed (`./gradlew :app:installDebug`; only the debug build logs call stats), registered against
  an msgr-server whose TURN relay is configured (MSGR-8.1-SERVER: `GET /v1/calling/turn` answers 200, not 503), and
  with a conversation between them that has exchanged at least one message.
- On A, Settings → Privacy → **"Always relay calls"** switched **on**.
- `adb logcat -s msgr.call.stats` running against A.

Actions:

1. On A, open the conversation with B and tap **Video call**; allow the microphone and the camera when asked.
2. On B, answer the incoming call (the full-screen call notification's **Answer**, allowing the microphone and camera).
3. Keep the call connected for at least 15 s, both cameras pointed at something that moves.
4. On A, tap **Leave**.

Expected observation:

- From step 2 on, A's call screen reads **"Encrypted · relayed"** under B's name, and the duration runs.
- Within the first 10 s of step 3 A's logcat shows the debug build's `PeerConnection.getStats()` summary for the
  **selected candidate pair: its local candidateType == "relay"** (event `selected_pair_local_candidateType_relay`),
  repeated every 5 s, and never `…_host` or `…_srflx`; no candidate address, port or SDP appears in the log.
- **Video arrives in both directions**: each phone shows the other's camera in the large tile and its own in the small
  tile, and A's log carries both `video_inbound_flowing` and `video_outbound_flowing`.
- After step 4 both conversations show a **"Video call · m:ss"** row and the chat list preview reads the same.

Record: date, device models + Android versions, both networks, app commit, msgr-server commit, and the logcat lines
in the PR or release notes.

## MSGR-9.2-ANDROID — secure backup recovery-key display and restore

Protects: the whole backup loop against a real MSGR-9.1-SERVER — the signature the server verifies, the sealed
archive it stores, and the fresh-install restore that must land before the chat list — plus the 60 s clipboard clear
and the print job, which no instrumented test drives. The unit tests pin the contract against a fake
(`BackupClientTest`, `BackupArchiveTest`, `BackupAuthTest`, `RecoveryKeyTest`, `BackupSchemaVectorsTest`); the
instrumented ones pin the screen and the daily work (`BackupsScreenTest`, `BackupWorkTest`).

Preconditions:

- A **real device** (or emulator) with a debug build pointed at a running msgr-server that has MSGR-9.1-SERVER's
  backup routes and an object store configured (`MSGR_BASE_URL`), registered, with at least one conversation holding a
  few text messages, one message under a 1-hour timer, one view-once photo and one ordinary photo.
- Wi-Fi on and the battery above the low threshold (the daily work's constraints).

Actions:

1. Settings → Privacy → **Secure backups** (the row reads "Off"). Pick **Free — All text**, tap **Continue**.
2. On "Secure backups · step 2 of 3", try a screenshot. Tap **Copy recovery key**; paste it into a note app at once,
   then again after **60 s**.
3. Tap **Print or write down**, save as PDF; tap **Password manager** and cancel the share sheet.
4. Write the key down. Tick "I understand…", tap **Turn on backups**.
5. Force the daily run: `adb shell cmd jobscheduler run -f app.msgr.android <job id>` (from `adb shell dumpsys
   jobscheduler app.msgr.android`), or wait for it on Wi-Fi. Re-open Privacy.
6. Uninstall the app, reinstall, register the same number. On "Restore from backup", tap it and type the key with
   one character changed; submit. Then type the right key (any case, any spacing); submit.
7. Open the restored conversation and its ordinary photo.
8. Settings → Privacy → Secure backups → **Turn off backups**; then on the server, check the backup row and objects.

Expected observation:

- At step 2 the screenshot is blocked (FLAG_SECURE); the first paste shows the 64-character key in 16 groups, and the
  paste after 60 s finds the clipboard cleared (Android 13+ shows no clipboard preview of the key at all).
- At step 3 the PDF holds the title and the key in four lines of four groups; nothing is shared.
- At step 5 the Privacy row reads **"On · last <today>"**; the server log shows `POST /v1/backups/upload-url` and
  an archive object no larger than 100 MiB, and no request to a backup route carries an `Authorization` header.
- At step 6 the wrong key reads **"This key does not open a backup"** and the app stays on the restore step; the
  right key opens the chat list with the conversation and its text messages present at once — but NOT the 1-hour
  timer message nor the view-once photo.
- At step 7 the photo downloads on open (from the relay while it holds the object, 45 days).
- At step 8 the row reads "Off", the server answered `DELETE /v1/backups` with 204 and the backup is gone; `adb shell
  dumpsys jobscheduler app.msgr.android` lists no msgr-backup job.

Record: date, device model + Android version, app commit, and the msgr-server commit in the PR or release notes.

## MSGR-7.2-ANDROID — link a device

Protects: the phone's half of device linking against a real MSGR-7.1-SERVER and a real camera — the ZXing scan of a
QR the camera sees, the FLAG_SECURE confirm screen, the link code, the provisioning envelope relayed to a live
provisioning socket, and the list refresh that follows — which no unit or instrumented test can drive end to end. The
unit tests pin the contract against fakes (`ProvisioningQrTest`, `ProvisioningEnvelopeTest`,
`ProvisioningVectorsTest` reading `docs/provisioning.md`, `DeviceLinkFlowTest`, `SelfSyncSendTest`); the
instrumented ones pin the screens (`LinkedDevicesScreenTest`, `LinkDeviceFlowTest`, `LinkCameraExplanationTest`).

Preconditions:

- A **real device** with a debug build pointed at a running msgr-server that has MSGR-7.1-SERVER's device and
  provisioning routes (`MSGR_BASE_URL`), registered as device 1, with no other device linked (Privacy → Linked devices
  reads "1 of 5").
- A QR shown by a **test image or a desktop build** of the new-device side (MSGR-10.1-XREPO): it opened the
  provisioning socket (`/v1/provisioning/address`), and its code is
  `msgr://link?address=<address>&key=<unpadded base64url of its 33-byte public key>` (`docs/provisioning.md`).
- A second QR that is NOT a link code (any URL), for step 3.

Actions:

1. Settings → Privacy. Note the **Linked devices** row's value. Tap it: the screen reads "Linked devices 1 of 5", one
   row marked "This phone" with no Unlink.
2. Tap **Link a device**. **Deny** the camera when asked (first use only): the scanner explains why and shows
   **Allow camera** and **Open Settings** (MSGR-11.31). Tap **Open Settings**, allow Camera there, press **Back**: the
   viewfinder opens without leaving the screen. (Alternatively tap **Allow camera** and allow it in the prompt.)
3. Point the camera at the non-link QR.
4. Point the camera at the new device's QR. On the confirm screen, try a screenshot; keep the name "New device" and tap
   **Link this device**.
5. Let the new device finish linking (it opens the envelope and calls `PUT /v1/devices/link`), then come back to the
   Linked devices screen (it re-reads the list; leave and reopen it once if the new device was slower).
6. Go back to Privacy and read the Linked devices row.
7. Send a text to any contact from the phone, then read the new device.

Expected observation:

- At step 3 the viewfinder stays open and reads "That is not a msgr link code. Scan the code shown on the new device."
- At step 4 the screenshot is blocked (FLAG_SECURE); the server log shows `POST /v1/devices/link-code` then `PUT
  /v1/provisioning/<address>` answered 204, and no log line (`adb logcat --pid=…`) carries the address, the link code
  or any key.
- At step 5 the new device appears in the list **within one refresh** — "Linked devices 2 of 5", its row with its name,
  "Linked <today>", "Last seen today" and an **Unlink** action.
- At step 6 the Privacy row reads **"2 of 5"**.
- At step 7 the new device shows the sent text as an outgoing message (the phone's sentSync batch, `PUT
  /v1/messages/<own aci>`, one envelope for device 2 and none for device 1).

Record: date, device model + Android version, app commit, the new-device build, and the msgr-server commit in the PR
or release notes.

## MSGR-5.12-ANDROID — link preview on a real device, across a restart

Protects: a preview is generated only on the sender's explicit tap, travels inside the encrypted message, renders on
the receiver after a real process restart and offline, and opens the right link in the real browser. The automated
proofs are LinkPreviewFetcherTest / LinkPreviewMessagingTest (JVM) and LinkPreviewReceiveTest /
LinkPreviewComposerTest (instrumented); this step covers the real network stack, the real browser and a real kill.

Preconditions: two phones (A sends, B receives) with debug builds registered against the same server, a chat between
them, Settings → Privacy → **Link previews** On on A; a public https page with an `og:title`, `og:description` and
`og:image` (any news article works).

Actions:

1. On A type `Read this <url>` and do NOT tap anything else. Watch A's network (`adb shell dumpsys netstats` or a proxy):
   nothing goes to the page's host.
2. Tap **Generate preview**. The chip shows "Generating preview…", then the page's host, title and description.
3. Tap **Send**.
4. On B, with the chat open, see the card (host, title, description, thumbnail) under the text. Then put B in airplane
   mode, kill the app (`adb shell am force-stop app.msgr.android`), and reopen the chat.
5. Tap the card on B.
6. On A, type another message with the same link, tap **Generate preview**, then **Remove preview**, and send.

Expected observation:

- Step 1: no request to the page's host before Generate.
- Step 4: after the restart, offline, B still shows the card with its thumbnail and the full text "Read this <url>".
- Step 5: the system browser opens exactly `<url>`.
- Step 6: B receives the text with no card.
- Throughout, B's own network shows no request to the page's host or its image host (only the relay's attachment
  download for the thumbnail), and `adb logcat --pid=…` on either phone carries no url, title or description.

Record: date, both device models + Android versions, app commit, the page used, and the server commit.

## MSGR-8.7-ANDROID — call history and return to call across a real process restart

Protects: the Calls tab is read from msgr.db's call rows, so history survives the process dying; one call leaves one
row however its end arrives; and the return-to-call banner brings the user back to the SAME ringing or connected call.
The instrumented tests (CallHistoryLifecycleTest, ReturnToCallBannerTest) reopen msgr.db and recreate the activity in
one process; only a real device can kill the process for real or carry a connected call.

Preconditions: two phones (A and B) with debug builds registered against the same server (with coturn), a chat
between them, microphone permission granted on both.

Actions:

1. From A's chat with B tap **Voice call**; on B tap **Answer**. Talk for at least 20 s.
2. On A tap **Minimize call** (or press Home, then reopen msgr): A shows the chat shell with the green
   "Call with <B> · Tap to return" banner on top. Switch A between Chats, Calls and Settings.
3. On A tap the banner.
4. On B tap **Leave**.
5. On A open the Calls tab. Then kill A's process (`adb shell am force-stop app.msgr.android`) and reopen msgr on A.
6. On A tap the Calls-tab row's video callback button; on B tap **Decline**.

Expected observation:

- Step 2: the banner is on every tab; the call keeps running (B still hears A).
- Step 3: A returns to the same call screen with its running duration; B sees no new incoming call.
- Step 4: A's banner and call screen go away.
- Step 5: before and after the kill, A's Calls tab shows exactly one "Outgoing voice call" row for B with its
  duration, newest first, and B's shows "Incoming voice call" with the same duration.
- Step 6: B rings with a video call; after Decline, B's Calls tab has a "Declined video call" row and A's an
  "Unanswered video call" row, each once.
- Throughout, `adb logcat --pid=…` on either phone carries no SDP, candidate, TURN credential or contact name.

Record: date, both device models + Android versions, app commit, and the server commit.

## MSGR-3.17-ANDROID — onboarding after registration, and a real force-stop relaunch

Protects: a new account with no username gets the onboarding flow (username → profile → find contacts) before the
chat list; the username step's Next waits for the server to report the username available and has no Skip; Skip on
the other two steps completes onboarding with only the username; and completion survives a real process kill.
OnboardingFlowTest relaunches MainActivity over a freshly reopened msgr.db in one process — instrumentation shares the
app's process, so it cannot `am force-stop` the app it runs in. The automated force-stop is `make force-stop-relaunch`
(scripts/device/force_stop_relaunch.py: OnboardingForceStopTest's `stage` half holds Chats open, the host force-stops
that live pid and waits for an empty `pidof`, then its `verify` half runs in a new process; receipt
build/force-stop-relaunch.json). This procedure is the same check against
a real relay and the launcher.

Preconditions: one phone or emulator with a debug build, a fresh install (or `adb shell pm clear app.msgr.android`), a
reachable dev relay, a number that can register, and one username already taken on that relay (e.g. register a second
account and confirm `taken.NN` for every NN, or use a nickname the relay refuses).

Actions:

1. Register. On the restore offer tap **Not now**.
2. On "Choose a username" leave the field empty, then type the taken nickname, then type a free one (e.g. `rowan`).
3. Tap **Next**. On "Set up your profile" tap **Skip**. On "Find your contacts" tap **Skip**.
4. `adb shell am force-stop app.msgr.android`, then open msgr from the launcher.
5. Repeat on a fresh install, but at step 3 type a name and tap **Next** on the profile step, then on the contacts step
   tap **Find contacts** and allow; then force-stop and reopen as in step 4.

Expected observation:

- Step 1: the first screen after Not now is "Choose a username" (Step 1 of 3); the chat list never shows first; a
  screenshot attempt is blocked (FLAG_SECURE).
- Step 2: Next stays disabled while the field is empty and after "That username is not available"; it enables once
  "<name>.NN is available" shows. There is no Skip on this step.
- Step 3: each of the two later steps shows Skip; after the second Skip the chat list shows; no contacts-permission
  dialog appeared; Settings → Privacy → Username reads the chosen `name.NN`; Settings → Profile has no name.
- Steps 4 and 5: msgr opens straight on the chat list, with no onboarding screen.

Record: date, device model + Android version, app commit, and the relay commit.

## MSGR-3.14-ANDROID — Chat folders: delete, undo on the real clock, and no network

Protects: deleting a folder from the Chat folders screen keeps its chats, the 5 s undo works on the wall clock (the
instrumented `ChatFoldersScreenTest` pins the clock, so this is the one run on real time), a deleted selected chip
falls back to All across a real process restart, and the whole flow makes no network request.
`FolderRepositoryTest` pins the window's boundaries on the JVM; this step watches the device.

Preconditions: a registered debug build with Work and Family, at least two chats filed in Work, and the Work chip
selected on the chat list; `adb` attached.

Actions:

1. Run `adb shell dumpsys netstats detail` (or watch Android Studio's Network Inspector) and note the app's counters.
2. On the chat list, tap the pencil "Edit folders" at the end of the chip row. Tap the bin next to Work, then
   **Cancel**.
3. Tap the bin next to Work again, then **Delete folder**. Within about two seconds, tap **Undo**.
4. Delete Work again and wait ten seconds without touching anything.
5. Tap "Back to chats", then force-stop the app (`adb shell am force-stop app.msgr.android`) and open it again.
6. Repeat step 1.

Expected observation:

- Step 2: the screen shows "Chat folders", All chats and Unread with no buttons, Work and Family each with a handle,
  pencil and bin; after Cancel, Work is still there with the same "N chats".
- Step 3: Work disappears and 'Deleted "Work"' with Undo shows; after Undo, Work is back first with the same count.
- Step 4: the bar disappears by itself about five seconds after the delete, and Work does not come back.
- Step 5: after the restart the chip row shows All selected and no Work chip; every chat that was in Work is listed
  under All.
- Step 6: the app's network counters did not move because of steps 2-5 (background delivery traffic aside, which a
  device in airplane mode with Wi-Fi off removes from the comparison).

Record: date, device model + Android version, app commit, and the outcome of each expected observation in the PR.

## MSGR-3.15-ANDROID — Folder chip menu: haptic, press scale, TalkBack action, real-clock undo

Protects: the claims of the folder chip menu that an emulator cannot measure. The instrumented
`ChatListFolderMenuTest` proves the menu, the delete/undo flow and the "Folder options" custom action over msgr.db on
a pinned clock, and `FolderChipHapticTest` proves one LongPress request through a recording `LocalHapticFeedback`; the
physical buzz, the visible 0.94 scale-down (a `graphicsLayer` scale moves no semantics bounds), what TalkBack says and
the undo window on the wall clock are watched here.

Preconditions: a registered debug build on a real phone with touch feedback on (Settings → Sound & vibration), with
Work and Family, at least two chats filed in Work, and All selected on the chat list.

Actions:

1. Press and hold the Work chip.
2. Tap the dimmed list below the menu. Then hold Work again and use the system Back gesture.
3. Press and hold the All chip, then the Unread chip.
4. Hold Work, tap **Delete folder**, then **Delete folder** on the sheet. Within about two seconds tap **Undo**.
5. Delete Work the same way again and wait ten seconds without touching anything.
6. Turn TalkBack on, focus the Family chip, open TalkBack's actions menu and choose **Folder options**.

Expected observation:

- Step 1: while the finger is down the chip shrinks slightly (to about 94 %), the phone gives one short tick when the
  menu opens, and Work keeps its unselected look with a soft accent ring; the card under it reads "Work", "N chats",
  Edit folder, Reorder folders and a red Delete folder. All stays selected.
- Step 2: each time only the menu closes; the list, the selection and the folders are unchanged.
- Step 3: no menu, no tick and no change of selection: All stays selected when the finger lifts off Unread.
- Step 4: Work leaves the chip row and 'Deleted "Work". Chats kept in All.' shows above the New message button;
  after Undo, Work is back between All and Family with the same count.
- Step 5: the bar disappears by itself about five seconds after the delete, and Work does not come back; its chats
  are listed under All.
- Step 6: TalkBack lists "Folder options" among Family's actions, and choosing it opens the same menu for Family. On
  All or Unread the action is not offered.

Record: date, device model + Android version, app commit, and the outcome of each expected observation in the PR.

## MSGR-5.14-ANDROID — animated GIF playback on real phones

Protects: a GIF picked in the attachment flow arrives animated and looping, decoded by the real platform decoder; a
malformed one never crashes the conversation. The automated proofs are JVM only (AttachmentSendTest, ExpiryWorkerTest,
AttachmentPointerGifTest in :core; PrepareRouteTest, ImageSignatureTest, AttachmentBubbleKindTest in :app) and run the
decode step over the JDK's GIF decoder; this step covers ImageDecoder/AnimatedImageDrawable and a real screen.

Preconditions: two phones (A sends, B receives) with debug builds registered against the same server and a chat
between them; ideally B on Android 9+ and a second receiver on Android 8.0/8.1 (API 26/27). An animated GIF (several
frames, under 16 MiB) in A's gallery or Downloads, and a file named `broken.gif` whose first bytes are `GIF89a`
followed by garbage (e.g. `printf 'GIF89a' > broken.gif; head -c 4096 /dev/urandom >> broken.gif`).

Actions:

1. On A tap **Add attachment** → **Photos & videos**, pick the animated GIF, then **Send**.
2. On B open the chat and watch the new bubble; scroll it off screen and back.
3. On A tap **Add attachment** → **File** and send `broken.gif`.
4. Set the chat's timer to 30 seconds, send the animated GIF again, open it on B and wait 30 seconds.

Expected observation:

- Step 2 (API 28+): the GIF plays animated and loops; it stops while off screen and plays again when back. On API
  26/27 the bubble shows the GIF's first frame, still (no animated decoder on those versions). Tapping it opens the
  image viewer with a still frame.
- Step 3: B shows the file row (page glyph and "broken.gif") in place of the GIF; the conversation keeps scrolling and
  the app does not crash.
- Step 4: the timed GIF disappears from both phones; `adb shell run-as app.msgr.android ls files/attachments` on B no
  longer lists its message id.
- Throughout, `adb logcat --pid=…` carries no file name or GIF bytes.

Record: date, both device models + Android versions, app commit, and the GIF used.

## MSGR-8.9-ANDROID — outgoing-call ringback heard by the caller (pending)

Status: **pending** — no run is recorded yet; only an executed run on real phones records a pass. The instrumented
`CallRingbackTest` proves the player's state (playing while the outgoing call rings, stopped on answer before the
answer's media is applied, stopped on decline, busy, timeout and hangup); whether the tone is audible, where it is
routed and which volume governs it is checked here.

Preconditions: two real phones (A calls, B is called) with debug builds registered against the same relay, a chat
between them, both safety numbers accepted; A with no headset connected; A's call volume and media volume set to
clearly different levels.

Actions:

1. On A open the chat with B and place a **voice** call. Do not answer on B for about ten seconds. Change A's volume
   with the side keys while it rings.
2. Answer on B. Talk for a few seconds, then hang up on A.
3. Place a voice call from A again and **Decline** on B.
4. Place a voice call from A and let it ring unanswered for 60 seconds.
5. Place a voice call from A and hang up on A while it rings, then close the call screen.
6. Place a **video** call from A; let it ring ten seconds, then answer on B; hang up.
7. Repeat step 1 with a wired or Bluetooth headset connected to A.

Expected observation:

- Step 1: A hears a repeating ring tone from the earpiece (not the loudspeaker) while "Calling…" shows; the side keys
  change the call volume and the tone's loudness with it.
- Step 2: the tone stops the moment B answers, before B's voice is heard; it never comes back during the call.
- Steps 3-5: the tone stops on the decline, on the 60 s timeout and on A's own hangup; nothing keeps playing after
  the call screen closes.
- Step 6: the same tone plays from the loudspeaker while the video call rings and stops when B answers.
- Step 7: the tone plays in the headset.

Record: date, both device models + Android versions, app commit, and the outcome of each expected observation.

## MSGR-17.3-ANDROID — pending publication obligations

Both steps below are **pending**: they need the pushed repair commit and GitHub Actions, so only an executed run
records a pass. A procedure, a fixture, a local run, or a focused PR run does not. The behavior they check is
already covered before merge by automation:
- `ChatListFolderMenuNarrowTest`, in the gate's `instrumented` phase: the chat list laid out 320dp wide on any
  device, where the fork point's card-left pin is red and the repaired one green. (`make ui-narrow` reruns the whole
  `ChatListFolderMenuTest` class on the 320dp `narrowPhoneApi35` device; that is an optional local check, not a gate
  phase.)
- The committed workflow configuration, checked by `test/test_ui_schedule.py` in the gate's `check` phase
  (`./gradlew build check` → root `uiScheduleCheck`). It checks that both
  workflows have a five-field cron and `workflow_dispatch`, that both reuse `claude-quality-gate.yml`, that the
  gate selects `full` off PRs and uploads `ui-regression-receipt-<run_attempt>`, and that `build` aggregates
  `checks` + `instrumented`.

Identity for both steps: `<repair-sha>` is the commit the lane ships for MSGR-17.3-ANDROID (`git rev-parse HEAD` on
the pushed branch `<repair-branch>`). A run on any other SHA does not count. Evidence location: the PR description
and `docs/evidence/msgr-17-3-android.md`, under "Producer proofs". Record the run URL, `headSha`, the jobs JSON and
the receipt JSON verbatim. Keep downloaded artifacts outside the repository, in a new empty directory such as
`/tmp/msgr-17-3-<run-id>`; never commit them.

### MSGR-17.3-ANDROID — AC1 (pending)

Original obligation (verbatim, pending): Given the failure evidence, when gh workflow run android-release.yml runs at the repair commit, then the full suite passes.

Actions and commands:
1. `gh workflow run android-release.yml --repo jonathan132c/msgr-android --ref <repair-branch>`.
   - If the branch carries main's Firebase step (#55), this run also distributes a nightly APK to the tester group.
     Get the owner's agreement before dispatching, and leave `PLAY_PUBLISH` unset.
2. `gh run list --repo jonathan132c/msgr-android --workflow android-release.yml --branch <repair-branch> -L 1 --json databaseId,headSha,event,url`.
   Then `gh run watch <run-id> --repo jonathan132c/msgr-android --exit-status`.
3. `gh run view <run-id> --repo jonathan132c/msgr-android --json conclusion,headSha,jobs --jq '{conclusion,headSha,jobs:[.jobs[]|{name,conclusion}]}'`.
4. `gh run download <run-id> --repo jonathan132c/msgr-android -n ui-regression-receipt-1 -n instrumented-results -D /tmp/msgr-17-3-<run-id>`.
   Then `jq '{head,mode,reason,exitCode,complete,executionState,workflowRun}' /tmp/msgr-17-3-<run-id>/ui-regression-receipt-1/ui-selection.json`.
   Use `-<attempt>` instead of `-1` for a re-run attempt.

Expected observations:
- `headSha` == `<repair-sha>` and `event` == `workflow_dispatch`. The run `conclusion` is `success`.
- Each of `regression / checks`, `regression / instrumented`, `regression / build` and `bundle` reports `success`.
  None is `skipped`.
- The receipt shows:
  - `head` == `<repair-sha>`, `mode` == `full`, `reason` == `explicit-full`.
  - `exitCode` == 0, `complete` == true, `executionState` == `completed`.
  - `workflowRun` == `<run-id>`.
- The `instrumented` log shows `Finished 413 tests` or more, with `0 failed`. In
  `instrumented-results/connected/debug/app.msgr.android.ChatListFolderMenuTest.html`,
  `longPressOnWorkOpensItsMenuUnderTheChipWithoutSelectingIt` passes on the 320dp emulator. That is the test that
  went red in run 40179513911.

### MSGR-17.3-ANDROID — AC2 (pending)

Original obligation (verbatim, pending): Given the nightly workflow, when a full-suite canary runs at the repair commit, then all required jobs pass and its producer receipt identifies that commit; the default-branch schedule is configured and enabled.

Local requirement (binding, unchanged): the default-branch schedule is configured and enabled.

Actions and commands:
1. Canary: `gh workflow run ui-regression-nightly.yml --repo jonathan132c/msgr-android --ref <repair-branch>`.
2. `gh run list --repo jonathan132c/msgr-android --workflow ui-regression-nightly.yml --branch <repair-branch> -L 1 --json databaseId,headSha,event,url`.
   Then `gh run watch <run-id> --repo jonathan132c/msgr-android --exit-status`.
3. `gh run view <run-id> --repo jonathan132c/msgr-android --json conclusion,headSha,jobs --jq '{conclusion,headSha,jobs:[.jobs[]|{name,conclusion}]}'`.
4. `gh run download <run-id> --repo jonathan132c/msgr-android -n ui-regression-receipt-1 -D /tmp/msgr-17-3-<run-id>`.
   Then `jq '{head,mode,exitCode,complete,executionState,workflowRun}' /tmp/msgr-17-3-<run-id>/ui-regression-receipt-1/ui-selection.json`.
5. Schedule, after merge:
   - `gh api repos/jonathan132c/msgr-android/actions/workflows/ui-regression-nightly.yml --jq '{state,path}'`, and
     the same for `android-release.yml`.
   - `git show origin/main:.github/workflows/ui-regression-nightly.yml | head -10` and
     `git show origin/main:.github/workflows/android-release.yml | head -30`.
6. First scheduled run after merge:
   - `gh run list --repo jonathan132c/msgr-android --workflow ui-regression-nightly.yml --event schedule -L 1 --json databaseId,headSha,conclusion`.
   - If it ran at the merge commit of `<repair-sha>`, use the same for `android-release.yml`.

Expected observations:
- The canary's `headSha` == `<repair-sha>`, and its `conclusion` is `success`.
- `full / checks`, `full / instrumented` and `full / build` each report `success`.
- The receipt shows:
  - `head` == `<repair-sha>`. The producer writes this from `git rev-parse HEAD` in its own checkout.
  - `mode` == `full`, `exitCode` == 0, `complete` == true, `executionState` == `completed`.
  - `workflowRun` == `<run-id>`.
- Both workflows report `state` == `active`.
- On main, `ui-regression-nightly.yml` keeps `cron: '17 7 * * *'` and `android-release.yml` keeps
  `cron: '0 9 * * *'`, each with `workflow_dispatch`.
- The first scheduled runs after the merge conclude `success`.

Readback before merge, from the default branch at 2026-10-28:
- Both workflows were `active`: `android-release.yml` (id 378129927) and `ui-regression-nightly.yml`
  (id 394864425). Both crons were present.
- `claude-quality-gate.yml` itself is `disabled_manually`. That only disables its own push/PR triggers. Both
  scheduled workflows still reach it through `workflow_call`; runs 40662032990 and 40649904284 executed its jobs
  on 2026-10-28.
- See `docs/evidence/msgr-17-3-android-nightly-config.json`.

Note, 2026-11-26 (MSGR-17.10-ANDROID; the obligations above are unchanged): both nightly entries now call the gate
with `skip-ui: true`, so their `instrumented` job is skipped and they upload neither `ui-regression-receipt-*` nor
`instrumented-results`. The receipt and results downloads above can no longer be produced by a nightly dispatch; a
push/PR run (or a dispatch) of `claude-quality-gate.yml` itself carries them. See the MSGR-17.10-ANDROID section.

## MSGR-3.20-ANDROID — Note to Self across a real process restart, and a linked sibling (PENDING)

Protects: a registered account's pinned Note to Self opens from the chat list, a text sent there shows "Sent", and
both survive a real process kill. A linked sibling files the synced copy under its own Note to Self, not in a second
chat. NoteToSelfFlowTest relaunches the activity over a reopened msgr.db inside one instrumentation process. Part A's
real kill is now automated against a local relay: NoteToSelfForceStopTest's `stage`/`verify` halves, driven by
scripts/device/force_stop_relaunch.py (`:app:forceStopRelaunch`, or `make force-stop-relaunch`; `--only
MSGR-3.20-ANDROID` for this proof alone) with `am force-stop` between two `am instrument` processes — see
docs/evidence/msgr-3-20-android.md. Part A below remains the same observation against a real relay; part B is still
pending.

Preconditions: a debug build registered against a reachable relay. For part B, a second device linked to the same
account (MSGR-7.2).

Actions (A, one device):

1. Open Chats. Expected: a pinned row titled exactly "Note to Self".
2. Open it, type `note to self check`, tap Send. Expected: the bubble's meta line reads `HH:mm · Sent` within a few
   seconds. It must never read "Not sent · tap to retry".
3. `adb shell am force-stop app.msgr.android`, check that `adb shell pidof app.msgr.android` prints nothing, then
   relaunch.
4. Expected: Chats shows one "Note to Self" row whose preview is `note to self check`. Opening it shows the same
   bubble, still `· Sent`.

Actions (B, linked sibling): send `sibling check` to Note to Self on device 1. Expected: device 2's own Note to Self
shows `sibling check`. No new chat titled with the account's own name or aci appears.

## MSGR-18.1-ANDROID — contact profile with TalkBack, and against the design of record (PENDING)

Protects: the contact profile's rows and buttons read as one labelled control each under TalkBack, and the screen
matches the Contact info artboard (https://claude.ai/artifact/JFYEPyG36XYffcSr2oavRU). ContactProfileScreenTest and
ContactProfileRouteTest prove the content, order, 48dp floor, labels and every row's flow on the emulator, but not
how TalkBack speaks them or how close the drawn values are to the artboard: the artboard was not opened while this
was built (it needs a signed-in browser), so the layout follows the ticket text and its values live in
MsgrDimens' "Contact profile" block for adjustment. Not yet run.

Preconditions: a debug build on a real phone, registered, with a direct conversation whose peer shared a profile
name and has a username.

Actions:

1. Open the conversation and tap the avatar or the name in the header. Expected: the contact profile, not Verify
   safety number.
2. Turn on TalkBack and swipe through the screen. Expected, in order: "Back to conversation", the name (a heading)
   and "Verified" when verified, "Message <first name>", "Voice call <first name>", "Video call <first name>",
   "Profile name …", "Username …", "Disappearing messages …", "Verify safety number …", "Mute notifications …"
   (a switch, on or off), "Block <first name>". No row is read in pieces.
3. Compare the screen with the Contact info artboard. Expected: same structure, copy and states; note any spacing or
   size that differs for a follow-up to the MsgrDimens tokens.

## MSGR-18.4-ANDROID — a private nickname synced to a real linked device, and the sheet against the artboard (PENDING)

Protects: a nickname saved on the phone reaches a linked device of the same account through the deployed relay (one
`sync`-tagged batch to the own aci, nothing to the peer) and retitles the chat there, and the nickname sheet matches
the design of record (https://claude.ai/artifact/JFYEPyG36XYffcSr2oavRU). The JVM tests prove the bytes, the single
own-aci batch and the receiver's rules over a fake relay, and the emulator tests prove the three surfaces and the sheet;
none of that is the live relay, a real second device, or the artboard (not opened while this was built — its values
live in MsgrDimens' "Nickname" block). Not yet run; nothing here is claimed by local checks.

Preconditions: two debug installs of the same account (phone + a linked device, MSGR-7.2), both online against the
deployed relay, sharing a direct conversation with a contact whose profile name is known (e.g. "Mara Okafor").

Actions:

1. On the phone: conversation header → contact profile → "Add nickname" → type "Mars" → Save nickname. Expected: the
   profile title, header and chat-list row read "Mars"; under the title "Nickname · profile name Mara Okafor".
2. On the linked device, within a few seconds. Expected: its chat-list row and header for the same contact read "Mars".
3. On the contact's own phone. Expected: nothing changes and no message, notification or request appears.
4. On the phone: Remove nickname. Expected: "Mara Okafor" again on both own devices.
5. Capture `adb logcat` on both own devices during 1-4. Expected: "Mars" never appears.
6. Compare the nickname sheet with the artboard (title, copy, NICKNAME label, focused border, n/32 counter, preview card,
   buttons). Expected: same structure, copy and states; note any value that differs for the MsgrDimens tokens.

## MSGR-19.1-ANDROID — the in-app message banner on a real device (PENDING)

Protects: the banner's feel and the parts no emulator test observes — the 320 ms slide-in and its absence under a real
"Remove animations", the held-press pause under a real finger, the banner never appearing on a real lock screen, and
the card against the design of record (https://claude.ai/artifact/JFYEPyG36XYffcSr2oavRU, board export
design/msgr/InAppNotification.dc.html, phone pane). The instrumented tests (InAppBannerFlowTest, InAppBannerMuteTest,
InAppBannerTimerTest, InAppBannerPrivacyTest) prove the rules over a fake relay on a pinned clock; none of that is a
real finger, a real animator scale, a real lock, or a real sender-key group message (InAppBannerMuteTest stores the
group rows itself). Not yet run; nothing here is claimed by local checks.

Preconditions: a debug install with a direct chat ("Mara Okafor") and a muted group, and other phones that can message
them, all online against the deployed relay.

Actions:

1. On the chat list, have Mara send a message. Expected: within half a second the card slides in from above (about a
   third of a second, slight overshoot), 10dp from each side, below the status bar; no system notification, no sound.
2. Hold a finger on the card for ten seconds. Expected: it stays and the accent line along its bottom stops shrinking;
   lifting the finger lets it run out, and the release opens nothing.
3. Swipe the next card up. Expected: it leaves at once. Tap the next one. Expected: Mara's chat opens, card gone.
4. Settings → Accessibility → Remove animations on; have Mara send again. Expected: the card appears without sliding
   and has no timer line; it still leaves after 4 s.
5. In the muted group, have a member send a plain message, then one that @mentions you. Expected: no card, then a card
   titled with the group's name.
6. Turn App lock on, background the app past the lock timeout, return to the app's lock view and have Mara send.
   Expected: no card over the lock view and no notification; after unlocking, the next message shows the card.
7. With TalkBack on, have Mara send. Expected: the card is announced politely once; "Open Mara Okafor" and "Dismiss"
   are its two buttons.
8. Compare the card with the artboard (tile, name line with "now", two-line body, Dismiss, grab handle, timer line,
   shadow). Expected: same structure and copy; note any value that differs for MsgrDimens' "In-app banner" block.

## MSGR-17.5-ANDROID — pending publication obligations

The step below is **pending**: it needs the pushed repair commit and GitHub Actions, so only an executed run records a
pass. A procedure, a fixture, a local run, or a focused PR run does not. The behavior it checks is already covered
before merge by automation:
- `GroupAddMembersTabScrollTest`, in the gate's `instrumented` phase: the Add members picker laid out 320x640dp (CI's
  default emulator) on any device. After a pick under Recent chats, the Contacts tab opens at Amir, its first row (red
  before the repair: no Amir node, as the red nightly run 41019905554 saw), and Recent chats opens at its own top on return.
- `AddMembersScreenTest#jonasSelectedUnderRecentChatsIsAlreadyCheckedUnderContacts` is the test that went red. As
  repaired on main (#76, #77), it checks that Amir is displayed, without scrolling, right after the tab switch. It
  scrolls the list to each later row before asserting on it, and it reads the Contacts order from the LazyColumn's
  `IndexForKey`. So it holds on a screen where not all six contacts fit.
- The committed workflow configuration, checked by `test/test_ui_schedule.py` in the gate's `check` phase
  (`./gradlew build check` → root `uiScheduleCheck`): a five-field cron and `workflow_dispatch` on the nightly, reuse
  of `claude-quality-gate.yml`, `full` selection off PRs, the `ui-regression-receipt-<run_attempt>` upload.

Identity: `<repair-sha>` is the commit the lane ships for MSGR-17.5-ANDROID (`git rev-parse HEAD` on the pushed
branch `<repair-branch>`). A run on any other SHA does not count. Evidence location: the PR description and
`docs/evidence/msgr-17-5-android.md`, under "Producer proofs". Record the run URL, `headSha`, the jobs JSON and the
receipt JSON verbatim. Keep downloaded artifacts outside the repository, in a new empty directory such as
`/tmp/msgr-17-5-<run-id>`; never commit them.

### MSGR-17.5-ANDROID — AC2 (pending)

Original obligation (verbatim, pending): Given the nightly workflow, when a full-suite canary runs at the repair commit, then all required jobs pass and its producer receipt identifies that commit; the default-branch schedule is configured and enabled.

Local requirement (binding, unchanged): the default-branch schedule is configured and enabled.

Actions and commands:
1. Canary: `gh workflow run ui-regression-nightly.yml --repo jonathan132c/msgr-android --ref <repair-branch>`.
   This workflow only runs the gate. Do not dispatch `android-release.yml` for this step: it can distribute an APK.
2. `gh run list --repo jonathan132c/msgr-android --workflow ui-regression-nightly.yml --branch <repair-branch> -L 1 --json databaseId,headSha,event,url`.
   Then `gh run watch <run-id> --repo jonathan132c/msgr-android --exit-status`.
3. `gh run view <run-id> --repo jonathan132c/msgr-android --json conclusion,headSha,jobs --jq '{conclusion,headSha,jobs:[.jobs[]|{name,conclusion}]}'`.
4. `gh run download <run-id> --repo jonathan132c/msgr-android -n ui-regression-receipt-1 -n instrumented-results -D /tmp/msgr-17-5-<run-id>`.
   Then `jq '{head,mode,reason,exitCode,complete,executionState,workflowRun}' /tmp/msgr-17-5-<run-id>/ui-regression-receipt-1/ui-selection.json`.
   Use `-<attempt>` instead of `-1` for a re-run attempt.
5. Schedule, after merge:
   - `gh api repos/jonathan132c/msgr-android/actions/workflows/ui-regression-nightly.yml --jq '{state,path}'`.
   - `git show origin/main:.github/workflows/ui-regression-nightly.yml | head -10`.
6. First scheduled run after merge:
   `gh run list --repo jonathan132c/msgr-android --workflow ui-regression-nightly.yml --event schedule -L 1 --json databaseId,headSha,conclusion`.

Expected observations:
- The canary's `headSha` == `<repair-sha>`, and its `conclusion` is `success`.
- `full / checks`, `full / instrumented` and `full / build` each report `success`. None is `skipped`.
- The receipt shows:
  - `head` == `<repair-sha>`. The producer writes this from `git rev-parse HEAD` in its own checkout.
  - `mode` == `full`, `reason` == `explicit-full`, `exitCode` == 0, `complete` == true,
    `executionState` == `completed`.
  - `workflowRun` == `<run-id>`.
- The `instrumented` results show 0 failed. In
  `instrumented-results/connected/debug/app.msgr.android.AddMembersScreenTest.html`,
  `jonasSelectedUnderRecentChatsIsAlreadyCheckedUnderContacts` passes on the 320x640 emulator (the test that went red
  in run 41019905554), and `app.msgr.android.GroupAddMembersTabScrollTest.html` passes.
- `ui-regression-nightly.yml` reports `state` == `active`, and on main it keeps `cron: '17 7 * * *'` with
  `workflow_dispatch`.
- The first scheduled nightly after the merge concludes `success`.

Readback before merge, from the default branch at 2026-10-30 and again at 2026-11-03 (a recorded observation, not a
live pass):
- `ui-regression-nightly.yml` (id 394864425) and `android-release.yml` (id 378129927) were `active`.
  `claude-quality-gate.yml` is `disabled_manually`, which only disables its own push/PR triggers. The nightly reaches
  it through `workflow_call`: run 41019905554 executed its jobs on 2026-10-30.
- Later nightlies at newer commits failed on other tests: `PrivacySettingsLoadTest` in 41284482323 and
  `LinkPreviewRoundTripTest` in 41406071740. These reds are not the Add members one, and each needs its own
  investigation. If the canary goes red on one of them, record the run as a failure of AC2. Do not count it as a pass,
  and do not attribute it to this repair. See "Later nightly runs" in `docs/evidence/msgr-17-5-android.md`.
- See `docs/evidence/msgr-17-5-android-nightly-config.json`.

Note, 2026-11-26 (MSGR-17.10-ANDROID; the obligation above is unchanged): the nightly entries now call the gate
with `skip-ui: true`, so a `ui-regression-nightly.yml` dispatch skips `full / instrumented` and uploads neither
`ui-regression-receipt-*` nor `instrumented-results`. Steps 1-4 can no longer be produced by a nightly dispatch; a
push/PR run (or a dispatch) of `claude-quality-gate.yml` itself carries them, and that workflow's own triggers were
`disabled_manually` at the 2026-10-30 readback.

## MSGR-17.10-ANDROID — nightly runs no UI suite (pending)

Not yet run; nothing here is claimed by local checks. This needs the merged commit on main and GitHub Actions, so
only an executed run records a pass. It is not required before opening the PR. Before merge, `test/test_ui_schedule.py`
(`nightly_ui_problems`, in the gate's `check` phase via root `uiScheduleCheck`) checks the committed job graph: the
gate's `workflow_call` input `skip-ui` (boolean, default false), `instrumented` gated by `if: ${{ !inputs.skip-ui }}`,
no emulator/`*AndroidTest`/managed-device token in any other gate job or in either nightly entry, `checks` ungated and
running `./gradlew build check`, `build` requiring `checks` success and `instrumented` skipped exactly under
`skip-ui`, and both nightly entries passing `skip-ui: true`. Evidence: `docs/evidence/msgr-17-10-android.md`.

Do not dispatch `android-release.yml` for this check: its `bundle` job distributes an APK to Firebase testers.

Actions and commands (`<merge-sha>` = the merge commit on main):
1. `gh workflow run ui-regression-nightly.yml --repo jonathan132c/msgr-android --ref main`.
2. `gh run list --repo jonathan132c/msgr-android --workflow ui-regression-nightly.yml --branch main -L 1 --json databaseId,headSha,event,url`.
   Then `gh run watch <run-id> --repo jonathan132c/msgr-android --exit-status`.
3. `gh run view <run-id> --repo jonathan132c/msgr-android --json conclusion,headSha,jobs --jq '{conclusion,headSha,jobs:[.jobs[]|{name,conclusion}]}'`.
4. `gh api repos/jonathan132c/msgr-android/actions/runs/<run-id>/artifacts --jq '[.artifacts[].name]'`.
5. First scheduled run after merge:
   `gh run list --repo jonathan132c/msgr-android --workflow ui-regression-nightly.yml --event schedule -L 1 --json databaseId,headSha,conclusion`,
   then step 3 for that run (and the same for `android-release.yml`'s first scheduled run: `regression / instrumented`
   skipped, `regression / checks` and `regression / build` success).
6. `gh api repos/jonathan132c/msgr-android/actions/workflows/ui-regression-nightly.yml --jq '{state,path}'`, and the
   same for `android-release.yml`.

Expected observations:
- `headSha` == `<merge-sha>` (or a later main commit for the scheduled run), run `conclusion` == `success`.
- `full / checks` == `success`, `full / instrumented` == `skipped` (not `success`: skipped is the measured
  discriminator), `full / build` == `success`.
- The artifact list holds `unit-coverage` and NO `ui-regression-receipt-*` and NO `instrumented-results`.
- The first scheduled run concludes `success` with `instrumented` skipped.
- Both workflows report `state` == `active`.

## MSGR-21.4-ANDROID — "New messages" pill on a real phone (pending)

Two phones, A (this build) and B, in one 1:1 conversation with at least 60 messages.
1. On A, scroll far up the history and keep a message in view. From B, send a message. A's list does not move; a pill
   reading "1 new message" shows centred above the composer. Send a second from B: "2 new messages".
2. Tap the pill: A lands on B's newest message and the pill is gone.
3. Scroll up again, receive one more, then scroll down by hand to the bottom: the pill goes when the bottom is reached.
4. Scroll up and send a text from A: the list scrolls to the bottom and no pill shows.
5. Leave and reopen the conversation, and scroll to load older history: no pill appears.
6. Compare the pill with the MessageMotion artboard's phone pane and the composer's accent Send button (fill, ink,
   44dp height). TalkBack reads the pill as a button with its count.

## MSGR-21.1-ANDROID — Message send and receive motion on a real phone (pending)

Two phones, A (this build, animations on) and B, in one 1:1 conversation; open the MessageMotion artboard
(design/msgr/MessageMotion.dc.html) beside A at "Slow motion" for comparison.
1. At the bottom, send a text from A. The field clears at once; the new bubble rises out of the composer area in the
   field's dark surface with light text, turns into the accent bubble about half-way, settles with a slight overshoot
   (~0.4 s), and the older messages glide up rather than jump.
2. From B, start typing, then send. On A the "is typing" row fades and lifts away, then B's bubble rises from below,
   fades in over its first third and settles with a small spring.
3. From B, send three messages back to back: on A they come in one after another, in order.
4. Scroll A far up and send from B: nothing moves, the "New messages" pill counts. Send from A: the list scrolls to the
   bottom and the sent bubble plays its lift.
5. Leave and reopen the conversation, rotate, and scroll to load older history: no row animates.
6. Settings > Accessibility > Remove animations on: a sent and a received message only fade in (~0.15 s), nothing
   moves, grows or changes colour; the typing row simply disappears.
7. Watch for jank (Profile GPU rendering or `adb shell dumpsys gfxinfo app.msgr.android`) during steps 1-3.

## MSGR-20.1-ANDROID — Message sounds on a real phone (pending)

Local tests use a recording player in place of SoundPool and read the channel back from the system; they cannot hear
a speaker. Two phones, A (this build, notification volume up) and B, in one 1:1 conversation.
1. Upgrade A from a build before MSGR-20.1 (with a notification posted once): after the upgrade, Settings > Apps >
   msgr > Notifications lists one "Messages" category; the old one is gone.
2. Background A. From B send a text: A's notification plays the bundled notification tone (not the system default).
   Repeat with A on its lock screen.
3. Open A on the chat list. From B send a text: message_incoming plays once (and the banner shows). Open B's chat on A
   and send again from B: the tone still plays once, with no banner.
4. From B send five texts as fast as possible: A plays one incoming tone for the burst.
5. On A send a text: message_outgoing plays once; nothing plays when B's delivery receipt arrives. Press Send on an
   empty composer: nothing. Send a picked photo: one tone; a file over 100 MiB (refused): none. A voice note: none.
6. Put A's ringer on vibrate, then silent: no in-app tone for an incoming or a sent message. Mute B's chat on A: no
   incoming tone. Turn on app lock and let it lock: no tone while authentication is required.
7. `adb logcat | grep -i msgr` across steps 2-6 shows no message text, guid or sender.

## MSGR-20.4-ANDROID — In-app sounds switch on a real phone (pending)

Local tests use a recording player and read the switch and the channel back from msgr.db and the system; they cannot
hear a speaker. InAppSoundsForceStopTest implements the real `am force-stop` check, the MSGR-20.4 proof in
scripts/device/force_stop_relaunch.py (`:app:forceStopRelaunch`, receipt build/force-stop-relaunch.json); its receipt
on the current repair remains pending controller execution. Step 4 also checks the audible half. Two phones,
A (this build, ringer normal, notification volume up) and B, in one
1:1 conversation. Not yet run; nothing here is claimed by local checks.
1. Fresh install of A: Settings > Privacy > Messages shows "In-app sounds" on, with the subtitle "Play a sound for
   messages you send and receive while the app is open. Notifications keep their sound.", between Link previews and Default timer.
2. Turn it off. On the chat list, have B send a text: no tone (the banner still shows). Send a text from A: no tone.
3. Without leaving the app, turn it back on and have B send: message_incoming plays once.
4. Turn it off again, then `adb shell am force-stop app.msgr.android`, check `adb shell pidof app.msgr.android` prints
   nothing, relaunch: Privacy shows the switch off, and an arrival on the chat list plays nothing.
5. With the switch still off, background A and have B send: the system notification posts and plays the bundled
   notification tone, as before (also on the lock screen).

## MSGR-22.1-ANDROID — Typing in the chat list on real phones (pending)

Local tests inject typing into the production runtime's typing map, measure the dots on a held clock and read the
row's semantics; they cannot judge the motion's feel, listen to TalkBack, or prove the group bytes match the iOS and
desktop builds. Three phones: A (this build, on the chat list), B and C (members of one group with A; B also has a
1:1 chat with A). Not yet run; nothing here is claimed by local checks.
1. On B start typing to A: A's B row reads "typing" in the accent colour with three bouncing dots; the time, unread
   badge, "@" and "Pinned" stay as they were. Stop typing on B (clear the field): the last preview returns. Type again
   and send: the new message's preview replaces "typing". Type, then leave B idle: the row returns after about 15 s.
2. Leave a draft in B's chat on A, go back to the list, then have B type: the row reads "typing"; when B stops, "Draft:
   …" returns.
3. In the group, have B type: "<B's first name> is typing"; then C too: "<B> and <C> are typing" (in that order). With a
   fourth member (or a linked device), three typers read "3 people are typing".
4. On A turn Privacy > typing indicators off: no row shows typing. Mute B's chat: B's row never shows typing.
5. Settings > Accessibility > Remove animations on A: the dots sit still, slightly dimmed, and the swap does not fade.
6. TalkBack on A while B types: focusing B's row reads "<name>, <time>, <n> unread, typing"; the list is not announced
   on each change; the dots are not read.
7. Put the ChatListTyping artboard (design/msgr/ChatListTyping.dc.html) beside A's list: text weight and colour, dot
   size, spacing and bounce match.
8. Cross-repo: an iOS (MSGR-22.2) or desktop (MSGR-22.3) member typing in the group shows on A, and A's typing shows on
   them — the `typing-started-group` vector bytes are the shared contract.

## MSGR-23.5-ANDROID — Story replies and reactions on real phones (pending)

Local tests prove the documents (one 1:1 envelope over a fake relay, byte-identical to iOS's vectors), the stored rows,
the rendered copy and the viewer's measured layout and focus-pause on a held clock; they cannot judge the real keyboard,
TalkBack, or that a real iOS / desktop peer renders what this build sends. Three phones: A (this build), B (Mara: has
posted a text story and a photo story; a 1:1 chat with A), C (a third member of the Tenants Union group with A and B).
Not yet run; nothing here is claimed by local checks.
1. On A open B's text story. The bar reads "Reply to <B's first name>…"; tap it: the keyboard opens and the progress bar
   stops; dismiss the keyboard (focus leaves): it continues.
2. Type "Count me in" and press Send on the keyboard: the field empties. In A's chat with B the bubble shows the quote
   "Story · <the story's first line>" above the text; on B the same message shows "Your story · <first line>".
3. On B's photo story tap "React ❤️": nothing else changes on A's screen; A's chat with B gains "You reacted ❤️ to <B's
   name>'s story"; B's chat with A gains "<A's name> reacted ❤️ to your story" and no reaction chip on any message.
4. Have B post a story to the Tenants Union group; on A reply from it: only B receives a message (C's chat list and the
   group conversation stay unchanged), in B's 1:1 chat with A.
5. Open B's story on A and only watch it (no Send, no React): B receives nothing.
6. 24 h after the story was posted (or after B turns Stories off and A's copy expires), B's quote reads "Story no longer
   available" in A's reply row.
7. TalkBack on A in the viewer: the field reads its placeholder; each button reads "React ❤️" / "React 😂" / "React 🔥".
8. Put the StoryViewer artboard (design/msgr/StoryViewer.dc.html) beside A's viewer: field height, radius, outline,
   button size and fill, gaps and the 30 dp bottom offset match.
9. Cross-repo: a reply and a ❤️ from an iOS (MSGR-23.6) build render on A as in 2-3, and A's render there — the
   `story-reply` / `story-reaction` vector bytes are the shared contract (desktop MSGR-23.7 pending its vectors).

## MSGR-25.3-ANDROID — Light theme following the device setting on a real phone (pending)

The instrumented proofs (ThemeFollowsSystemTest, LightModeWalkthroughTest) flip the emulator with `cmd uimode night`
and measure captured pixels; they cannot judge the light palette by eye, the pre-Compose window frame, or a vendor's
own dark-mode switch and schedule. One phone with this build, no Appearance choice ever made (none exists yet). Not yet
run; nothing here is claimed by local checks.
1. Settings > Display > Dark theme off, then cold-start msgr: the first frame and the chat list are light, the status
   bar icons dark. Dark theme on, cold start: everything dark as before this change.
2. With msgr open on a conversation, toggle Dark theme from the quick-settings tile and come back: the theme has
   switched, the draft, scroll position and open screen are unchanged (no relaunch). Toggle back.
3. In light mode walk the chat list, a conversation (incoming and sent bubbles, a quote, a voice note), its contact
   profile, Settings > Privacy, Stories, Calls, the New message sheet, a folder delete sheet and the Block dialog: every
   text and control is legible and nothing shows the dark background.
4. In light mode the call screen, the photo viewer, the view-once viewer and the story viewer are light too (nothing
   stays dark), a text story's header (name, position, Pause/More/Close, progress) stays white and legible on each of
   the six story colours, and the username and safety-number QR codes still scan from a second phone.
5. A Dark theme schedule (sunset to sunrise) crossing while msgr is open switches it live.

## MSGR-27.11-ANDROID — Blue accent and the accent fade on a real phone (pending)

AccentFadeTest samples captured pixels against tokens; it cannot judge the fade by eye against DesignSystem.dc.html,
nor a vendor's colour management. One phone with this build. Not yet run; nothing here is claimed by local checks.
1. In dark and in light mode compare the chat list (unread badge, selected folder chip, New message FAB), a
   conversation (sent bubble, send button, voice play button) and Settings > Privacy (switches on) with the design's
   fade: light blue at the top-start corner, deeper blue at the bottom-end, navy ink, no green anywhere.
2. With the phone language set to Arabic or Hebrew, the same surfaces start light at the top-RIGHT corner.
3. The username and safety-number QR codes (navy modules in dark mode) still scan from a second phone.

## MSGR-3.21-ANDROID — typing raises no notification on a backgrounded phone (pending)

Local tests prove the client half: a group typing now goes out tagged `typing` on every item (GroupTypingTest), the
notification gate refuses every typing outcome (NotificationGateTest, MessageNotifierTypingTest) and a typing envelope
drained by a content-free wake leaves the shade empty while a text through the same wake posts one
(TypingNotificationTest). They cannot show that the deployed relay sends no alert push for a `typing` item on the GROUP
route. Three phones on the live relay: A (this build, backgrounded, screen off), B (this build, a 1:1 chat with A), C
(this build); A, B and C in one group. Not yet run; nothing here is claimed by local checks.
1. On B type in the 1:1 chat with A for 20 s, clear the field, type again, then stop: A's screen stays off, no sound,
   no notification in A's shade. Then send "one": A shows exactly one notification for it.
2. In the group, have B type for 20 s, stop, type again, then stop: A's shade stays empty, with no sound or vibration.
   Then B sends "two" in the group: A shows exactly one notification for it.
3. Repeat 2 with A's app swiped away from recents (process killed): the same — only the text notifies.

## MSGR-25.2-ANDROID — Appearance setting on a real phone (pending)

The instrumented proofs (AppearanceSettingTest, AppearanceForceStopTest for Dark, AppearanceLightForceStopTest for
Light) drive the emulator with `cmd uimode night` and measure captured pixels. AC4's upgrade case is proven on the
emulator by a real install-over: scripts/device/upgrade_install.py installs an APK built from the merge-base with
origin/main, runs AppearanceUpgradeTest#stage in it, `adb install -r`s this build over it and runs #verify (receipt
build/upgrade-install.json). What stays manual: the first frame by eye, and an upgrade from a signed Play release on a
real phone. One phone. Not yet run; nothing here is claimed by local checks.
1. Install the previous release, register, set Dark theme on in Settings > Display, then install this build over it
   and open Settings > Appearance: System is selected and the app is dark; Dark theme off: the app turns light live.
2. With the phone dark, pick Light: the app turns light at once on the same screen (no relaunch, the tab bar and the
   Appearance screen stay put). With the phone light, pick Dark: dark at once.
3. With Dark picked and the phone light, swipe msgr away from recents and cold-start it: the chat list is dark (note
   whether the pre-Compose window frame flashes light first — the window theme can only follow the phone; the first
   Compose frame is already dark, from the synchronous `msgr.appearance` mirror) and
   Appearance shows Dark selected. Same with Light picked and the phone dark.
4. Pick System, then toggle Dark theme from the quick-settings tile while msgr shows a conversation: the theme
   switches live, the draft and scroll position unchanged.

## MSGR-26.2-ANDROID — Firebase release notes list the changes since the previous build (pending)

Not yet run; nothing here is claimed by local checks. Both observations need a real `android-release.yml` run on
GitHub Actions, which distributes a signed APK to Firebase testers, so neither is dispatched for a check: read the
next runs that happen anyway. Before merge, `test/test_nightly_release.py` (`ReleaseNotesTests`, run by the workflow's
"Verify nightly release configuration checks" step) runs `scripts/ci/release_notes.py` against throwaway histories and
pins the workflow wiring. Evidence: `docs/evidence/msgr-26-2-android.md`.

AC1 — at least two changes since the previously distributed build:
1. After two or more PRs merge to main, wait for the next scheduled run:
   `gh run list --repo jonathan132c/msgr-android --workflow android-release.yml --event schedule -L 1 --json databaseId,headSha,conclusion`.
2. `gh run view <run-id> --repo jonathan132c/msgr-android --log` and read the bundle job's
   "Derive release notes since the previous distributed build" step: `Release notes set for this build:` then the notes.
3. Firebase console → App Distribution → the release for build `<run-number>` → Release notes.

Expected: the three header lines, `Changes since the previously distributed build (<prev-sha>):`, then exactly one
`- <PR title>` bullet per PR merged since `<prev-sha>` (the previous successful run's `headSha`), newest first, with no
`::warning::release notes:` line in the step log; the console shows the same text.

AC2 — no changes since the previously distributed build:
1. The first scheduled run after a day with no merge to main (its `headSha` equals the previous successful run's).
2. Read the same step log and the console release notes.

Expected: the header lines then `No changes since the previously distributed build (<sha>).`, a
`::warning::release notes: No changes since …` annotation on the run, and the console notes are that text, never empty.

## MSGR-29.1-ANDROID — chat background from the real photo picker, across a real force-stop (pending)

ConversationBackgroundRouteTest answers the route's own PickVisualMedia launcher through a stub ActivityResultRegistry
and restarts by closing the activity and msgr.db; it cannot show the system photo picker sheet, a true process kill,
or how a photo looks behind the bubbles. One phone with this build and a few photos (one portrait, one with location).
Not yet run; nothing here is claimed by local checks.
1. Open a conversation with a few messages. Long-press the empty area beside them (no bubble): the "Chat background options" sheet
   offers "Change chat background" only. Long-press a bubble: its reaction menu opens, never the sheet.
2. Tap "Change chat background": the system photo picker opens showing photos only (no videos) and asks for no
   permission. Pick the portrait photo: it fills the area behind the messages, upright; the header, the composer, every
   bubble and its time stay on their own solid surfaces and read clearly. Repeat from the header's three-dot menu with
   another photo: it replaces the first. Cancel the picker once: nothing changes.
3. Open a different conversation: its background is the default.
4. `adb shell am force-stop app.msgr.android`, relaunch, unlock if app lock is on, open the first conversation: the
   photo is still its background.
5. Long-press the background (or use the three-dot menu) → "Remove chat background": the default background returns,
   and stays after another force-stop and relaunch. Delete that conversation from the chat list after setting a
   background again: nothing of it remains (the row goes with the conversation, inside msgr.db).

## MSGR-19.4-ANDROID — reaction notifications between two phones (pending)

Local tests prove the client half: the receiver signals only a peer's new or changed reaction to a message this
account authored (core ReactionReceiveSignalTest), the notifier and banner compose "<name> liked your comment / photo /
file" on the device from the decrypted reaction (superseded by MSGR-5.25-ANDROID's "<name> liked / disliked / loves /
reacted to your message", below; app MessageNotifierReactionTest, NotificationGateTest), and a reaction
drained by a content-free wake posts it while its relay traffic carries no name, text or emoji in plaintext
(ReactionNotificationTest, incl. the user's own reaction synced from a sibling device; banner: InAppBannerReactionTest).
They cannot show a real FCM push, a real linked tablet or the lock screen. Two
phones on the live relay: A (this build) and B (this build), a 1:1 chat between them. Not yet run; nothing here is
claimed by local checks.
1. A sends B a text, a photo and a PDF, then backgrounds msgr (screen off). B reacts to each: A shows a reaction
   notification titled with B's profile name (also when A gave B a nickname; its comment / photo / file wording was
   superseded by MSGR-5.25-ANDROID, below), one reaction notification for the chat (each replaces the last), shown
   beside — never replacing — an unread message notification from B. On A's lock screen each shows only "msgr" / "New message".
2. B changes one reaction to another emoji: A notifies again. B removes it, then adds it again: the remove is silent,
   the add notifies. B reacts to a message B sent: A shows nothing.
3. A, on a linked tablet, reacts to B's message and to A's own message: A's phone shows nothing.
4. A opens msgr on a different chat and B reacts to A's text: the in-app banner shows the same title and text, with no
   tone and no shade entry; with B's chat open instead, nothing shows.
5. Privacy → "Show message previews in notifications" off, B reacts: A shows "msgr" / "New message".

## MSGR-28.3-ANDROID — sharing into msgr from real apps (pending)

ShareFlowTest, SharePlaintextLeakTest and ShareSheetDriveTest prove the share on the emulator: the production filters,
msgr chosen inside the real system chooser for text, a URL and a photo (by the chooser's accessibility click, since the
API 35 image drops injected touches into the chooser), the picker, the composer handoff and the encrypted send, with
no plaintext copy on disk. They cannot show real third-party senders (their own MIME labels, URI grants and chooser
layouts), a finger tap, app lock in the sender's task, or a real recipient. Two phones on the live relay: A (this build) and B, a 1:1 chat between them.
Not yet run; nothing here is claimed by local checks.
1. On A, open the gallery (Google Photos or Files), pick one photo, tap Share: msgr is listed. Choose it: the "Send to"
   picker lists A's chats (no blocked chat, no message request). Pick B: the photo shows in the preview sheet with
   "View once"; tap Send. B receives the photo; it carries no location.
2. In Chrome on A, open any page, Share → msgr → B: the page's URL is in the composer, unchanged and unsent. Edit it
   if you like, tap Send: B receives it as a normal text (with a link preview if Link previews is on).
3. From Keep or Messages, share plain text → msgr → B: the exact text is in the composer; Send delivers it.
4. Turn app lock on, lock A, share from Chrome: the lock prompt shows before the picker, in the sender's task. Cancel
   the picker once: nothing is sent and msgr opens no chat.
5. With msgr already open on a chat, share from the gallery: the picker shows; after the send, Back returns to the
   sending app. Reopening msgr from Recents does not ask again.
6. After steps 1-3, `adb shell run-as app.msgr.android ls -R cache files` and `adb shell ls -R
   /sdcard/Android/data/app.msgr.android` show no copy of the photo or text outside files/attachments (ciphertext).

## MSGR-28.2-ANDROID — direct-share targets in the share sheet's suggestion row (pending)

ShareShortcutsPublishTest proves the shortcuts are published from msgr.db (recent chats first, blocked/request/Note to
Self left out, re-published on a new message, no message content in any field), and ShareDirectFlowTest proves the
exact intent of a direct-share tap lands the text or photo in that chat with no picker and sends it encrypted. Its
driven case taps the suggestion row in the emulator's real chooser only when the system draws that row; the row is
ranked by the system and launcher, so a real phone is still needed. Two phones on the live relay: A (this build) and
B, a 1:1 chat between them. Not yet run; nothing here is claimed by local checks.
1. On A, send B a message, then leave msgr (Home). Open Chrome on any page, tap Share: the share sheet's top row shows
   "B's name" with B's avatar (or initials) and a small msgr badge.
2. Tap it: msgr opens straight into the chat with B — no "Send to" picker — with the page URL in the composer, unsent.
   Tap Send: B receives it as a normal text.
3. From the gallery, share one photo and tap B in the suggestion row: the photo shows in B's preview sheet; Send
   delivers it encrypted (no location).
4. Long-press the msgr launcher icon: B's chat may be listed; tapping it opens that chat. Neither the share sheet nor
   the launcher shows any message text — only the name and picture.
5. Block B, share again: B is gone from the suggestion row after the next chat change. A stale row (tapped before the
   launcher refreshed) opens the picker, not B's chat.
6. With app lock on and A locked, tap B in the suggestion row: the lock prompt shows first; after unlocking, B's chat
   opens with the content.

## MSGR-27.2-ANDROID — 1dp press growth on every button, by feel on a real phone (pending)

PressIndicationTest / PressIndicationSweepTest read the drawn shape through the press probe on a paused emulator
clock; they cannot judge how the press feels under a finger. One phone with this build. Not yet run; nothing here is
claimed by local checks.
1. In dark and in light mode, press and hold "Turn on backups" (Settings > Privacy > Secure backups), the New message
   FAB, the selected folder chip and a sent bubble: each fill swells by a hair on every side with a quick, slightly
   springy settle, no ripple wave, and nothing beside it moves. Release: it settles back.
2. Hold a header icon (chat list camera / more) and a dialog's Cancel: a raised-grey shape shows behind it while held.
3. Hold a chat row with an unread badge, a Privacy row with its switch on, a checked Add-members row and the selected
   Timer row: the badge, track, box and dot swell with the row's press.
4. Turn on Settings > Accessibility > Remove animations, repeat 1: the grown shape appears and goes at once.

## MSGR-27.18-ANDROID — the neutral fade on a real phone (pending)

NeutralFadeTest samples captured pixels against tokens on the emulator; it cannot judge the subtle fade by eye against
DesignSystem.dc.html, nor a vendor's colour management. One phone with this build. Not yet run; nothing here is claimed
by local checks.
1. In dark and in light mode compare the chat list header buttons and unselected folder chips (outline kept), a
   received message bubble, the contact profile's Message/Voice/Video cards, a pinned-message bar and a Cancel button
   with the design: lighter at the top-start corner, slightly darker at the bottom-end, text legible on both ends.
2. With the phone language set to Arabic or Hebrew, a received bubble starts lighter at the top-RIGHT corner.
3. A disabled card (the contact profile's Voice while calls are unavailable) looks flat and dimmed, and nothing grows
   when it is held.
4. A chat row, a settings row and the selected folder chip look exactly as before.

## MSGR-27.5-ANDROID — press growth on rows and cards, by feel on a real phone (pending)

PressRowSweepTest / PressRowMotionTest read the drawn shape through the press probe and rendered pixels on a paused
emulator clock; they cannot judge how a press feels under a finger. One phone with this build. Not yet run; nothing
here is claimed by local checks.
1. In dark and in light mode, press and hold a chat row, a Privacy row, a Find contacts match, a group member row, a
   story row, the My story card, the message-request card and the contact profile's Voice card: a raised (or the
   card's own) fill swells by a hair past every edge, no ripple wave, and the rows above and below do not move.
2. Long-press a message and hold Reply, Pin, a quick-reaction emoji and "+": each shows the raised press growing past
   its rounded edge instead of being cut at it.
3. Hold a bottom tab: the raised pill shows around its icon.
4. Turn on Settings > Accessibility > Remove animations, repeat 1: the grown shape appears and goes at once.

## MSGR-27.14-ANDROID — monochrome accent and grey received bubbles on a real phone (pending)

MonochromeTokensTest computes the contrast matrix from the committed tokens and MonochromeAccentRenderTest samples
rendered pixels on the emulator; neither judges the look by eye against the design of record (a claude.ai artifact the
lane never fetches) nor a vendor's colour management. One phone with this build. Not yet run; nothing here is claimed
by local checks.
1. In dark mode: primary buttons, sent bubbles, unread badges, the selected folder chip, switches on and checked boxes
   are a white-to-light-grey fade with near-black labels; received bubbles are a mid-grey fade with a light-grey
   timestamp; no blue or green remains anywhere (chat list, conversation, Settings, Privacy, Backups, Username QR card).
2. In light mode: the same surfaces are a charcoal-to-near-black fade with white labels; received bubbles a pale grey
   fade with a dark-grey timestamp.
3. A verified contact's badge (chat list, conversation header, contact profile) is the accent fade with the check in
   the label colour and a ring in the screen background, in both themes.
4. Settings > Appearance: switch System, Light and Dark while a conversation is open behind it; every accent surface
   follows at once, without a relaunch.
5. Settings > Accessibility > Remove animations on: holding a primary button shows the grown press at once, no
   animation.

## MSGR-31.3-ANDROID — Camera warm start under 500 ms

The instrumented camera suites run over a fake camera on the emulator: they cannot time a real lens opening, show a
real flash firing only in low light, the front lens's white screen flash lighting a face, pinch-zoom feel, real
tap-to-focus optics, the system Photo Picker sheet, or the screen against the design of record
(design/msgr/Camera.dc.html). Not yet run; nothing here is claimed by local checks.

Preconditions: a mid-range Android phone (e.g. a Pixel 6a class device, Android 13 or later) with this build installed,
registered and onboarded; CAMERA already allowed for msgr; the app open on the chat list; a stopwatch or a screen
recording at 60 fps or more.

1. Tap Camera in the chat list header, wait for the live picture, then tap Close camera: this is the first (cold) open
   of the session and is not timed.
2. Start the screen recording. Tap Camera in the chat list header again (the second open in the same session).
3. In the recording, count the frames from the frame where the Camera button shows its press to the first frame of
   live picture in the viewfinder.

Expected: the second open shows the first live frame less than 500 ms after the tap (fewer than 30 frames at 60 fps),
with the rear lens at 1×, the 1× pill white with dark ink and the Photo pill selected.

Also, on the same phone:

4. In a dark room with Flash Auto, take a rear photo: the flash fires; in daylight it does not. Flash On fires every
   time; Flash Off never. Switch to the front camera with Flash On: the whole screen turns white while the photo is
   taken.
5. Pinch on the viewfinder: the zoom moves smoothly between the pills, and the nearest pill is marked. Tap the
   viewfinder: the 78 dp focus square shows for about a second; hold: it stays until the next tap.
6. Tap the photo tile: the system Photo Picker opens with no permission prompt; a picked photo opens in the review.
7. After a capture, Back returns to the camera; `adb shell run-as app.msgr.android ls cache/captures` is empty and the
   gallery shows no new photo. Force-stop the app during a capture, relaunch: the directory is empty again.
8. Compare the screen (dark and light device theme) against design/msgr/Camera.dc.html: always-dark chrome, the
   188 dp control area with 28 dp bottom corners, the top row 54 dp from the top.

## MSGR-31.5-ANDROID — Video capture on a real phone (pending)

The instrumented suites record over a fake camera that writes fixture bytes: they cannot show a real clip, real sound,
a real incoming call or screen lock, the torch, a lens flip inside one real file, or the real one-minute limit on the
wall clock. Not yet run; nothing here is claimed by local checks.

Preconditions: an Android phone (Android 13 or later) with this build installed, registered and onboarded; CAMERA
allowed for msgr; RECORD_AUDIO not yet granted (Settings > Apps > msgr > Permissions > Microphone: Ask every time or
Don't allow); a second phone to call it; `adb` attached.

1. Open Camera, tap Video. The shutter's disc turns red (the warn fade) and the hint reads "Tap to record". Tap the
   shutter: the microphone prompt appears once. Allow it. Recording starts: the disc becomes a small rounded square,
   the status chip shows a pulsing red dot and "00:01 / 01:00" in a monospaced font, and the hint reads "Tap to stop.
   Up to 1 minute." Tap again: the review opens with "Your video".
2. With TalkBack on, repeat step 1: TalkBack says "Recording started", "10 seconds left" at 00:50 and "Recording
   stopped"; the shutter reads "Start recording" / "Stop recording". With Remove animations on, the dot does not pulse
   and the shutter changes shape at once.
3. Let a recording run untouched: it stops by itself at 01:00 and opens the review.
4. With the microphone refused, record in Video mode: the chip also reads "Recording without sound"; the clip (once
   MSGR-31.7 plays it) is silent.
5. In Photo mode, hold the shutter: recording starts after the long-press delay; drag the finger up: the zoom rises;
   release: the review opens. A quick tap still takes a photo.
6. While recording on the rear camera with Flash On, the flash stays lit as a torch; it goes off when the recording
   stops or the front camera is chosen.
7. While recording, tap Switch to front camera, then stop: `adb shell run-as app.msgr.android ls cache/captures` lists
   ONE `<id>.video` file (one continuous clip).
8. While recording, call the phone from the second phone; separately, press the power button to lock the screen;
   separately, press Home: each stops the recording, and the review shows the clip when msgr is back.
9. After any capture, `adb shell run-as app.msgr.android ls no_backup/captures-rec` is empty (the plaintext recorder
   file is gone) and the gallery shows no new video. Force-stop during a recording and relaunch: both `cache/captures`
   and `no_backup/captures-rec` are empty.
10. Compare the recording state against design/msgr/Camera.dc.html (dark and light device theme).

## MSGR-31.13-ANDROID — msgr QR codes scanned by the real camera (pending)

The instrumented QR suites feed ZXing-encoded fixture frames through the production decoder to a fake camera; they do
not point a real lens at a printed or on-screen code, hear TalkBack, or reach the real relay. Not yet run; nothing here
is claimed by local checks.

Preconditions: two phones with this build, both registered (A and B), and a desktop showing a link QR code
(MSGR-7.2's `msgr://link?…`); B has a username and has shared it (Settings → Username → Share link, shown as a QR on
B's screen); A is in a group with invite links on (Group info → Invite link, shown as a QR); A and B have messaged
once; TalkBack available on A.

1. On A, open Camera from the chat list and point it at the desktop's link code: within about a second "Link this
   desktop" appears above the zoom pills. Tap it: the confirm screen asks for a device name and warns that the device
   will see your messages. Cancel: the desktop shows nothing linked. Scan again, tap Link this device: it links.
2. Point A at B's username QR: "Add <B's name>" (or "Add <username>" when A has no profile of B). Tap it: B's contact
   profile opens; Message opens the chat with B.
3. Point A at a group invite QR from a group A is not in: "Join group". Tap it: the preview offers Join; Join joins
   (or waits for approval). Have the admin reset the link, then scan the old code and tap Join: the join POST answers
   404 (410 alike), and the preview says "This invite is no longer valid" with no Join.
4. Point A at B's safety-number QR (B: chat with A → contact profile → Verify safety number): "Verify safety number".
   Tap it: "Safety number matches <B's name>"; A's Verify screen for B still shows Not verified.
5. Point A at a QR code of `https://example.com`: the chip shows the URL with Copy only; tapping the text does nothing;
   Copy puts it on the clipboard; no browser opens.
6. With a chip showing, tap the shutter: the photo is taken and its review opens.
7. With TalkBack on, scan any msgr code: TalkBack says "QR code found: …" without moving focus; the chip is announced as
   a button.

## MSGR-33.13-ANDROID — a disbanded group wiped from a real phone (pending)

The JVM suites (GroupDisbandTest over FakeGroupServer, GroupWipeTest over the real DAOs on Robolectric's SQLite) and
SqlGroupStoreContractTest's wipe case on the emulator prove the receive rule and the wipe. A live disband needs the
relay's `DELETE /v1/groups/{id}` (MSGR-33.1-SERVER) and a sending client (the later Disband action), neither available
to this ticket. Not yet run; nothing here is claimed by local checks.

Preconditions: a relay with MSGR-33.1-SERVER; phone B with this build in a group with admin A (any client that can
disband), the group holding a photo, a reaction, a pin and a draft on B; B backgrounded with an unread group message
notification showing.

1. A disbands the group. B (foreground or on its next connect) loses the group from the chat list; its notification
   leaves the shade; no chat or message request from A appears.
2. On B, `adb shell run-as app.msgr.android ls files/attachments` lists no directory for the group's photo message.
3. Turn B's network off, have A disband a second group, turn B's network on while msgr is backgrounded, then open
   msgr: the second group disappears on that connect.
4. A group B has merely left (403) stays read-only in the list; one A did not disband stays untouched.

## MSGR-6.14-ANDROID — a group photo between iOS and Android phones (pending)

The JVM suites prove both halves against the fake relay: iOS's `attachment-group` vector decodes and re-encodes byte
for byte (ContentSchemaVectorsTest), an active member's group photo is stored Pending in the group
(GroupAttachmentReceiveTest), a stranger's writes no row (GroupReceiveGuardsTest), and a photo sent through the
composer's funnel is uploaded once and carried by one PUT /groups/{id}/messages to every member, who downloads the same
bytes (GroupAttachmentSendTest). They cannot show a real iPhone's photo arriving, the image drawn on a real screen, or
the live relay's fan-out. Not yet run; nothing here is claimed by local checks.

Preconditions: the live relay; an iPhone with a build carrying MSGR-6.12-IOS and two Android phones A and B with this
build, all three in one group (the MSGR-6.2 three-device procedure above).

1. On the iPhone, send a photo with the caption "Meeting notes" to the group. On A and B the group shows the photo, not
   "Unsupported message"; it downloads and opens full screen in the image viewer. The caption is not drawn (this build
   does not show attachment captions).
2. On A, attach a photo from the gallery and send it to the group: A's bubble reaches Sent; B and the iPhone show it.
   Repeat from the camera and from the share sheet (MSGR-28.3) into the group: same result.
3. Turn A's network off and send a photo to the group: the send fails at once (no bubble left Sending, no Outbox
   retries); turn the network on and send again: it reaches Sent.
4. Remove B from the group on A, then send a photo from A: B receives nothing.

## MSGR-33.3-ANDROID — Disband a group across devices

The JVM suites prove the admin side against the fake relay: GroupDisbandSendTest (one DELETE, one groupDisband per
other roster device incl. the admin's own linked device, each confirmed and wiped by that device's receive path; a 403
or no answer sends and deletes nothing; a 404 is the existing wipe), GroupDisbandWipeTest (the real DAOs on
Robolectric's SQLite: rows, keys and attachment files gone after a 204, all kept after a 403 or no answer); the
instrumented GroupDisbandScreenTest proves the row, the dialog and its messages. A live disband needs the relay's
`DELETE /v1/groups/{id}` (MSGR-33.1-SERVER). Not yet run (pending MSGR-33.1-SERVER); nothing here is claimed by local
checks.

Preconditions: a relay with MSGR-33.1-SERVER; phone A with this build, admin of a group "Disband test" with member
phones B and C, A also having a linked device A2 (MSGR-7.2); the group holding a photo, a reaction and a pin on every
device; B backgrounded with an unread group notification showing.

1. On C (a plain member), open the group, tap the header, scroll Group info to the bottom: "Leave group" is there,
   "Disband group" is not.
2. On A, open Group info: "Disband group" is the last row, below "Leave group", in the destructive colour. Tap it: the
   dialog reads "Disband Disband test?", "This deletes the group and all of its messages and media from every member's
   devices. This can't be undone.", with "Cancel" and "Disband". Tap "Cancel": the dialog closes; the group is
   unchanged on every device.
3. Turn A's network off, tap "Disband group" → "Disband": a progress indicator shows, then "Couldn't disband the group.
   Try again."; the group is unchanged on every device. Turn the network back on.
4. On A, tap "Disband group" → "Disband": a progress indicator shows, then A returns to the chat list without the
   group. A2, B and C each lose the group from the chat list (B on its next connect); B's notification leaves the
   shade; no 1:1 chat, message request or notification from A appears on any device.
5. On each Android device, `adb shell run-as app.msgr.android ls files/attachments` lists no directory for the group's
   photo message.
6. Have the relay demote A to member while A's Group info still shows the row, then tap "Disband group" → "Disband" on
   A: "Only admins can disband this group"; nothing changes on any device.

## MSGR-31.19-ANDROID — Review and send from a real camera to real phones (pending)

The JVM and emulator suites prove the pipeline against fakes: CaptureSendTest (one upload, one separately encrypted
message per chat carrying the same pointer and caption, the chat list's order and sending ticks, a failing chat Failed
and retryable, a group and a 1:1 together, My story through the story seam), CaptureSendLogTest (no caption, recipient or
image byte in any log line), Mp4MetadataTest, CameraSendMetadataTest (a photo with GPS, device and timestamp tags and a
clip with a location box and a creation time leave with none, read back with ExifInterface and MediaMetadataRetriever),
CameraSendScreenTest and CameraDiscardTest. They cannot show a real camera capture with a real GPS fix, the same
capture reaching real phones, a real story audience, or how a large clip behaves on a real device (it is re-muxed
through a decrypting stream and not scaled to 1280x720). Not yet run; nothing here is claimed by local checks.

Preconditions: the live relay; phones A (this build, location services on, the camera app's GPS tagging on) and B, C
(this build) with accepted chats with A, and a group "Tenants Union" holding A, B and C; A has Stories on and at least
one other accepted contact.

1. On A, open the camera, take a photo, and on the review tap Send to: "Choose who to send to" is disabled. Pick B, C
   and the group, type "Lunch at Rosa's" in the message field: Send reads "Send to 3". Tap it: the review shows its
   progress ring, then the chat list opens with the three chats on top, each with a sending tick that clears.
2. On B, C and a group member, the photo arrives and downloads; save it from B's phone through a file export (or read
   it with `adb pull` of a debug build's decrypted copy) and check no EXIF at all: no GPS, Make, Model or dates.
3. Record a 10 s clip with a geotag-capable phone, send it to B only: the same, and `ffprobe` of the received clip shows
   no `location`, no `creation_time` and no `udta` atom, with the audio and video tracks intact and upright.
4. Pick My story and B: B gets the photo as a message, and the story appears for A's accepted contacts (and not for a
   blocked or request contact); a second phone D that A has not accepted sees nothing.
5. Turn A's network off after tapping Send with B picked: the review stays up with the error line and the capture is
   kept; turn the network on and tap Send again: it goes once. Then pick B and C, and have the relay refuse only C
   (block A's route to C): C's chat shows the usual "Not sent" retry state and the chat list shows its mark; B's is fine.
6. With a capture on screen press Back: "Discard photo?" shows once; Back again keeps editing; Back then Discard returns
   to the chat list; the app's cache/captures and noBackupFilesDir/captures-rec are empty (`adb shell run-as`). Retake
   returns to the camera with no question.
7. Set the system font to the largest size and open the review: the sheet stays 330dp tall, its text grows, and Send
   stays on screen. TalkBack reads each recipient as a checkbox with its name, and Send as "Send to N".

## MSGR-31.20-ANDROID — View once from the camera to real phones (pending)

The JVM and emulator suites prove the send against fakes and the toggle's pixels, bounds and semantics on one emulator
(CaptureSendViewOnceTest, CameraViewOnceScreenTest, CameraSendViewOnceFlowTest). They cannot show TalkBack's speech, a
real photo reaching two real phones, or how the toggle compares with the artboard. Not yet run; nothing here is claimed
by local checks. Preconditions: phone A (this build, Stories on), phones B and C (this build, or iOS for the receiver
half) with accepted chats with A.

1. On A, take a photo and open the review. Turn TalkBack on: the toggle next to the message field reads "View once off,
   Switch"; double tap: it reads "View once on", turns white with a dark "1", and the sheet note reads "View once: not
   available for stories". My story is dimmed and reads "Not available for view-once"; tapping it does nothing.
2. Pick My story first and then turn View once on: My story is unchecked and Send does not count it; turn View once off
   again: My story is checked and counted again.
3. With View once on, type "Lunch" and send to B and C. On each, the photo arrives as a view-once row; open it once (the
   photo shows), close it: the row reads "Photo viewed" and a second tap does nothing. Check no caption is left on the row.
4. Check A's chat with B: the row is a view-once row with nothing to open. Nothing of the photo is in A's chat media.
5. Compare the toggle side by side with design/msgr/CameraSend.dc.html (44dp circle, white .95 / chip fill, bold mono "1").
6. Open a recorded clip on the review: no View once toggle is shown.

## MSGR-31.7-ANDROID — HD from the camera on real phones, and the server's default (pending)

The JVM and emulator suites prove the default rule over a stub config, the strip's sizes and metadata on fixtures, the
toggle's pixels, bounds and semantics, and that launching the app asks for the config (HdDefaultsTest,
CameraHdDefaultTest, CameraSendHdFlowTest, CameraHdScreenTest, CameraHdDefaultLaunchTest). They cannot show TalkBack's
speech, a real high-megapixel camera or FHD clip, a live MSGR-31.1-SERVER answer, or how the toggle compares with the
artboard. Not yet run; nothing here is claimed by local checks. Preconditions: phone A (this build), phone B with an
accepted chat with A, a staging server whose GET /v1/config answers `{"media":{"hdDefault":true}}` (then false).

1. With `hdDefault` true on the server, force-stop A and launch it, then open the camera and take a photo: on the review
   the toggle next to View once is white with a dark "HD". With TalkBack on it reads "High quality on, Switch"; double tap:
   "High quality off", the chip look with a white "HD". Take another photo: HD starts on again.
2. Switch the server to `hdDefault` false, launch A again: HD starts off. Turn the phone's network off, force-stop and
   launch A: a photo's HD starts off (the cached false). Repeat with the server on true, then network off: HD starts on.
3. On a phone whose camera takes photos wider than 4096 px, send one with HD on to B, then one with HD off: B's copies
   differ in pixel size (HD at the camera's size, off no wider than 4096 px) and neither carries a location or a camera
   model (open Details on B; or save and read the EXIF on a computer). A photo too large for the phone's memory must
   fail with "could not be sent" and stay on the review, not arrive smaller.
4. Record a 1080p clip, send it with HD on: B's copy plays at 1920x1080 with sound and no location or creation date. Send
   another with HD off: it plays at 1280x720.
5. Send one HD photo to My story and a chat together: both carry the original size. Turn View once on with HD on: the
   photo arrives as a view-once row.
6. Compare the toggle side by side with design/msgr/CameraSend.dc.html (44dp pill, white .95 / chip fill, bold Hanken
   "HD"; the artboard's pill is about 41dp wide, this one is held to 44dp).

## MSGR-31.22-ANDROID — Crop and rotate and Draw on the camera's review, on real phones (pending)

The JVM and emulator suites prove the edit list and its geometry, the send pipeline's order and byte identity, the
toolbar's semantics and measured sizes, and the flattened pixels the relay delivers (PhotoEditsTest, EditGeometryTest,
CaptureSendPipelineTest, CameraEditToolbarTest, CameraEditDiscardTest, CameraSendEditFlowTest, CameraEditFlattenTest). They
cannot show TalkBack's speech, a real camera's photo, the feel of drawing with a finger, or how the screen compares with the
artboard; the crop frame, the ratio chips, Rotate, the pen panel and Undo stroke are ticket-derived (the artboard draws only
the two toolbar chips). Not yet run; nothing here is claimed by local checks. Preconditions: phone A (this build) and phone B
with an accepted chat with A.

1. On A, take a photo and open the review. With TalkBack on, the toolbar reads "Crop and rotate, Switch, off" and "Draw,
   Switch, off"; double tap Draw: "on", and "Undo stroke" appears, dimmed and read as unavailable. Draw a line with a finger
   in each of the three pen widths and a few colours, including the dark green on a dark photo (the palette's tint-green is
   very dark: confirm the outline keeps its swatch and its strokes readable, or raise it as a design question). Undo stroke
   takes back the last line only.
2. Turn Crop and rotate on: the whole photo shows under a frame. Pick each ratio; drag a corner in Free; tap Rotate four
   times. Check the frame is square for Square and that the handles are easy to grab. Then turn a tool off and on: the
   edits stay; swipe down on the photo with a tool on: nothing asks to discard.
3. With edits made, tap Retake: the camera shows and the next photo has no edits. Take another, make edits, system Back,
   Discard: the chat list. Open Android's file view of the app's cache (or `adb shell run-as`): no capture is left.
4. Send an edited photo to B (a crop, a turn and a stroke): B's copy is the cropped, turned, drawn-on image, with no camera
   model or location (Details, or the EXIF on a computer). Send it to My story together with a chat: the story shows the
   same edited image. Turn HD on and send a large edited photo: it arrives at the camera's size, edited.
5. Force a failed send after a flatten (airplane mode during Send, then a retry with the network back): the review still
   shows the edited picture once, the edits are not drawn twice, and the retry sends.
6. Open a recorded clip on the review: only Add text is shown (MSGR-31.23-ANDROID; neither Crop and rotate nor Draw).
7. Compare the two toolbar chips side by side with design/msgr/CameraSend.dc.html (44dp, radius 15, "⌗" and "✎" in bold
   Bricolage 15sp, white .95 with a dark glyph while on).

## MSGR-31.23-ANDROID — Add text on a photo and on a recorded clip, on real phones (pending)

The JVM and emulator suites prove the edit list's text rules, the shared painter's pixels (a photo's flatten and a clip's
decoded mid-frame), the Transformer export count, the toolbar's semantics and measured sizes, the drag and pinch through
the real gesture layer and the discard path (PhotoEditsTextTest, CaptureSendPipelineTest, CameraTextToolbarTest,
CameraTextGestureTest, CameraTextDiscardTest, CameraSendTextFlowTest, CameraSendVideoTextFlowTest, CameraEditFlattenTest).
They cannot show a real camera's portrait clip on a hardware encoder, TalkBack's speech, or how the text looks against the
artboard: the artboard draws only the "Aa" chip, so the text's size, ink, entry field and limits are ticket-derived. Not
yet run; nothing here is claimed by local checks. Phone A (this build) and phone B with an accepted chat with A.

1. On A, take a photo, tap Add text with TalkBack on: "Add text, Switch, off", then "on" and the keyboard opens on a field.
   Type a few words, tap Done: the words sit in the middle of the photo. Drag them, then pinch two fingers to resize; send
   to B: B's copy has the words where and as large as A's preview showed, in the app's heading typeface.
2. Record a PORTRAIT clip with the real camera (hold the phone upright), open the review: only Add text is offered. Add text,
   place it, send to B: B's clip plays upright with the words at the same place from first to last frame. Repeat with HD on
   and with a 1080p clip; the send finishes (a long clip takes a while) and B's copy has no location or creation date.
3. With text added, tap Retake: the camera shows; take another capture: Add text is off and no text carried over.
4. With the keyboard open on a text field, press the system Back once: only the keyboard closes; press again: "Discard
   photo?" (or "Discard video?"). Drag and pinch have no TalkBack alternative yet: note how that reads with TalkBack on.
5. Send a clip with text in airplane mode, then bring the network back and retry: the preview shows the text once (the
   clip already carries it) and B's copy has it once, not twice.
6. Compare the Add text chip with design/msgr/CameraSend.dc.html (44dp, radius 15, "Aa" in bold Bricolage 15sp, white .95
   with a dark glyph while on), and judge the text's look and size and the entry field, which the artboard does not draw.

## MSGR-11.259-ANDROID — the review's one photo node and Free crop's edge actions with TalkBack (pending)

CameraEditAccessibilityTest proves the semantics (one photo node named "Your photo" or "Photo with edits"; the Free
frame's "Crop frame" description, spoken edges and eight custom actions, each moving the stored rectangle and the measured
frame by 5 %), and CameraEditPreviewCostTest the paint work of a held drag. They cannot show what TalkBack or Switch
Access actually speaks and offers on a phone, nor how a long drag feels. Not yet run; nothing here is claimed by local
checks. Precondition: phone A (this build) with TalkBack on.

1. Take a photo and open the review. TalkBack focus lands on one photo element, read "Your photo". Turn Crop and rotate
   or Draw on with no edit: still one photo element, still "Your photo" (no second "Photo with edits"). Draw a line: the
   one element now reads "Photo with edits"; Undo stroke and turn Draw off: back to "Your photo".
2. Turn Crop and rotate on, choose Free. Focus the frame: "Crop frame", then its state ("Left 0%, top 0%, right 100%,
   bottom 100%"). Open the actions menu (the local context menu, or Switch Access's action list): eight "Move <edge>
   <direction>" entries. Run "Move left edge right": the frame's left edge moves in by about a twentieth of the photo and
   the state reads "Left 5%". Repeat on every edge, in and out; an edge at the photo's border or 10 % from the opposite
   edge does nothing (the entry reports no change).
3. Choose Square: the frame offers no actions. Back to Free: they return. Send while a tool is on: the actions are gone
   while the send runs.
4. With a finger, draw a long scribble (hundreds of points) over a photo that already has many strokes on a slow phone:
   the live line follows the finger without the earlier strokes flickering or lagging.
5. Not covered and not claimed: a hardware-keyboard or D-pad path for the crop corners.

## MSGR-11.264-ANDROID — the text item's 44dp node and the entry field's hint with TalkBack (pending)

CameraTextAccessibilityTest proves the semantics and bounds (the item's node at least 44dp each way, centred on its glyph
box, still one described node whose click reopens the field; the "Add text…" hint inside the pill and gone once typed
into). It cannot show what TalkBack speaks or highlights on a phone, or whether the glyph-box wrapper adds a second focus
stop. Not yet run; nothing here is claimed by local checks. Precondition: phone A (this build) with TalkBack on.

1. Take a photo, open Add text and type "i". With the field empty the pill showed "Add text…"; once typed it is gone.
   TalkBack reads the field as "Your text" (and, while empty, the hint after it).
2. Press Done. Swipe to the item: ONE element reads "i, text on the photo, selected"; its focus rectangle is at least
   44dp square and centred on the letter, and no second focus stop sits on the same letter. Double-tap: the field reopens.
3. Repeat over a clip (Video mode): the same node, the same size.

## MSGR-23.18-ANDROID — My story cell with an active story on a real phone (pending)

Local tests prove the cell's pixels (the circular accent ring and the newest story's preview on the emulator), the split
tap targets, the composer and viewer destinations and the viewer's order against :core's recipient order; they cannot
judge TalkBack or compare the active-story ring with the Stories artboard (design/msgr/Stories.dc.html is not in the
repo, so the ring's 2.5dp solid accent circle and 5dp gap are inferred from the artboard's New-row ring). Not yet run;
nothing here is claimed by local checks. One phone with this build, Stories on, a chat with an accepted contact.
1. With no story of your own, open Stories: My story shows its dashed avatar with the plus badge at its bottom-left
   corner and "Tap to add"; the whole card opens the composer.
2. Post a photo story. Back on Stories the avatar is the photo inside a solid accent circle, with no plus badge. Post a
   second, different photo: the avatar shows the newer one.
3. Tap the avatar: the viewer opens on your own two stories, the older first ("1 of 2", then "2 of 2" after 5 s). Close.
4. Tap the card's name or empty end: the composer opens, not the viewer.
5. Turn TalkBack on: the avatar reads "View my story, button" and the card's action reads "Add to my story". Pressing and
   holding the avatar grows only the avatar's 1dp circle, not the whole card.
6. Wait out the story's 24 h: the card goes back to the dashed avatar, the plus badge and the composer-only tap.

## MSGR-34.1-ANDROID — time gaps and day-and-time labels with TalkBack, against the artboards (PENDING)

ConversationTimeGapsTest measures the 10 / 12 / 20 dp gaps, the label's text, size, weight, colour and centring, its
content description, and the AccessibilityNodeInfo of its role-carrying view (content description = the text, role
description "Separator"), on the phone and in a 1180 x 820 dp box; TimeGapsTest and DayTimeLabelFormatterTest pin the
rule. What TalkBack actually speaks, and how the page looks beside the TimeGapsConversation and TimeGapsTablet
artboards, cannot be established by those checks.
Not yet run; nothing here is claimed by local checks.

Preconditions: a phone with this build and TalkBack, a conversation with messages sent 1 minute, 25 minutes and 3 hours
apart, and one from an earlier day; the two artboards open beside it.

1. Open the conversation: a label such as "Today · 13:26" sits centred above the message that follows the 3-hour pause
   and above the very first message; none sits inside the 1-minute and 25-minute stretches.
2. Compare the page with the TimeGapsConversation artboard: label size, weight and muted colour; the 25-minute gap
   looks slightly wider than the 1-minute one. Record that the artboard draws 20 px before the 14:02 bubble after a
   32-minute pause where the ticket's rule gives 12 dp.
3. With TalkBack on, swipe to a label: it reads its text ("Today · 13:26") followed by "Separator", once (the drawn
   text is hidden from accessibility, so it is not read a second time).
4. Scroll back through a conversation with more than 100 messages: the oldest row of each loaded page has no label
   until the first-ever message loads, and then it gets one.
5. Open a conversation on a tablet or the Android resizable emulator at 1180 x 820 dp: the gaps keep 10 / 12 / 20 dp
   (this build has no two-pane layout, MSGR-10.2).

## MSGR-31.21-ANDROID — Camera from a conversation on a real phone (pending)

Local tests prove the route argument, the conversation review's layout (no sheet, the capture ending where the Send bar
starts), one message to that conversation only over a local relay and the chat list's unchanged review; they cannot
judge a real camera, TalkBack, or compare the conversation mode with the design. design/msgr/CameraSend.dc.html draws
only the chat list's review and the Conversation artboard draws no Camera button, so both the composer's Camera control
(the attach button's 44dp/15dp neutral fade with the chat list's glyph, beside the field while there is no draft) and
the Send-only panel (the sheet's 14/16/30 padding, 26dp top corners and 50dp Send around nothing else) are derived and
need design confirmation. Not yet run; nothing here is claimed by local checks. Two phones A and B with this build and
an accepted chat between them, a third contact C.
1. On A open the chat with B: the composer shows Attach, the Message field, Camera and the mic. Type a letter: Camera
   goes and Send takes its place; clear it and Camera is back. Compare with the Conversation artboard's spacing.
2. Tap Camera: the real camera opens full screen with no tab bar. Take a photo: the review has the capture, Retake, the
   edit tools, the caption field, View once and HD, and a bar with one "Send" button; there is no "Send to" list.
3. Add a caption, tap Send: A is back in the chat with the message sending, then sent. B receives ONE photo with the
   caption; C and every other chat receive nothing.
4. Repeat with View once on (B's copy opens once) and with HD on a large photo (it keeps its size); with a clip (HD only).
5. Turn on airplane mode, tap Send: the review stays with "The capture could not be sent. Try again." and Send live
   again; with the network back, Send works and the photo arrives once.
6. Retake returns to the camera; system Back then Discard returns to the chat with nothing sent and nothing left in
   the cache.
7. From the chat list's Camera the review still shows the full "Send to" sheet and Send returns to the chat list; the
   Stories tab's camera is MSGR-31.11-ANDROID's (below).
8. Turn TalkBack on: the composer's Camera reads "Camera, button"; the review's Send reads "Send, button", then
   "Sending…"; the failure line is announced.
9. Compare the conversation review's bar (94dp, 26dp top corners, Send 50dp) with the chat list's 330dp sheet side by
   side and with a 320dp-wide phone (the field still has room beside Attach, Camera and the mic).

## MSGR-31.11-ANDROID — Camera from the Stories tab on real phones (pending)

Local tests prove the route, the preselection, the view-once rule, the picker hand-off and one story posted over a local
relay with a fake camera; they cannot judge a real camera, a second phone, TalkBack, or the real system photo picker.
The sheet's look is unchanged (design/msgr/CameraSend.dc.html), so the artboard comparison is only the My story row
checked on first show. Not yet run; nothing here is claimed by local checks. Two phones A and B with this build and an
accepted chat between them.
1. On A open Stories and tap New photo story: the real camera opens at once (no Camera/Photos menu). Take a photo: the
   review's "Send to" sheet shows My story checked and the button reads "Send to 1".
2. Tap Send: A returns to the Stories tab; within a minute B's Stories tab shows A's story, which opens as the photo.
   B receives no chat message.
3. Take another photo, turn View once on: My story unchecks and greys (45 %), "Not available for view-once", Send reads
   "Choose who to send to". Pick B: Send reads "Send to 1"; B gets a view-once photo and no story. Turn View once off
   again before sending a third: My story is back on and Send reads "Send to 2".
4. Turn Stories off in Privacy, turn it on again, open the camera from Stories: My story is checked again.
5. In the camera opened from Stories tap the photo picker button: the New story composer opens on its Photo tab and its
   own picker opens (an ImageOnly photo picker: photos only), not the camera's. Pick a photo and post it: A lands on
   Stories with the story posted and no camera beneath. Cancel the picker instead: A stays on the New story composer's
   Photo tab with no camera beneath it (the composer replaced the camera). Tap Close: A lands on Stories.
6. From the chat list's Camera the picker button still opens the photo picker into the camera's review, and the review
   still has nothing preselected.
7. With TalkBack on: New photo story reads as one button that opens the camera; My story's row reads checked; the
   disabled My story row reads "Not available for view-once".

## MSGR-5.25-ANDROID — Reaction notification copy

Status: pending (not yet run; local checks do not establish it)

Local tests prove the wording: ReactionCopyTest (the emoji to verb mapping, incl. skin tones, the heart with and without
U+FE0F and the fallback), ReactionNoticeCopyTest (the composed sentences from the real string resources),
MessageNotifierReactionTest (the real onOutcome: the system notification and the in-app banner, privacy unchanged) and,
on the emulator, ReactionNotificationTest and InAppBannerReactionTest. They cannot show a real FCM push, the shade or the
lock screen on a phone. Two phones on the live relay: A (this build) and B (this build, or iOS for step 8), a 1:1 chat
between them. "<B>" is B's profile name.
1. A sends B a text, then backgrounds msgr (screen on, unlocked). B long-presses it and taps the thumbs-up in the quick
   bar: A's shade shows the title "<B>" and the text "<B> liked your message".
2. B changes it to the thumbs-down from the full picker: the same notification is replaced by "<B> disliked your
   message".
3. B changes it to the heart (red heart in the quick bar): "<B> loves your message".
4. B changes it to the laughing face, then to the fire from the picker: "<B> reacted to your message" each time.
5. With A on msgr in a different chat, B reacts with the heart: the in-app banner shows the same title and "<B> loves
   your message", with no shade entry and no tone. With B's chat open on A, nothing shows.
6. A: Privacy, "Show message previews in notifications" off. B reacts with the thumbs-up: A shows "msgr" / "New message".
   Turn it back on. Turn app lock on: the same reaction shows "msgr" / "New message".
7. A's lock screen shows only "msgr" / "New message" for each of steps 1 to 4.
8. (iOS B, optional) B reacts with the heart that carries U+FE0F (the emoji keyboard's): A reads "loves". B reacts with
   a skin-toned thumbs-up (e.g. medium): A reads "liked".

## MSGR-31.9-ANDROID — Blur faces and the four-tool toolbar on a real phone (pending)

Local tests prove the rules (:core), the detector's seam, the merged manifest, the pixels (inside each area altered,
outside byte-identical), the outline pattern, the gestures and the delivered image over a local relay; they cannot judge
TalkBack, a real camera's faces, the artboard or the APK's size. Not yet run; nothing here is claimed by local checks.
The artboard (CameraSend.dc.html L42) draws a 120px CIRCLE; the build draws the face's RECTANGLE (see the evidence file),
so the comparison step records that difference. One phone with this build, a second phone for the receiving side.
1. Open the chat list's camera, take a photo of two people standing side by side, tap Blur faces: after a moment each
   face has a dashed outline and is blurred beyond recognition; the background and clothes are sharp.
2. Drag across a third thing (a poster, a screen): an area appears under your finger and is blurred; tap one of the
   detected faces: its blur goes and the others stay. Turn Blur faces off: every area goes. Turn it on again: the faces
   are found again.
3. With Blur faces on, use Crop and rotate, Draw and Add text: the blur stays on, drawing and the caption sit crisply
   over it, and a downward drag on the photo outside Draw never asks "Discard photo?".
4. Send to the second phone: the photo arrives once, blurred where the review showed it, with no location (check the
   file's details on that phone).
5. Switch on airplane mode before step 1: Blur faces still finds the faces (nothing is downloaded or sent).
6. Take a photo with no face in it (a wall): Blur faces finds nothing; a dragged area still works. Cover the lens and
   try a photo of a face in the dark: record whether it is found.
7. Turn TalkBack on: the toolbar reads "Crop and rotate", "Draw", "Add text", "Blur faces", each as a switch with its
   state; a blurred area reads "Blurred area" and offers the action "Remove blur"; the undo control still reads
   "Undo stroke". A clip's toolbar offers only "Add text".
8. Compare the toolbar with the CameraSend artboard side by side: four 44dp buttons on the dark chip at the top right,
   the active one white with dark ink, and the dashed outline (1.5dp, white at 70 %, 4dp clear of the area).
9. Compare the release APK's size with the previous build's: record the delta the bundled face model adds.

## MSGR-23.8-ANDROID — New story (two phones, TalkBack, the artboard)

Local tests prove the screen's semantics and measured Post, the Ocean canvas pixel, the posted document Mara's session
decrypts, a custom list's storage and delivery, the GPS strip on the upload path, the 30 s / 31 s video rule and the
group send over a fake relay. They cannot prove what a second real phone shows, what TalkBack says, how the screen
compares with design/msgr/StoryCompose.dc.html, or that iOS and desktop open a story whose group envelope is tagged
`story` (the tag is cross-repo: msgr-server lists it for the group item, iOS and desktop receivers are not provable
from this repo). Not yet run; nothing here is claimed by local checks. Phone A with this build and chats with B and C
(phones with msgr iOS or desktop where available), plus a group "Tenants Union" holding A, B and C.
1. On A open Stories, tap New text story: the New story screen opens on Text. Type "Moving day is Sunday. Pizza for
   anyone with a dolly.", tap Font style three times (Body, Mono, Display) and pick Ocean. Compare the spacing, the
   canvas colour, the swatch ring and the Send to card with the artboard at 390 x 844.
2. Post with My story: A is back on Stories; B and C see a new story from A within a minute, in the chosen colour and
   font; a blocked contact and an unaccepted request see nothing.
3. New custom list: name it "Close friends", pick B only, Save: the row reads "Custom list · 1 person" and is selected.
   Post: only B receives it; C does not.
4. Post a story to "Tenants Union": every member sees it as a group story; check it on an iOS and a desktop member.
5. Photo: pick a photo taken with location on. B downloads it from the story: no location in its details. A video over
   30 seconds shows "Videos can be up to 30 seconds" and cannot be posted; one of 30 seconds previews without sound.
6. Turn airplane mode on, Post: "Couldn't post. Check your connection." and the text is still there; with the network
   back, Post sends it once.
7. Type a few words and tap Cancel, then Back: "Discard this story?" both times; Keep editing keeps the text.
8. Turn TalkBack on: the tabs read "Text, tab", the swatches read "Moss, radio button, selected", Font style reads its
   current font, Post reads "Post, button" and "Posting" while it sends.

## MSGR-33.9-ANDROID — screenshot privacy between real phones, a real relay and iOS/desktop (pending)

Local tests prove the codec bytes, the stored requirements, the sent and received documents, the lock card, the banner,
the chat-list row and the notification text over fakes and a local relay; the group half only against FakeGroupServer
and a TLS stub, because MSGR-33.2-SERVER (Blocked By) is not known to be deployed. Nothing below has been run; none of it
is claimed by the local checks. Phones A and B with this build (A with a linked tablet A2), a third contact C, a relay
running MSGR-33.2-SERVER, and — for step 8 — an iOS build of MSGR-33.10-IOS and a desktop build of MSGR-33.11-DESKTOP.
1. 1:1 lock and banner. On A open B's profile, switch "Require screenshot blocking" on. A's chat gets the row "You
   required screenshot blocking". On B (Block screenshots OFF) the chat list row for A reads "Locked: screenshots
   allowed", A's text shows no preview, the notification reads "New message" with no name, and opening the chat shows the
   lock card; on A the banner "<B> can't read this chat until they turn on Block screenshots." sits above the composer and
   A can still send. Tap "Turn on Block screenshots" on B: the chat opens at once, the banner on A goes, and A's earlier
   texts show.
2. Linked device. A2 shows the row "You required screenshot blocking" without A2 having toggled anything, and A2's later
   texts carry the requirement (B relearns it after clearing app data).
3. Stopping. A switches it off: B's chat shows "<A> stopped requiring screenshot blocking" and unlocks with the setting
   still off; no notification is raised for either document.
4. Staleness. Switch it on/off quickly on A with B offline in between; B ends with the newest state and one row per change.
5. Group. With an admin phone switch the group's "Require screenshot blocking" on; a member phone (Block screenshots off)
   shows "Screenshot blocking is now required in this group" on its next fetch and locks the group; its Group info
   switch is disabled with "Only admins can change this", and Search / Mentions list nothing for the group. A relay that
   answers 403 to the admin's PATCH puts the switch back and shows the same words.
6. Read receipts and countdowns. With a locked chat and a disappearing-message timer, receive a message on B: no read
   receipt reaches the sender and no countdown starts until B unlocks the chat.
7. Fresh install. Reinstall B and open A's chat once: A's banner state is corrected (one screenshotLock after the first
   evaluation), and a second open sends nothing more.
8. Interop. Repeat 1 and 3 between this build and the iOS and desktop builds in both directions; the documents decrypt
   to the vectors in docs/content-schema.md (screenshot-policy, screenshot-lock, text-block-screenshotters).

## MSGR-17.13-ANDROID — ten force-stop relaunch loops on the main-thread compose rule

Status: pending (not yet run; local checks do not establish it)

The dispose crash (`SlotWriter.moveSlotGapTo` ArrayIndexOutOfBoundsException from `CompositionImpl.dispose` while
MainActivity is destroyed) was intermittent (about 4 of 38 lane receipts) and was not reproduced locally, so the
fix (the force-stop proofs' `verify` halves and MainActivityDisposeTest on `mainThreadComposeRule()`) is proven only
by repetition on the managed device. See docs/evidence/msgr-17-13-android.md.
1. On an otherwise idle host, run `./gradlew --console=plain :app:forceStopRelaunch` ten times in a row.
   Expected: every run's receipt reads `force_stop_relaunch: green`; no `moveSlotGapTo` in any logcat.
2. Record the ten receipts (or their summary lines) under docs/evidence/msgr-17-13-android.md.

## MSGR-17.14-ANDROID — per-test timeout with a blocking test

Status: pending (not yet run; local checks do not establish it)

`app/build.gradle.kts` sets `testInstrumentationRunnerArguments["timeout_msec"] = "180000"`. A test that blocks forever
cannot be committed, so this proof is run by hand on the managed device, and the probe is deleted afterwards.
1. Add `app/src/androidTest/kotlin/app/msgr/android/PerTestTimeoutProbeTest.kt` with the two methods in
   docs/evidence/msgr-17-14-android.md: `a_blocksForever` (blocks on a latch that is never released) and
   `b_runsAfterTheBlockedTest` (asserts that `a_blocksForever` started). Use `@FixMethodOrder(NAME_ASCENDING)`.
2. Run `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.PerTestTimeoutProbeTest --console=plain`.
   Expected: `a_blocksForever` FAILED with `TestTimedOutException: test timed out after 180000 milliseconds` after
   about 3 minutes, `b_runsAfterTheBlockedTest` passes, and the run ends with exit 1 (it does not hang).
3. Delete `timeout_msec` locally and run step 2 again. Expected: no `FAILED` line, and the run sits in
   `a_blocksForever` until you cancel it. Restore the line.
4. Delete `PerTestTimeoutProbeTest.kt`. `git status` shows no probe file.

## MSGR-11.278-ANDROID — Blur faces and TalkBack

Status: pending (not yet run; local checks do not establish it)

The tests pin the semantics tree (the text item's node is a later sibling than an overlapping blur area's; "Remove blur"
exists only with Blur faces on and no tool on) and the no-faces line's live-region mode. They cannot show what
TalkBack's explore-by-touch lands on or says. On a physical phone with TalkBack on:
1. Open the camera, take a photo, turn on Blur faces over a face, add a text caption over that face. Explore by touch
   over the caption where it overlaps the blurred area.
   Expected: TalkBack reads the caption ("<text>, text on the photo"), not "Blurred area".
2. With the Text tool still on, then with Draw, then with Crop and rotate, explore the blurred area and open its
   actions. Expected: "Remove blur" is not offered. Turn every tool off. Expected: it is offered again and removes the
   area.
3. Turn Blur faces on over a photo with no face in it (a wall). Expected: TalkBack announces "No faces found. Drag over
   a face to blur it." once, without a focus move, and Send is not held. Turn Blur faces off. Expected: the line goes.

## MSGR-33.6-ANDROID — the screenshot warning dot between two phones on a relay running MSGR-33.2-SERVER (pending)

Status: pending (not yet run; local checks do not establish it)

The unit tests prove the byte contract (ProfileFlagsTest against the ticket's vectors), that the primary device's PUT
carries a flag that opens to the inverse of Block screenshots (ProfileFlagsPublishTest over a fake relay) and that every
surface draws the dot from the stored flag (ScreenshotWarningDotTest, ScreenshotWarningDotRouteTest). They cannot show
the live round trip through a deployed relay: that the server really stores `flagsCiphertext`, keeps it across a PUT that
omits it, and serves it to a contact. Needs a relay running MSGR-33.2-SERVER. Two phones, A and B, each the primary
device of its account, in a 1:1 chat where each has shared its profile key; both have saved a profile (the flag is only
published once a profile exists). Block screenshots is on A's Settings, Privacy.
1. A: Block screenshots off. B opens the chat list, the chat with A, A's contact profile, and a group both are in (Group
   info's member list): A's avatar shows a small red dot at its top-left corner on each, and A's own avatar in
   Settings, Profile shows it too. A group's avatar and Note to Self never show one.
2. B keeps Group info open. A switches Block screenshots on. After B's profile refresh (reopen the chat, or wait for the
   next foreground) the dot is gone from every surface on B, without B reopening the screen it was on.
3. A switches it off again: the dot returns on B the same way.
4. Link a tablet to A's account (linked device, deviceId 2). On the tablet flip Block screenshots both ways and edit
   the profile name: B's dot still follows the phone's setting only (a linked device never writes the flag), and a name
   edit on the tablet does not clear it (the relay keeps the stored value when a PUT omits it).
5. A has never saved a profile (fresh account): B shows no dot for A until A saves one.
6. With TalkBack on, B focuses A's chat-list row: the row reads "Allows screenshots" as part of its description.

## MSGR-3.22-ANDROID — no new "Unsupported message" rows from this account's own linked devices (pending)

Local checks prove the receive path for the producers' exact bytes (UnreadableArrivalTest, OwnDeviceSyncReceiveTest,
ContentSchemaVectorsTest, the instrumented UnsupportedArrivalReproTest). They cannot show that the reporter's real
device, after updating, stops collecting such rows, nor which of its linked devices sent them; its msgr.db is SQLCipher
under a Keystore-wrapped key and cannot be read off the device. Not yet run; nothing here is claimed by local checks.
Rows already stored as Unsupported have no body and are NOT recovered by the update (docs/evidence/msgr-3-22-android.md).
1. On the reporter's phone: before updating, note whether Note to Self shows "Unsupported message" rows and whether
   any appeared after a linked iPhone/iPad or desktop sent a group message.
2. Update to this build. Send a text to a group from a linked iOS or desktop device of the same account: the phone shows
   it in that group as a sent message (no "Unsupported message" row anywhere, none in Note to Self).
3. Change a read state or a folder on the linked device (account-state kinds this build does not read): Note to Self
   gains no new row.
4. Have a different account send this phone something this build cannot read (an unknown kind): ONE "Unsupported
   message" row still appears in that sender's conversation (unchanged).
