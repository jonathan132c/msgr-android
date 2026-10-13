# msgr-android

Native Android client (Kotlin, Jetpack Compose, libsignal-android from M1) for msgr, a Signal-style end-to-end-encrypted private messenger, split into a pure-JVM :core protocol/domain module and an :app Compose UI shell.

## Project Layout
```
msgr-android/
├── settings.gradle.kts — includes :core and :app; FAIL_ON_PROJECT_REPOS, google()+mavenCentral() only
├── build.gradle.kts — root plugin aliases (apply false)
├── gradle.properties — JVM args, build cache, AndroidX, official Kotlin style; MSGR_BASE_URL, MSGR_PUBLIC_BASE_URL (web base of shareable username links, https-enforced), MSGR_HOST_PIN
├── gradle/libs.versions.toml — the version catalog (single source of dependency versions)
├── gradle/wrapper/ — committed Gradle 8.11.1 wrapper
├── core/ — plain Kotlin/JVM module: protocol + domain logic, NO Android dependency
│   ├── build.gradle.kts — JVM 17, allWarningsAsErrors, JUnit Platform, libsignal-client (JVM artifact, host natives) as `api`, java-test-fixtures
│   ├── src/main/kotlin/app/msgr/core/ — BuildInfo.kt (version constant), log/Logger.kt (event names only), registration/ (HttpTransport seam, kotlinx.serialization wire models, RegistrationClient + typed failures, DeviceCredentials value), db/ (SqlExecutor seam, numbered Migration + SchemaMigrator — forward-only, refuses gaps/duplicates; MsgrMigrations = msgr.db schema: 0001 protocol stores + key_meta, 0002 conversations + folders, 0003 settings (MSGR-3.8), 0004 messages + outbox + conversations.expire_timer_seconds, 0005 processed_envelopes (MSGR-3.7), 0006 identities.verified (MSGR-2.6)), chatlist/ (ConversationRow, ChatTimeFormatter + ChatListFormat preview/initials rules, ChatListFilter chips/search, NewMessageInput), store/ (TofuTrustPolicy — the ONE trust-on-first-use rule, incl. the verified flag that follows the key; IdentityVerificationStore — per-account verified/flagged/accept seam (MSGR-2.6); TofuInMemorySignalProtocolStore), safety/ (MSGR-2.6: SafetyNumbers — libsignal NumericFingerprintGenerator, 5200 iterations, version 2, ACI UUID bytes as identifier; 12x5 digits, Base64 QR payload, compare → Match/Mismatch/Unreadable; contract docs/safety-number.md), keys/ (MsgrPreKeyStore seam: key_meta + last-resort Kyber; PreKeyManager: initial upload, hourly refresh, signed-pre-key rotation, pool refill over HttpTransport; PUT /keys + GET /keys/count wire models), content/ (Content + ContentCodec: the canonical content document, 160-byte zero padding, unreadable → Unsupported; byte contract docs/content-schema.md), messaging/ (MessageStore seam + InMemoryMessageStore; MessageSender: per-device PQXDH bundles, prekey/ciphertext envelopes, 409/410 repair-and-retry-once; MessageReceiver: decrypt + apply text/receipt/typing/timerUpdate/sentSync, and on a sender identity-key change a SafetyNumberChange notice row (a verified contact stays flagged until accepted, an unverified one is accepted); Outbox: five attempts at +1/+2/+4/+8/+16 s after enqueue, failed, tap-to-retry; TypingSender/TypingState on an injected clock; MessagingPrefs + SettingsMessagingPrefs (over :core settings.Settings); GET /keys/{aci} + PUT /messages wire models, IncomingEnvelope seam; EnvelopeProcessor (MSGR-3.7): decrypt each guid once, record it with the insert, quarantine decrypt failures, 30-day prune; delivered-envelope/mailbox/ack/push wire models), live/ (MSGR-3.7: WebSocketClient over the LiveSocketFactory seam — ack after processing only, ReconnectBackoff 1..60 s ±20 %, 4409 = no reconnect, 401 = unauthorized; MailboxFetcher: GET /messages paging + DELETE after ack, deadline-bounded, ends as Stalled on a no-progress page or after MAX_DRAIN_PAGES = 50 (MSGR-11.20); PushTokenRegistrar: PUT /accounts/push when key_meta push_token differs; IncomingNotice: app-lock-aware notification text), conversation/ (ConversationFormat: HH:mm, outgoing meta line, timer labels), username/ (MSGR-3.9: UsernameRules — nickname check, SHA-256 lookup hash, link/share text, countdown; UsernameClient reserve/confirm (one automatic re-reserve on 410)/delete/resolve with typed UsernameFailure; wire models), settings/ (Settings over SettingsStorage, incl. the local `username` record)
│   ├── src/testFixtures/kotlin/app/msgr/core/ — store/ProtocolStoreContractTest and messaging/MessageStoreContractTest: abstract contracts (camelCase `open` methods, plain `check`s) run by the in-memory and SQLCipher stores
│   └── src/test/kotlin/app/msgr/core/ — JUnit 5 tests (BuildInfoTest.kt, registration/RegistrationClientTest.kt wire snapshots, db/SchemaMigratorTest + MsgrMigrationsTest, chatlist/ (format, filter, new-message input), store/InMemoryProtocolStoreContractTest + TofuIdentityTest, keys/PreKeyManagerTest over a recording fake transport + pinned clock, content/ (ContentCodecTest, ContentSchemaVectorsTest reading docs/content-schema.md), safety/ (SafetyNumbersTest pinned vector + scan compare, SafetyNumberVectorsTest reading docs/safety-number.md), messaging/ (FakeRelay + Party two-device harness (also GET/DELETE /messages and socket-ack recording), TwoPartyMessagingTest, SafetyNumberChangeTest, EnvelopeProcessorTest, DeviceMismatchRetryTest, TypingTest, OutboxBackoffTest, InMemoryMessageStoreContractTest), conversation/ConversationFormatTest, username/UsernameClientTest + UsernameRulesTest, live/ (WebSocketClientTest, ReconnectBackoffTest, MailboxFetcherTest, LiveDeliveryDedupTest, PushTokenRegistrarTest, IncomingNoticeTest over LiveFakes))
├── app/ — Android application module (applicationId app.msgr.android)
│   ├── build.gradle.kts — AGP config, minify on release, lint warningsAsErrors, depends on :core; ZXing core (Apache-2.0, pure Java) for the username and safety-number QR codes; CameraX + ML Kit bundled barcode model for the safety-number scan (MSGR-2.6)
│   ├── src/main/AndroidManifest.xml — INTERNET, the biometric permissions BiometricPrompt needs (MSGR-3.8), POST_NOTIFICATIONS + the FCM service (MSGR-3.7; firebase-messaging's merged permissions documented there), CAMERA + optional camera feature for the safety-number scan (MSGR-2.6), allowBackup=false, backup/extraction rules
│   ├── src/main/kotlin/app/msgr/android/ — MainActivity.kt (Compose entry point), MsgrApp.kt (Application: ProcessLifecycleOwner foreground trigger), keys/PreKeySync (credential-guarded pre-key refresh: store opened via MsgrDb.withStore, every store call hops onto the single-writer dispatcher, HTTP off it — keys/DbHop), ui/theme/ (Tokens.kt: MsgrColors/MsgrDimens/MinTouchTarget/MsgrTheme — the ONE place for visual values; Type.kt: MsgrTypography), ui/nav/ (MsgrNavHost: registration graph or four-tab MsgrShell by stored credential), net/MsgrHttp (the ONE OkHttpClient, no interceptors), device/DeviceCredentialStore (sole reader of EncryptedSharedPreferences msgr.device; also holds msgr.db's Keystore-wrapped key), db/ (MsgrDb: the ONE SQLCipher database msgr.db + single-writer dispatcher; DbKey: AES-256-GCM Keystore alias msgr.db wraps the 32-byte db key; SqlCipherProtocolStore: every libsignal store over msgr.db; ConversationDao: the ONLY writer of conversations/folders, change Flow via a version counter bumped on every write; MessageDao: messages + outbox as :core's MessageStore, conversation changes through ConversationDao), device/MsgrSettingsStore (EncryptedSharedPreferences msgr.settings: selected chat-list chip only; privacy settings live in msgr.db's settings table — MSGR-3.8), ui/chatlist/ (ChatListRoute/ChatListScreen, ChatRow + long-press menu, FolderChip, NewMessageSheet + FAB, ChatListIcons, ChatListTags), messaging/ (Messaging: process-wide runtime — read_receipts/typing_indicators from msgr.db's settings table via :core SettingsMessagingPrefs; protocol work on IO under PreKeySync.mutex, store calls hopped onto MsgrDb.dispatcher; OutboxRunner: wake-or-due-time loop started on foreground and send; LiveDelivery (MSGR-3.7): drain-then-socket on foreground, 30 s grace after background, 401 → DeviceCredentialStore.markInvalid + CredentialState → re-register screen), net/OkHttpLiveSocketFactory (wss upgrade on MsgrHttp's one client), push/ (MsgrMessagingService: data["wake"] only → 9 s drain; PushSync over PushTokenRegistrar; Task await bridge), notify/ (MessageNotifier: "Messages" channel, background-only, generic text under app lock; NotificationGate; PendingOpen for a tapped notification), ui/conversation/ (ConversationRoute under SecureWindow, stateless ConversationScreen + MessageBubble + Composer per the Conversation artboard, SafetyNumberGate (accept a changed safety number, MSGR-2.6), ConversationIcons, ConversationTags), ui/safety/ (MSGR-2.6: SafetyNumberRoute — always-secure, scan never verifies, the switch names the key; pure SafetyNumberScreen, SafetyNumberQrCard, SafetyNumberScanner (CameraX + ML Kit, runtime CAMERA ask), SafetyNumberTags), registration/ (RegistrationFlowState, libsignal DeviceKeys), ui/registration/ (phone/code/lock screens, SecureWindow FLAG_SECURE + SecureWindowWhen(block_screenshots) at the shell root), ui/username/ (MSGR-3.9: UsernameRoute — always-secure, reserve/confirm/delete, share + sensitive copy; pure UsernameScreen, UsernameQrCard (ZXing-encoded, drawn on a Canvas), UsernameDeleteDialog, UsernameTags, UsernameIcons)
│   ├── src/{debug,release}/kotlin/app/msgr/android/log/ — MsgrLogger (android.util.Log in debug, no-op in release; the only package detekt lets touch Log)
│   ├── src/test/ — JVM JUnit 5 tests (MsgrColorsTest, keys/RefreshOffDbTest, notify/NotificationGateTest, push/TaskAwaitTest + WakeBudgetTest, net/OkHttpLiveSocketBridgeTest — MSGR-11.20: socket events off OkHttp's reader thread, FCM wake bounded by its budget); src/androidTest/ — instrumented tests (NavShellTest, CleartextBlockedTest, RegistrationE2eTest over TLS MockWebServer, RegistrationUiTest, FlagSecureTest; msgr.db: SqlCipherProtocolStoreContractTest (JUnit 4 subclass of :core's contract via testFixtures), MsgrDbEncryptionTest, ProtocolStoreRestartTest, DbKeyKeystoreTest; MsgrDbTestSupport; safety numbers: SafetyNumberChangeTest (notice on a key change over SQLCipher + MessageReceiver), SafetyNumberScreenTest (match/mismatch via the scanner seam, FLAG_SECURE); chat list: ChatListScreenTest, BlockScreenshotsTest, ChatListTestSupport; conversation: ConversationScreenTest + ConversationRouteTest, ConversationTestSupport, SqlMessageStoreContractTest; username: UsernameScreenTest, UsernameQrTest (ZXing decode of the captured QR), UsernameFlowTest (FLAG_SECURE, sensitive clip, delete, New-message lookup over TLS MockWebServer); live delivery: LiveDeliveryUpgradeTest (TLS upgrade + 401 → re-register); MsgrTestRunner pre-grants POST_NOTIFICATIONS)
│   └── src/main/res/ — strings, colors, launcher icon, font/ (bundled OFL fonts), xml/ backup + data-extraction exclusion rules + network_security_config (no cleartext)
├── config/firebase/google-services.placeholder.json — dummy Firebase config (project msgr-placeholder) copied to the gitignored app/google-services.json when the real one is absent; a signed release refuses it (MSGR-3.7)
├── config/detekt/ — detekt.yml (ForbiddenMethodCall on Log/println/System.out) + fixtures/bad/ (CI-only signal fixture, -PdetektFixtures=true)
├── docs/content-schema.md — the content document's byte contract and JSON test vectors (iOS reproduces them; ContentSchemaVectorsTest reads this file)
├── docs/safety-number.md — the safety-number contract and pinned vectors (iOS reproduces them; SafetyNumberVectorsTest reads this file)
├── docs/manual-tests.md — manual checks that need a real device (MSGR-3.2 logcat leak check, MSGR-3.4 pre-key triggers, MSGR-3.8 app lock + screenshot block, MSGR-3.7 background wake, MSGR-2.6 safety-number scan + key change)
├── docs/signal-blueprint.md — Signal feature/algorithm/protocol build guide (X3DH/PQXDH, Double Ratchet, Sesame, build order, AGPL cautions)
├── contracts/ — published wire records (msgr-3-4-android: PUT /keys; msgr-3-6-android: content document + PUT /messages; msgr-3-7-android: socket ack frame, delivered envelope, mailbox page + DELETE, push token body)
└── .audit/ — architecture-audit scan output (inventory + draft module model)
```

## Code Conventions
- Kotlin official code style (kotlin.code.style=official); package roots app.msgr.core and app.msgr.android.
- Gradle Kotlin DSL with version-catalog plugin aliases (alias(libs.plugins.*)) and library accessors (libs.*); no inline version strings in module build files.
- JUnit 5 tests with backtick-quoted descriptive test names, assertion messages carrying the actual value.
- KDoc one-line summaries on public objects explaining why (e.g. 'Pure JVM so it tests without an emulator').
- Compose UI via setContent in a ComponentActivity; trailing commas in multi-line argument lists.
- Explanatory comments on non-obvious config (lint disable reason, backup-rule XML headers).
- Compose BOM via platform() for Compose artifact versions.

## Key Invariants — Never Break These
- The gate is exactly `./gradlew build check` (compile both modules, :core unit tests, Android lint warnings-as-errors, debug+release APKs); a non-zero exit is red — fix it, never bypass it.
- :core is plain Kotlin/JVM with NO Android dependency (no android.*/androidx.* imports, no Android plugin) so it unit-tests on the JVM without an emulator; dependency direction is :app -> :core only, never the reverse.
- All message content is end-to-end encrypted on device via libsignal; the server only ever relays ciphertext. Do not hand-roll protocol cryptography — the blueprint explicitly says reuse libsignal (accepting AGPL) rather than reimplement.
- Nothing message-related is written to disk in plaintext; the local database is SQLCipher (msgr.db), keyed by a 32-byte key stored only Keystore-wrapped. Every protocol-store call goes through MsgrDb.withStore (single-writer dispatcher); schema changes are a NEW numbered Migration, never an edit to a shipped one.
- Device credentials (identity keys, registration secrets) live only in Android-Keystore-backed storage.
- The app requests INTERNET, the biometric permissions BiometricPrompt needs (MSGR-3.8: USE_BIOMETRIC, and USE_FINGERPRINT merged for API 26-27), POST_NOTIFICATIONS (MSGR-3.7), CAMERA (MSGR-2.6: only the safety-number scan, asked at runtime; frames analysed on device by the bundled ML Kit model, never stored or sent; android.hardware.camera required=false), and what firebase-messaging merges for the FCM wake (WAKE_LOCK, ACCESS_NETWORK_STATE, com.google.android.c2dm.permission.RECEIVE, the app-private DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION) and nothing else; the push carries no content (only data["wake"] is read); android:allowBackup=false and data_extraction_rules.xml / full_backup_content.xml exclude every domain from cloud backup and device transfer.
- Sensitive screens set FLAG_SECURE to block screenshots.
- Kotlin allWarningsAsErrors is on in both modules and Android lint runs with warningsAsErrors; only GradleDependency and AndroidGradlePluginVersion are disabled (network-dependent freshness checks) — do not widen the disable list to silence real findings.
- Dependency versions live only in gradle/libs.versions.toml; settings.gradle.kts uses RepositoriesMode.FAIL_ON_PROJECT_REPOS with google()+mavenCentral() only.
- JVM/bytecode target is 17 in both modules (toolchain must run on JDK 17-23).
- BuildInfo.VERSION is semver (asserted by BuildInfoTest) and should track app versionName (0.1.0).
- Branding must be msgr's own — 'Signal' name/logos are trademarks; the client cannot federate with Signal's servers.
- No android.util.Log / println / System.out outside app.msgr.android.log (detekt ForbiddenMethodCall, type-resolved); log via app.msgr.core.log.Logger with event names only.
- MSGR_BASE_URL and MSGR_PUBLIC_BASE_URL must be https:// with a host (build fails otherwise); cleartext traffic is refused for every host.
- Divergence to watch: README says CI runs the gate, but no .github/workflows/ exists in the repo yet; local.properties exists on disk but is gitignored and must never be committed.

<!-- BEGIN gantry (generated inventory — kept in sync by /scaffold-bootstrap & /scaffold-update; do not hand-edit between these markers) -->

## Quality Gate
```bash
./gradlew build check
./gradlew :core:test
./gradlew :app:lintDebug
./gradlew :app:assembleDebug :app:assembleRelease
```
Run `/quality-gate` to run the full gate automatically.

## Custom Skills
- `/quality-gate` — Use when checking that a change is ready: runs msgr-android's gate (./gradlew build check), which compiles both modules, runs the :core JUnit 5 tests, runs Android lint with warnings as errors, and assembles the debug and release APKs.
- `/run-install-debug` — Use when installing and launching the debug build on a connected Android device or emulator.

## Custom Agents
- the `core-protocol-engineer` agent — Use when changing the pure-JVM :core module: protocol or domain logic, BuildInfo, libsignal-backed messaging code (X3DH/PQXDH, Double Ratchet, Sesame), or its JUnit 5 tests.
- the `android-app-engineer` agent — Use when changing the :app Android shell: Compose UI, MainActivity, the manifest, resources, backup/data-extraction rules, Keystore or SQLCipher wiring, or FLAG_SECURE screens.
- the `build-gate-engineer` agent — Use when changing the Gradle build or the gate itself: the version catalog, settings/root build scripts, the wrapper, gradle.properties, adding a dependency such as libsignal, or wiring CI.

## Custom Workflows
- `/domain-review` — review the current diff across this project's domains, adversarially verify each finding, then run the quality gate.

## Flake Hunt
```bash
bash test/flake_hunt.sh '<gate command>' [N] [K]
```
Report-only: runs the gate N times (default 8) with K busy-loop CPU hogs alive (default: the core count), names every test row that was red in one run and green in another, and exits 0 either way.

Never assert on an asynchronous effect after a fixed sleep or right after the call that triggers it; wait on the effect's own signal (a promise the fake resolves, a pid exiting, a file appearing), bounded and named.

<!-- END gantry -->
