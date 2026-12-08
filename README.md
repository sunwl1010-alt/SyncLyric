# SyncLyric

> 手机端继续用蓝牙耳机听歌，Windows 电脑端以极简、可穿透、可秒隐的桌面悬浮窗实时同步双语歌词，并支持全局快捷键反向控播。

## 下载与安装

前往项目的 **[GitHub Releases](https://github.com/sunwl1010-alt/SyncLyric/releases/latest)** 直接下载编译好的安装包：

- **Windows 桌面端**：下载 `SyncLyric-<version>-Setup.exe`，双击即可安装（无需管理员权限，自动识别原安装路径覆盖更新，不依赖 Windows Installer）。
- **Android 伴侣端**（iPhone 用户无需安装）：下载 `SyncLyric-<version>-Android.apk` 安装到手机。

---

## 核心特性

- **双端兼容、不抢蓝牙耳机**：
  - **iOS**：通过系统原生低功耗蓝牙 **BLE AMS** 直连读取任意音乐 App 播放信息与控制切歌，**iPhone 零安装 App**。
  - **Android**：轻量伴侣 App 通过 `MediaSession` 采集任意音乐 App 播放状态，支持 **BLE GATT**、**LAN Wi-Fi（mDNS 自动发现 / 扫码配对 / `synclyric://`）** 及 **USB (`adb reverse`)**，多通道无缝切换。
- **多源双语与逐字歌词**：聚合网易云音乐、QQ音乐与 LRCLIB 兜底，支持本地 SQLite 缓存、拦截页熔断降级、Android 手机代查回传 LRC，以及本地离线 `.lrc` / 逐字 `.yrc` / 明文 `.qrc` 目录匹配和手动换词。
- **隐蔽办公桌面悬浮窗**：支持单行、双行、封面小窗与 **「隐蔽摸鱼 + 极简摸鱼条」** 样式，支持锁定鼠标穿透（`WS_EX_TRANSPARENT`）、隐藏任务栏与 `Alt+Tab`（`WS_EX_TOOLWINDOW`）、不抢工作焦点（`WS_EX_NOACTIVATE`）与一键秒隐。
- **可配置全局热键与开机自启**：在桌面端「设置」中可自定义老板键（默认 `Ctrl+Alt+L`）、穿透锁定与切歌快捷键，支持后台开机自启与托盘快速控播。

---

## 适用场景与连接指南

### 4 种连接方式对照

| 连接方式 | 适用设备 | 适用场景 | 电脑前置要求 | 手机端准备 |
| --- | --- | --- | --- | --- |
| **iPhone 蓝牙 BLE (AMS)** | iPhone / iPad | 最省事，听歌不装 App | 本机蓝牙或免驱 USB 蓝牙适配器 | **无需装 App**；在 Windows 完成 BLE 配对（部分仅支持经典蓝牙的适配器可通过「手机连接」完成 BLE 绑定） |
| **Android Wi-Fi 扫码 / mDNS** | Android | 家庭或未隔离的同局域网 Wi-Fi | 与手机在同一 Wi-Fi（未开启 AP/访客隔离） | 安装 SyncLyric 伴侣 App，扫码或输入 PIN 连接 |
| **Android 蓝牙 BLE** | Android | 公司内网隔离、无 Wi-Fi 且电脑无 adb | 本机蓝牙或免驱 USB 蓝牙适配器 | 伴侣 App 内切至「蓝牙 BLE」并开启广播 |
| **Android USB 线连接** | Android | 无蓝牙、追求最低延迟、办公网隔离 | **需本机已有 `adb.exe`**（`ANDROID_HOME` / `Platform-Tools` / `PATH`）；若无 `adb` 可改用手机 **「USB 网络共享」** 走局域网连接 | 开启「开发者选项 → USB 调试」并允许授权（若走「USB 网络共享」则无需开启 USB 调试） |

### 快速上手

1. **连接手机**：
   - **iPhone**：在 Windows 完成低功耗蓝牙（BLE）配对 → 打开桌面端「连接设备 → 蓝牙连接 → 扫描蓝牙设备」→ 连接带 **「可同步歌词」** 标识的 `iPhone` 条目。
   - **Android（Wi-Fi）**：打开手机端 SyncLyric 并授予通知/媒体访问权限 → 扫桌面端二维码或输入 6 位 PIN。
   - **Android（蓝牙 BLE）**：手机端切至「蓝牙 BLE」开启广播 → 桌面端扫描并连接带 **「可同步歌词」** 的 `SyncLyric` 设备。
   - **Android（USB 线）**：确认电脑已配置 `adb` 且手机允许「USB 调试」→ 插线后点桌面端「配置 USB 连接」；若电脑未装 `adb`，可在手机开启「USB 网络共享」后改用上方局域网配对。
2. **桌面歌词与热键技巧**：
   - **拖动位置**：未锁定时按住悬浮歌词任意区域即可平滑拖动到屏幕角落。
   - **隐蔽摸鱼**：在「设置 → 悬浮歌词」选择 **「隐蔽摸鱼」** 配色 + **「极简摸鱼条」** 布局，锁定后自动收拢为半透雾面微胶囊。
   - **本地歌词与封面**：在「设置 → 歌词来源」指定本地文件夹，支持 `歌手 - 歌名.lrc` / `.yrc` / `.qrc` 以及按专辑名或 `歌手 - 歌名` 命名的 JPG/PNG 封面。

---

## 从源码构建

- **构建 Windows 安装包 `.exe`**（内置 ProGuard 裁剪、`win-ble-bridge.exe` 与快速自解压安装器）：
  ```powershell
  .\gradlew.bat :desktopApp:packageReleaseExe
  ```
  生成路径：`desktopApp/build/compose/binaries/main-release/exe/SyncLyric-<version>-Setup.exe`
- **一键构建并直接部署桌面端到 `D:\SyncLyric`**（适合办公电脑免安装包更新）：
  ```powershell
  .\scripts\install-desktop.ps1 -Build
  ```
- **单独编译原生 WinRT 蓝牙 BLE Sidecar**（基于 Windows 内置 `.NET 4.8 csc.exe`）：
  ```powershell
  powershell -ExecutionPolicy Bypass -File .\win-ble-bridge\build.ps1
  ```
- **构建 Android 伴侣 APK**：
  ```powershell
  .\gradlew.bat :androidApp:assembleDebug
  ```
  生成路径：`androidApp/build/outputs/apk/debug/androidApp-debug.apk`
- **运行自动化测试**：
  ```powershell
  .\gradlew.bat :shared:jvmTest :desktopApp:test
  ```

---

## 相关文档

- 版本更新记录：[CHANGELOG.md](./CHANGELOG.md)
- 产品与架构设计：[docs/architecture-design.md](./docs/architecture-design.md)
