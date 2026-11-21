# CF-Monitor 控制台功能与验证记录

入口为「服务端管理 → 已保存面板 → 网页图标」或「公开监控 → App 内网页控制台」。原生公开监控仍提供节点状态、CPU、内存、磁盘和历史图表。可选的原生「管理客户端」适用于简单 CRUD，会话与网页分开。

| 网页功能 | App 内路径与行为 | 验证层级 |
| --- | --- | --- |
| 登录、退出、Turnstile | 网页控制台登录页使用面板自己的 JS、iframe、认证和存储。使用网页「退出」，关闭控制台会保留网站会话 | 阅读上游源码、原生鉴权和 URL 单测。真实 WebView 登录及挑战待测 |
| 服务器 | 「服务器」中的增删改、批量编辑、排序、安装命令和终端入口均由上游网页提供 | 阅读 `index.vue`、`ServerTable`、`EditServerModal`、`BatchEditServersModal`，运行部分上游控制台合约测试 |
| 设置 | 「设置」中的外观、鉴权、通知等配置。背景、手机背景与 favicon 用系统文档选择器上传 | 阅读 `SettingsPanel` 及网页事件处理，Android 单选器待测 |
| 数据库 | 「数据库」提供维护、数据导入和 JSON 导出，上游导出会立即回收 Blob URL | 阅读 `DatabasePanel`。Blob 下载经消息通道交给系统保存对话框，Android 端到端待测 |
| 主题商店 | 「主题商店」支持应用和预览，预览先打开空白窗口，再异步导航到同站。第三方 HTTPS 链接须确认后交给系统 | 阅读 `ThemeStorePanel` 和预览 Cookie 设置。弹窗、Cookie 和外链待设备验证 |
| DNSHub | 「DNSHub」内使用网页表单、前端路由和下钻 | 上游合约测试通过，设备路由待测 |
| WAF | 「WAF」内使用网页的规则、节点、配置导入导出和命令复制 | 阅读 `WafPanel`，运行上游测试。Android 文件和剪贴板待测 |
| 网页终端 | 「服务器 → 终端」由同站网页的 xterm 与 WSS 提供。通过系统文档选择器多选上传，下载用 Blob；软键盘通过窗口调整触发网页 resize | 阅读 `Terminal.vue`，上游终端启用/禁用合约测试通过。未连接真实探针，旋转、键盘、文件读写和断线待测 |
| 赞助 | 网页的「赞助」页，同站内容留在 App，外链确认后打开 | 源码检查 |

## WebView 边界

- 只允许受信 HTTPS origin 的主页面。Android 关闭明文、混合内容、任意 file/content 访问和 WebView 调试，SSL 错误一律取消。JS 和 DOM 存储保留，第三方 Cookie 禁用。控制台来源由用户保存或输入。
- 不使用通用 JS bridge。Blob 通道仅注册给准确的 HTTPS origin，并要求主框架。仅接受文件名与二进制内容，保存位置由用户选定。单个 Blob 限 32 MiB，需要支持文档起始脚本和二进制消息的 WebView。HTTP 附件可使用同站 Cookie，无跨站重定向和原生凭证注入。JWT 鉴权的实际 CF-Monitor 导出先由网页读取 API 或 WSS 并生成 Blob。
- 网页登录信息由正常 WebView 站点存储处理。Local Storage 按 origin 隔离，同 origin 不同部署路径共用浏览器 origin。需要独立会话的面板应使用独立域名，Cookie 范围仍由站点配置决定。App 不把原生会话或密码注入网页，并从系统备份中排除 `app_webview`。
- 开始地址支持部署前缀。上游部分网页路由、API 和 WSS 使用根路径，前缀部署须由面板或反向代理正确提供相应路由。
- CF Turnstile 和 Cloudflare 边缘挑战沿用面板的验证流程。能否通过取决于面板配置和系统 WebView。没有为此更改浏览器身份或认证。

## 本次验证

- Gradle 执行 `clean :app:testDebugUnitTest :app:assembleDebug -Parm64Only=true` 成功。19 项单元测试通过，覆盖 URL 规范化、前缀、HTTPS origin/端口和文件名安全，以及既有公开端点和原生管理的回归。APK 仅含 `arm64-v8a`，APK Signature Scheme v2 验证通过。
- 上游 `node --test` 运行入口规范化、API Base、后台导航、用量、终端、DNSHub、WAF 测试，共 20 项通过。另有 8 项本地 Node/SQLite 集成测试通过，包含登录、服务器写入和列表、WebSocket、终端中继及前端资源。额外的前端 WebSocket 模拟测试尝试启动 Vite，因 mkcert 无权安装开发 CA 停在初始化阶段。
- ADB 未发现设备，SDK 未安装模拟器。Android WebView、SAF、旋转软键盘、真实探针、实际 Turnstile 和边缘挑战没有设备实测。
