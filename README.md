# SyncLyric

> 手机端继续用蓝牙耳机听歌，Windows 电脑端以极简、可穿透、可秒隐的桌面悬浮窗实时同步双语歌词，并支持全局快捷键反向控播。

## 核心亮点

- **双端兼容、不抢蓝牙耳机**：
  - **iOS**：通过系统原生低功耗蓝牙 **BLE AMS** 直连读取任意音乐 App 播放信息与控制切歌，**iPhone 零安装 App**。
  - **Android**：轻量伴侣 App 通过 `MediaSession` 采集任意音乐 App 播放状态，支持 **BLE GATT** 主通道及 **LAN Wi-Fi（mDNS 自动发现 + 内置扫码 / `synclyric://` 系统相机一扫即连）/ USB (`adb reverse`) WebSocket** 备选通道，无视公司内网隔离。
- **多源双语歌词引擎（支持受限办公网自适应降级）**：聚合网易云音乐、QQ音乐与 LRCLIB 兜底，支持本地 SQLite 缓存、拦截页熔断降级、Android 伴侣手机代查回传 LRC 及本地离线 `.lrc` 目录兜底，并具备单调时钟 60fps 外推、时间轴微调与手动换词绑定。
- **办公低打扰设计**：透明置顶悬浮条支持锁定鼠标穿透（`WS_EX_TRANSPARENT`）、隐藏任务栏与 `Alt+Tab`（`WS_EX_TOOLWINDOW`）、不抢工作焦点（`WS_EX_NOACTIVATE`）及老板键一键秒隐（`Ctrl+Alt+L`）。
- **可配置的全局热键**：在 Windows 客户端的「设置 → 全局热键」中可修改组合键、单独停用某项或关闭全部热键。修改即时生效，重启后保留。
- **KMP 统一技术栈**：基于 **Kotlin Multiplatform + Compose Multiplatform**（`:shared` + `:desktopApp` + `:androidApp`），Windows 蓝牙底层通过轻量原生 **WinRT BLE Sidecar** 隔离。

## 适用场景与连接指南

### 1. 4 种连接方式对比（按场景选择）

| 连接方式 | 适用设备 | 适用场景 | 电脑前置要求 | 手机端准备 |
| --- | --- | --- | --- | --- |
| **iPhone 蓝牙 BLE (AMS)** | iPhone / iPad | 最省事，听歌不装 App | 本机蓝牙或免驱 USB 蓝牙适配器 | **无需装 App**；在 Windows 完成 BLE 配对（需注意部分仅支持经典蓝牙的适配器需借助「手机连接」完成 BLE 绑定） |
| **Android Wi-Fi 扫码/mDNS** | Android | 家里/普通同局域网环境 | 与手机同一 Wi-Fi（未开启 AP/访客隔离） | 安装 SyncLyric 伴侣 App，扫码或输入 PIN 连接 |
| **Android 蓝牙 BLE** | Android | 公司内网隔离、无 Wi-Fi 且电脑无 adb | 本机蓝牙或免驱 USB 蓝牙适配器 | 伴侣 App 内切换为「蓝牙 BLE」并开启广播 |
| **Android USB 线连接** | Android | 无蓝牙、追求最低延迟、办公网隔离 | **需本机已有 `adb.exe`**（`ANDROID_HOME` / `Platform-Tools` / `PATH`）；若无 `adb` 可改用手机 **「USB 网络共享」** 走局域网连接 | 开「开发者选项 → USB 调试」并点允许（若走「USB 网络共享」则无需开启 USB 调试） |

> 提示：如果别人电脑**没有安装 `adb` 环境**，请优先使用 **Android 蓝牙 BLE**、**Wi-Fi 扫码**，或插 USB 线后在手机设置开启 **「USB 网络共享」** 再用局域网 IP / 扫码直连；直接点击客户端「配置 USB 连接」按钮依赖系统里可找到 `adb.exe`。

### 2. 分步上手操作说明

1. **安装 Windows 客户端**：
   - 双击打包生成的 `SyncLyric-1.3.0-Setup.exe`（免管理员权限，支持直接安装到 `D:\SyncLyric` 等任意可写目录；覆盖更新时会自动识别原安装路径，几秒内完成并保留个人配置与缓存）。
2. **手机端连接（四选一）**：
   - **iPhone**：在 Windows 完成低功耗蓝牙（BLE）配对 → 打开桌面端「连接设备 → 蓝牙连接 → 扫描蓝牙设备」→ 连接带 **「可同步歌词」** 标识的 `iPhone` 条目（系统会按需读取或由电脑端自动联网/本地匹配歌词）。
   - **Android（Wi-Fi）**：打开手机端 SyncLyric，授予「通知使用权 / 媒体会话权限」并开启同步 → 点击扫码扫描桌面端二维码（或选择自动发现的电脑并输入 6 位 PIN）。
   - **Android（蓝牙 BLE）**：手机端切至「蓝牙 BLE」模式并开启广播 → 桌面端「扫描蓝牙设备」→ 连接带 **「可同步歌词」** 的 `SyncLyric` 设备。
   - **Android（USB 线）**：确认电脑已配置 `adb` 且手机已允许「USB 调试」→ 插线后点击桌面端「配置 USB 连接」→ 手机端选择 USB 模式即可直连（无 `adb` 电脑可在手机开启「USB 网络共享」后走上方局域网配对）。
3. **办公桌面歌词与摸鱼模式使用技巧**：
   - **拖动摆放**：在未锁定状态下，按住悬浮歌词任意空白或文字区域即可平滑拖动到屏幕角落或任务栏上方。
   - **隐蔽摸鱼样式**：前往「设置 → 悬浮歌词」，配色选择 **「隐蔽摸鱼」**、布局选择 **「极简摸鱼条」**，锁定后会自动收拢为低饱和雾面半透微胶囊，深色编辑器不抢眼、浅色网页表格也清晰可读。
   - **防误触与秒隐**：点击「锁定穿透」开启鼠标穿透（不打断工作点击）；在「设置 → 全局热键」可自定义老板键（默认 `Ctrl+Alt+L` 一键隐藏/显示歌词）、锁定开关与切歌快捷键。
   - **本地离线歌词与封面**：在「设置 → 歌词来源」指定本地文件夹，支持 `歌手 - 歌名.lrc`、逐字 `.yrc` / 明文 `.qrc` 以及按专辑名或 `歌手 - 歌名` 命名的 JPG/PNG 封面。

## 当前进度

- [x] 完成产品需求、通信协议、核心同步算法、Win32 悬浮窗机制与三阶段路线图设计
- [x] **Milestone 1**（代码与自动化测试已完成，待真机实测验收）：初始化 KMP 工程并打通 Android + Windows（WebSocket / USB）完整闭环
- [x] **Milestone 2**（代码与自动化测试已完成，待搭载蓝牙适配器真机实测验收）：接入 `win-ble-bridge` WinRT Sidecar、iOS BLE AMS、Android `BluetoothGattServer`（Gzip 歌词分包回传）及 BLE / Wi-Fi / USB 自动无缝故障切换
- [ ] **Milestone 3**：逐字歌词进阶、外观预设与安装包分发

## 本地运行与打包

- **一键构建并免管理员安装 / 覆盖升级桌面端**（推荐办公电脑 / 非管理员账户使用，默认安装到 `D:\SyncLyric` 并自动编译内置 `win-ble-bridge.exe`、创建桌面与开始菜单快捷方式，彻底绕开 MSI 的 `D:\Config.Msi` 权限报错）：
  ```powershell
  .\scripts\install-desktop.ps1 -Build
  ```
- **单独编译原生 WinRT 蓝牙 BLE Sidecar**（基于 Windows 系统内置 `.NET 4.8 csc.exe` + `WinMetadata`，无需安装额外 SDK）：
  ```powershell
  powershell -ExecutionPolicy Bypass -File .\win-ble-bridge\build.ps1
  ```
  生成路径：`win-ble-bridge/bin/win-ble-bridge.exe`（构建桌面端时会自动打包至 `app/resources/win-ble-bridge.exe`）
- **打包快速自解压 Windows 安装包 `.exe`**（无需管理员权限，自动识别并覆盖已安装目录、实时进度条、彻底绕开 `Config.Msi Error: 5`）：
  ```powershell
  .\gradlew.bat :desktopApp:packageReleaseExe
  ```
  生成路径：`desktopApp/build/compose/binaries/main-release/exe/SyncLyric-<version>-Setup.exe`（已移除大型扩展图标库并启用 ProGuard 裁剪；不依赖 Windows Installer `msiexec`，可直接安装到 `D:\SyncLyric` 或任意可写目录，并在覆盖更新时自动记住原安装路径）。
- **打包免安装绿色便携版**（无需运行安装器）：
  ```powershell
  .\gradlew.bat :desktopApp:createReleaseDistributable
  ```
  生成路径：`desktopApp/build/compose/binaries/main-release/app/SyncLyric/SyncLyric.exe`
- **构建 Windows MSI 和 Android Release APK**：
  ```powershell
  .\gradlew.bat :desktopApp:packageReleaseMsi :androidApp:assembleRelease
  ```
  MSI 位于 `desktopApp/build/compose/binaries/main-release/msi`。Android Release APK 位于 `androidApp/build/outputs/apk/release`，正式分发前使用项目已有的 Android 签名密钥签名。
- **构建 Android 伴侣 Debug APK**：
  ```powershell
  .\gradlew.bat :androidApp:assembleDebug
  ```

## 文档导航

- 完整产品与架构设计：[docs/architecture-design.md](./docs/architecture-design.md)

## Milestone 3 使用说明

- 在「设置 → 歌词来源」指定本地歌词文件夹。可放入 `歌手 - 歌名.lrc`、`.yrc` 或明文 `.qrc`。同一首歌优先匹配逐字文件，普通 LRC 保留逐行显示。[YRC 与 QRC 格式参考](https://amll.dev/en/guides/lyric/formats)
- 在「设置 → 悬浮歌词」切换单行、双行或封面小窗，设置字体、字号、描边、配色和逐字高亮。封面小窗从本地歌词文件夹读取按专辑名或 `歌手 - 歌名` 命名的 JPG、JPEG 和 PNG。
- Windows 安装版可在「设置 → 悬浮歌词」中开启或关闭开机自启。自启时应用在后台启动，可通过托盘打开管理面板。

## Windows 1.1.1：iPhone 蓝牙连接排查

在一台使用 USB 蓝牙适配器的 Windows 台式机上，验证了从系统配对到 SyncLyric 读取歌曲信息的完整流程。Windows 的蓝牙设置和 SyncLyric 分别显示系统连接状态及歌词同步所需的媒体连接状态。

| 现象 | 原因与处理 |
| --- | --- |
| Windows 显示 iPhone 已连接，SyncLyric 只显示附近的 BLE 设备 | Windows 当时只完成了经典蓝牙配对。旧版仅枚举低功耗蓝牙（BLE）设备，1.1.1 会同时识别已配对的 iPhone。 |
| SyncLyric 显示「经典蓝牙 · 未发现 BLE」 | 歌词同步还需要低功耗蓝牙连接。在 Windows「手机连接」中选择 iPhone，使用手机相机扫码并确认配对，再回到 SyncLyric 重新扫描，选择标为「iPhone BLE」的设备。 |
| BLE 配对成功后，旧版仍报「未发现 Apple Media Service」 | WinRT 能发现媒体服务（AMS），但旧版直接读取特征时被拒绝访问。1.1.1 会先以共享读写模式打开服务，并分别报告打开或订阅失败。 |
| 首次连接时有播放进度，但没有歌名 | 部分播放器仅推送初始播放状态。1.1.1 在尚未收到曲目信息时主动读取当前曲目，无需等待下一次切歌。 |
