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
