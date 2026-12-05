English | [简体中文](README_zh.md)

# Yanami

![Badge](https://hitscounter.dev/api/hit?url=https%3A%2F%2Fgithub.com%2Ficylian%2FYanami&label=icylian%2FYanami&icon=github&color=%23feb272&message=&style=flat&tz=UTC) 
[![Ask DeepWiki](https://deepwiki.com/badge.svg)](https://deepwiki.com/icylian/Yanami)

<p style="text-align: center;">
    <img alt="banner" src="assets/banner.png">
</p>

**VPStool** is a Material Design 3 Android client for [CF-Monitor](https://github.com/chrimast/CF-Monitor) and official [Komari 1.6.2](https://github.com/komari-monitor/komari/releases/tag/1.6.2).

Use HTTPS for both backends. Komari Lite and the old home-screen widget are not supported. Configuration backups include panel metadata only; re-enter private Komari credentials after importing on another device.

---

## Features

- **Multi-Instance Management** — Add, edit, and switch between saved CF-Monitor and official Komari panels.
- **Official Komari** — Select Komari in **Add server** for its node list, history, agent setup and management, ping tasks, and terminal.
- **Save a public CF-Monitor panel** — In **Add server**, enter a name and the HTTPS panel URL, then save. Open it again from Server Management; no credentials are needed for the public view.
- **Native administration** — Open Manage from a saved panel card or the public monitor. Sign in over HTTPS to create, edit, reorder and delete servers, select multiple servers for deletion, or copy a Linux or Docker agent installation command. The session is memory-only.
- **Native admin tools** — The admin screen provides site settings, batch node editing, JSON import/export, database maintenance, themes, DNSHub, WAF, and an interactive terminal. Native sign-in supports Turnstile on CF-Monitor panels that serve `/verify/turnstile` on an HTTPS hostname authorized for their widget. Cloudflare edge Managed Challenges still block native API requests.
- **Public Node List** — Manually refreshed server list with online/offline status and CPU/RAM/Disk metrics.
- **History Charts** — CPU / RAM / Disk history line charts per node.
- **Tablet Landscape Layout** — Adaptive large-screen layout with NavigationRail and split panels.
- **Multi-Language Support** — Chinese (Default), English, Japanese.
- **Theme System** — Material You dynamic colors (Android 12+) + preset color palettes, supporting dark/light mode and system-following mode.

## Screenshots

<details>

<summary>Expand</summary>

### Instance Management

<p style="text-align: center;">
    <img alt="addserver" src="assets/addserver.png" width="360"> <img alt="serverlist" src="assets/serverlist.png" width="360">
</p>

### Day/Light Mode (Phone)

<p style="text-align: center;">
    <img alt="nodelist" src="assets/nodelist.png" width="360"> <img alt="nodedetail1" src="assets/nodedetail1.png" width="360">
</p>

### Night/Dark Mode

<p style="text-align: center;">
    <img alt="nodelistdark" src="assets/nodelistdark.png" width="360"> <img alt="nodedetaildark" src="assets/nodedetaildark.png" width="360">
</p>

</details>

## System Requirements

| Item | Requirement |
|---|---|
| Android | 9.0 (API 28) and above |
| Server | CF-Monitor or official Komari 1.6.2 over HTTPS |
| Release APK | `arm64-v8a` |

## Build

```bash
# Debug APK
./gradlew assembleDebug

# Release APK
./gradlew assembleRelease

# Clean and Build
./gradlew clean assembleDebug
```

Build outputs are located at `app/build/outputs/apk/`.

## Tech Stack

| Library | Version | Purpose |
|---|---|---|
| Kotlin | 2.3.10 | Main language |
| Jetpack Compose BOM | 2026.02.01 | UI Framework |
| MD3 | — | Design System |
| Voyager | 1.1.0-beta03 | Navigation + ScreenModel |
| Koin | 4.1.1 | Dependency Injection |
| Ktor | 3.4.1 | HTTP Client + WebSocket |
| Room | 2.8.4 | Local Database (Encrypted credential storage) |
| Vico | 3.0.3 | Charts (Compose M3) |
| termux terminal-view | 0.119.0-beta.3 | Terminal ANSI/VT100 Rendering |
| DataStore Preferences | 1.2.0 | User Preferences Persistence |

## Architecture

Adopts the **MVI (Model-View-Intent)** pattern with an adaptive root shell:

```
UI Layer      MainActivity Root Shell + Voyager Screen + Compose UI + MviViewModel<State, Event, Effect>
Domain Layer  Repository Interface + Domain Model (Node, ServerInstance …)
Data Layer    Repository Implementation, Ktor, Room, DataStore
```

Each page follows the **Contract Pattern**, describing the complete MVI contract of the page with nested `State` / `Event` / `Effect`.

### Navigation Flow

```
ServerListScreen → AddServerScreen
                 → NodeListScreen → NodeDetailScreen → SshTerminalScreen
                 → SettingsHubScreen → SettingsScreen / AboutScreen
```

### Authentication & Network

- **PASSWORD** — Obtain `session_token` via `POST /api/login` (supports 2FA).
- **API_KEY** — Use `Authorization: Bearer <api-key>` directly, without login flow.
- **GUEST** — No authentication header; monitor APIs and WebSocket data remain available, but SSH terminal is disabled.
- Credentials and session data are encrypted with AES/GCM and stored in Room, automatically restored on startup.
- WebSocket (`wss://host/api/rpc2`) always requires the `Origin` header.
- The Komari network layer sets authentication explicitly per request; CF-Monitor uses its own in-memory admin session.

### Adaptive Layout

- Phone / narrow width: standard Voyager stack navigation.
- Tablet landscape: root-level `NavigationRail` + content pane.
- Node and server lists switch to multi-column card layouts on wide landscape screens.
- Node detail charts and info cards use split wide-screen layouts.
- Form and settings pages use centered constrained-width content on large screens.

## License

This project is licensed under the [MIT License](LICENSE).
