# msgr-android

Native Android client for **msgr**, a Signal-style end-to-end-encrypted private
messenger. Kotlin, Jetpack Compose, and (from M1) libsignal-android.

## Modules

| Module  | Kind                | Purpose |
|---------|---------------------|---------|
| `:core` | plain Kotlin/JVM    | Protocol and domain logic. No Android dependency, so it is unit-tested with JUnit 5 on the JVM, no emulator. |
| `:app`  | Android application | The Compose UI shell. `applicationId` `app.msgr.android`, minSdk 26, target/compileSdk 35. |

Root: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`,
`gradle/libs.versions.toml` (the version catalog), and the committed Gradle wrapper.

## The gate

```sh
./gradlew build check
```

That single command is the gate. It is exactly what CI runs: it compiles both
modules, runs the `:core` unit tests, runs Android lint with warnings as
errors, and assembles the debug and release APKs. A non-zero exit is red; fix
it, do not bypass it.

Toolchain: Gradle 8.11.1 (wrapper), AGP 8.9.3, Kotlin 2.1.21, Compose via the
Kotlin Compose compiler plugin. Runs on JDK 17 through 23 (CI uses Temurin 21).
Point Gradle at an Android SDK with `local.properties` (`sdk.dir=...`, gitignored)
or `ANDROID_HOME`.

## Security posture

- All message content is end-to-end encrypted by libsignal on device. The
  server only ever relays ciphertext.
- Device credentials (identity keys, registration secrets) live only in
  Android-Keystore-backed storage.
- The local database will be SQLCipher; nothing message-related is written to
  disk in plaintext.
- Screenshots are blocked on sensitive screens (`FLAG_SECURE`).
- The app requests no permission beyond `INTERNET`; backups are disabled.
