[English](README.md) | 简体中文

# Yanami

<p style="text-align: center;">
    <img alt="banner" src="assets/banner.png">
</p>

**VPStool** 是 CF-Monitor 和官方 Komari 1.6.2 面板的 Android 客户端，采用 Material Design 3 设计语言构建。

两个后端均使用 HTTPS。不支持 Komari Lite，旧版桌面小组件不再保留。配置备份仅包含面板信息，在其他设备导入后需重新填写私有 Komari 凭据。

---

## 功能特性

- **多实例管理** — 添加、编辑、切换已保存的 CF-Monitor 和官方 Komari 面板
- **官方 Komari** — 在「添加服务端」选择 Komari，以使用节点列表、历史图表、探针安装和管理、延迟任务及终端。
- **保存公开 CF-Monitor 面板** — 在「添加服务端」中填写名称及面板的 HTTPS 地址后保存。之后可从服务端管理直接打开，公开视图不需要凭据。
- **原生管理** — 从已保存的面板卡片或公开监控页进入管理。通过 HTTPS 登录后，可新增、编辑、排序、单独或批量删除服务器，也可复制 Linux 或 Docker 探针安装命令。原生会话仅保存在内存中。
- **原生后台工具** — 管理页提供站点设置、节点批量编辑、JSON 导入导出、数据库维护、主题、DNSHub、WAF 和交互终端。若面板在 Turnstile 已授权的 HTTPS 域名上提供 `/verify/turnstile`，原生登录可显示官方验证组件。Cloudflare 边缘托管质询仍会阻止原生 API 请求。
- **公开节点列表** — 手动刷新的服务器列表，含在线/离线状态与 CPU / RAM / 磁盘指标
- **历史图表** — 每个节点的 CPU / RAM / 磁盘历史折线图
- **平板横屏适配** — 提供 NavigationRail 和详情双栏布局
- **多语言** — 中文（默认）、English、日本語
- **主题系统** — Material You 动态取色（Android 12+）+ 预设配色，支持深色/浅色/跟随系统

## 截图

<details>

<summary>点击展开</summary>

### 实例管理

<p style="text-align: center;">
    <img alt="addserver" src="assets/addserver.png" width="360"> <img alt="serverlist" src="assets/serverlist.png" width="360">
</p>

### 日间/浅色模式（手机）

<p style="text-align: center;">
    <img alt="nodelist" src="assets/nodelist.png" width="360"> <img alt="nodedetail1" src="assets/nodedetail1.png" width="360">
</p>

### 夜间/深色模式

<p style="text-align: center;">
    <img alt="nodelistdark" src="assets/nodelistdark.png" width="360"> <img alt="nodedetaildark" src="assets/nodedetaildark.png" width="360">
</p>

</details>

## 系统要求

| 项目 | 要求 |
|---|---|
| Android | 9.0（API 28）及以上 |
| 服务端 | 公开的 CF-Monitor 面板 |

## 构建

```bash
# Debug APK
./gradlew assembleDebug

# Release APK
./gradlew assembleRelease

# 清理后构建
./gradlew clean assembleDebug
```

构建产物位于 `app/build/outputs/apk/`。

## 技术栈

| 库 | 版本 | 用途 |
|---|---|---|
| Kotlin | 2.3.10 | 主语言 |
| Jetpack Compose BOM | 2026.02.01 | UI 框架 |
| MD3 | — | 设计系统 |
| Voyager | 1.1.0-beta03 | 导航 + ScreenModel |
| Koin | 4.1.1 | 依赖注入 |
| Ktor | 3.4.1 | HTTP 客户端 + WebSocket |
| Room | 2.8.4 | 本地数据库（加密凭据存储） |
| Vico | 3.0.3 | 图表（Compose M3） |
| termux terminal-view | 0.119.0-beta.3 | 终端 ANSI/VT100 渲染 |
| DataStore Preferences | 1.2.0 | 用户偏好持久化 |

## 架构

采用 **MVI（Model-View-Intent）** 模式，并在根层加入自适配导航壳层：

```
UI Layer      MainActivity Root Shell + Voyager Screen + Compose UI + MviViewModel<State, Event, Effect>
Domain Layer  Repository 接口 + 领域模型（Node, ServerInstance …）
Data Layer    Repository 实现、Ktor、Room、DataStore
```

每个页面遵循 **Contract 模式**，以嵌套的 `State` / `Event` / `Effect` 描述该页面的完整 MVI 契约。

### 导航流

```
ServerListScreen → AddServerScreen
                 → NodeListScreen → NodeDetailScreen → SshTerminalScreen
                 → SettingsHubScreen → SettingsScreen / AboutScreen
```

### 认证与网络

- **PASSWORD** — 通过 `POST /api/login` 获取 `session_token`（支持 2FA）
- **API_KEY** — 直接使用 `Authorization: Bearer <api-key>`，无需登录流程
- **GUEST** — 不注入认证头，可访问监控数据接口和 WebSocket，但 SSH 终端不可用
- 凭据和会话数据以 AES/GCM 加密后存入 Room，启动时自动恢复
- WebSocket (`wss://host/api/rpc2`) 始终需要 `Origin` 头
- Komari 网络层为每个请求单独设置认证；CF-Monitor 使用独立的内存管理会话。

### 自适配布局

- 手机/窄屏：保持标准 Voyager 栈式导航
- 平板横屏：使用根级 `NavigationRail` + 内容区布局
- 节点列表和服务器列表在大屏横屏下切换为多列卡片布局
- 节点详情页在大屏横屏下使用图表双列和信息双栏布局
- 表单页和设置页在大屏横屏下使用居中限宽或左右分区布局

## 许可证

本项目遵循 [MIT License](LICENSE)。
