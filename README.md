# SyncLyric

> 手机端继续用蓝牙耳机听歌，Windows 电脑端以极简、可穿透、可秒隐的桌面悬浮窗实时同步双语歌词，并支持全局快捷键反向控播。

## 核心亮点

- **双端兼容、不抢蓝牙耳机**：
  - **iOS**：通过系统原生低功耗蓝牙 **BLE AMS** 直连读取任意音乐 App 播放信息与控制切歌，**iPhone 零安装 App**。
  - **Android**：轻量伴侣 App 通过 `MediaSession` 采集任意音乐 App 播放状态，支持 **BLE GATT** 主通道及 **LAN Wi-Fi（mDNS 自动发现 + 内置扫码 / `synclyric://` 系统相机一扫即连）/ USB (`adb reverse`) WebSocket** 备选通道，无视公司内网隔离。
- **多源双语歌词引擎（支持受限办公网自适应降级）**：聚合网易云音乐、QQ音乐与 LRCLIB 兜底，支持本地 SQLite 缓存、拦截页熔断降级、Android 伴侣手机代查回传 LRC 及本地离线 `.lrc` 目录兜底，并具备单调时钟 60fps 外推、时间轴微调与手动换词绑定。
- **办公低打扰设计**：透明置顶悬浮条支持锁定鼠标穿透（`WS_EX_TRANSPARENT`）、隐藏任务栏与 `Alt+Tab`（`WS_EX_TOOLWINDOW`）、不抢工作焦点（`WS_EX_NOACTIVATE`）及老板键一键秒隐（`Ctrl+Alt+L`）。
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
- **打包 ProGuard 瘦身版标准 Windows 安装包 `.exe`**（适合有管理员权限的环境分发使用）：
  ```powershell
  .\gradlew.bat :desktopApp:packageReleaseExe
  ```
  生成路径：`desktopApp/build/compose/binaries/main-release/exe/SyncLyric-<version>.exe`（已移除大型扩展图标库并启用 ProGuard 裁剪；升级安装需递增 `packageVersion`。注意：若在无管理员权限的电脑上将安装包安装/覆盖到非 `C:` 盘如 `D:\`，Windows Installer 可能因无权修改 `D:\Config.Msi` 权限而报 `Error: 5`，此时请改用上方的 `scripts/install-desktop.ps1`）。
- **打包免安装绿色便携版**（无需运行安装器）：
  ```powershell
  .\gradlew.bat :desktopApp:createReleaseDistributable
  ```
  生成路径：`desktopApp/build/compose/binaries/main-release/app/SyncLyric/SyncLyric.exe`
- **构建 Android 伴侣 Debug APK**：
  ```powershell
  .\gradlew.bat :androidApp:assembleDebug
  ```

## 文档导航

- 完整产品与架构设计：[docs/architecture-design.md](./docs/architecture-design.md)
