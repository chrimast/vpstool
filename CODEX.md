# CODEX.md

This file provides guidance to Codex when working with code in this repository.

## Project Overview

VPStool (Yanami) is an Android client for CF-Monitor. Package `com.sekusarisu.yanami`, Kotlin, Compose Material 3, Voyager and Koin. Android 9 or newer.

## Build and Test

```bash
export JAVA_HOME=/opt/data/cache/scratch/vpstool-jdk21
export ANDROID_HOME=/opt/data/android-sdk
export PATH="$JAVA_HOME/bin:$PATH"
bash gradlew clean :app:testDebugUnitTest :app:assembleDebug -Parm64Only=true --console=plain
```

Check `app/build/outputs/apk/debug/`, verify the APK signature and inspect packaged ABIs. Instrumented tests and console runtime checks need an Android device or emulator.

## Navigation and networking

- `ServerListScreen` stores panel names and HTTPS URLs in Room. `PublicMonitorScreen` uses `PublicMonitorApi` with `/api/servers` and `/api/history/all` for the native read-only view.
- `MonitorAdminScreen` hosts native CF-Monitor management using an in-memory Bearer session. Passwords, tokens and verification proofs must stay out of navigation state, backups and logs.
- `MonitorTurnstileDialog` loads only the first-party verification widget. Credentials and management remain native; Cloudflare edge Managed Challenges are distinct from Turnstile.
- User preferences are in DataStore. Chinese, English and Japanese use their own Android string resources.

The [initial WebView notes](.hermes/cf-monitor-console.md) describe the previous implementation; they are historical, not the current native feature specification.
