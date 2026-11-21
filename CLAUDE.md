# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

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
- `MonitorAdminScreen` hosts native admin operations using `MonitorAdminApi` with a memory-only Bearer session. DNSHub and WAF requests are restricted to their documented routes on the same HTTPS origin. Keep credentials and tokens out of navigation state and backups.
- User preferences are in DataStore. Chinese, English and Japanese use their own Android string resources.

The [initial WebView notes](.hermes/cf-monitor-console.md) describe the previous version.
