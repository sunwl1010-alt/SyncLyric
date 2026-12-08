# 更新日志（CHANGELOG）

记录 SyncLyric 各版本的重点功能新增、问题修复与体验改进。

## [1.3.0] - 2026-12-07

### 新增
- **桌面外观与隐蔽摸鱼样式**：
  - 新增「隐蔽摸鱼」（`STEALTH`）低饱和配色与「极简摸鱼条」（`STEALTH_STRIP`）紧凑布局，锁定穿透后收拢为雾面半透微胶囊。
  - 新增逐字歌词时间轴解析（`.yrc` / 明文 `.qrc`）与逐字高亮开关、本地歌词目录扩展及「封面小窗」模式。
  - 新增可视化可配置全局热键卡片（「设置 → 全局热键」）与 Windows 开机后台自启开关。
- **现代化桌面端视觉与图标**：
  - 移除原生白色标题栏，替换为 36 dp 无边框暗色一体化顶栏（支持拖拽移动、双击最大化/还原、标准窗口控制按钮与四边拖拽缩放，并注入 Windows DWM 暗色阴影）。
  - 新增定制矢量应用图标（默认启用 Mint Pulse，统一覆盖窗口、任务栏、系统托盘、可执行文件与安装程序）。
- **全新自解压 Windows 安装包（`Setup.exe`）**：
  - 彻底绕开 Windows Installer（`msiexec`）在非管理员权限下写入 `D:\Config.Msi` 导致的 `Error: 5` 弹窗死循环与进度条卡死问题。
  - 支持自动检测既有安装目录覆盖更新、实时解压进度条、随时取消中止以及独立卸载程序 `Uninstall-SyncLyric.exe`。
- **内置使用说明**：在「连接设备」页补充 4 种连接方式适用场景与 USB `adb` 前置/替代方案指引。

### 修复
- **iPhone BLE 设备识别**：扫描已配对 BLE 设备时主动读取缓存 GATT 服务，准确识别使用随机广播名称（如 `NGNA...`）的 iPhone 为 `iPhone · ...`（「可同步歌词」）并置顶展示，同时默认折叠周围无关 BLE 广播。
- **悬浮歌词拖动闪烁**：改用 `WindowDraggableArea` 屏幕坐标拖拽配合防抖保存，解决局部坐标反馈抖动导致的拖动闪烁和移动缓慢问题。

---

## [1.1.1] - 2026-12-07

### 修复
- 优化 Windows 1.1.1 下 iPhone 蓝牙连接排查与识别：同时枚举经典蓝牙已配对 iPhone 以提示未发现 BLE 时的处理方式；打开 Apple Media Service（AMS）时采用共享读写模式并分别反馈打开/订阅失败原因；首次连接尚未收到切歌通知时主动读取当前曲目信息。

---

## [1.1.0] - 2026-12-01

### 新增
- **Milestone 2 纯蓝牙直连闭环**：
  - 接入 Windows 原生 `.NET 4.8 WinRT BLE Sidecar`（`win-ble-bridge.exe`），支持扫描与连接 Android SyncLyric BLE GATT 及 iOS Apple Media Service（AMS）。
  - Android 端新增 `BleGattServerTransport`，支持特征值通知串行 ACK 确认与 Gzip 分包回传歌词。
  - 新增 `TransportCoordinator`，实现 BLE / Wi-Fi / USB 多通道自动协同与无缝故障切换。

### 修复
- 修复 Android 15 前台服务 `dataSync` 类型的 `onTimeout()` 与权限类型分离；修复 WinRT 断线并发清理、WebSocket 替换会话隔离、mDNS 停止后残留与 `BleNotificationAckTracker` 乱序确认等并发稳定性问题。
- 修复网易云音乐搜索接口、OST 括号曲名规范化、Ktor WebSocket 15s 心跳保活以及 Android 覆写安装后的 `MediaSession` 自动重绑定问题。

---

## [1.0.1] - 2026-12-01

### 新增与优化
- 启用 ProGuard 裁剪瘦身桌面发行包；增加桌面端单实例保护、现代化系统托盘弹窗与 `scripts/install-desktop.ps1` 免管理员本地部署脚本。
- Android 伴侣端接入二维码扫码与 `synclyric://` 深链一扫即连，修复 USB 映射端口配置。

---

## [1.0.0] - 2026-11-30

### 新增
- 完成 SyncLyric KMP 工程初始化（`:shared` + `:desktopApp` + `:androidApp`）与 Milestone 1 核心闭环。
- 实现 Android 媒体会话采集、Wi-Fi（mDNS + WebSocket）/ USB（`adb reverse`）同步、多源双语歌词引擎（网易云/QQ/LRCLIB + SQLite 缓存）与 Win32 透明置顶穿透悬浮窗。
