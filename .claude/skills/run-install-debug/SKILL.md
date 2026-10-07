---
name: run-install-debug
description: Use when installing and launching the debug build on a connected Android device or emulator.
disable-model-invocation: true
---

!`adb devices`

This changes device state: it installs the app over any existing app.msgr.android install.

```
./gradlew :app:installDebug
adb shell am start -n app.msgr.android/.MainActivity
```

If `adb devices` lists no device, stop and say so. Do not start an emulator unless the user asks.

---

Never run this without a device the user has confirmed.
