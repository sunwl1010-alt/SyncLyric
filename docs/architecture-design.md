# 手机音乐 → 电脑同步歌词工具：产品与架构设计文档

> **项目暂定代号**：SyncLyric  
> **核心场景**：上班/办公期间手机连蓝牙耳机听歌，不方便频繁看手机，在 Windows 电脑屏幕上以极简、低调、可穿透、可秒隐的方式实时同步显示双语歌词，并支持键盘快捷键反向切歌、暂停与音量调节。

---

## 1. 产品决策总览（已达成共识）

| 决策维度 | 最终选定方案 | 核心理由 |
| :--- | :--- | :--- |
| **双端兼容策略** | 电脑端统一引擎 + **iOS 原生免装 App（BLE AMS）** + **Android 轻量伴侣 App（MediaSession）** | 绕开 iOS 沙盒限制、兼容网易云/QQ音乐/Apple Music/Spotify 等任意原生音乐 App、不劫持蓝牙耳机音频 |
| **电脑端系统** | 首版专注 **Windows 10/11**（架构预留 macOS 扩展） | 聚焦打磨 WinRT 蓝牙、透明穿透悬浮窗、隐藏任务栏图标与全局热键 |
| **通信通道** | **iOS**：BLE AMS 直连；**Android**：BLE GATT 为主 + WebSocket（局域网 Wi-Fi 与 USB `adb reverse` 共用一套协议）备选 | 无视公司内网隔离、零后端服务器、高容错；LAN 与 USB 共用同一套 WebSocket JSON 协议 |
| **歌词引擎** | 多源聚合（**网易云 + QQ音乐 + LRCLIB** 兜底）+ 逐行 LRC + 双语翻译 + 本地 SQLite 缓存 + 手动换词与时间偏移微调；**受限办公网自适应策略**（电脑直连 → LRCLIB → Android 伴侣手机代查回传 LRC + 本地离线 `.lrc` 目录兜底） | 蓝牙标准协议不含歌词字段；电脑端一次拉词、本地 60fps 丝滑推演；即使公司防火墙屏蔽音乐网站，也可借助手机 4G/5G 或 LRCLIB 无感获取双语歌词 |
| **电脑端 UI 形态** | **极简悬浮歌词条**（锁定穿透、1~2 行、一键老板键秒隐、无任务栏/Alt+Tab 图标）+ **系统托盘管理窗**（配对、多行预览、搜词/微调） | 兼顾办公低调与 Win10/11 稳定性，避免强改系统任务栏带来的版本兼容坑 |
| **反控能力** | 播放/暂停、上一首/下一首、音量调节 + 全局快捷键（双端一致） | iOS AMS 与 Android MediaSession 原生一致支持，上班无需伸手碰手机 |
| **技术栈** | **KMP + Compose Multiplatform**（Windows 桌面 + Android 伴侣全 Kotlin 共享核心）+ Windows 轻量原生 **WinRT BLE 桥接子进程（Sidecar）** | 双端高度复用核心逻辑、Android 原生零桥接、Windows 原生支持单进程多窗口透明悬浮，且隔离 WinRT 底层复杂度 |
| **实施顺序** | **Milestone 1**：先打通 Android + Windows（WebSocket / USB）闭环 → **Milestone 2**：接 BLE（Android GATT + iOS AMS）→ **Milestone 3**：体验打磨与打包分发 | 绕开前期蓝牙真机联调阻塞，最快验证核心查词、同步与悬浮窗日常体验 |

### 参考开源生态与差异化定位

| 参考项目 | 思路亮点 | 本项目定位与改进 |
| :--- | :--- | :--- |
| `byodian/lyric-connector` | Windows 直连 iPhone BLE AMS，手机零安装 | 借鉴其 BLE AMS 协议与时钟推演机制，补齐 **Android 伴侣端**、**国内双语歌词源** 与 **USB/Wi-Fi 备选通道** |
| `dUwUb2004/LyricSync` | 手机播歌 + 电脑同步歌词与远程控播 | 引入 **BLE 蓝牙免网络模式** 解决公司内网隔离痛点，并支持 iOS 免装直连 |
| `DhruvHarani1/lyra` | `Lyra Connect` 局域网配对实现多端同步展示歌词 | 从“自建播放器同步”转向“监听手机现有原生音乐 App”，零迁移歌单成本 |
| `Lyricify` / `BetterLyrics` | 成熟的 Windows 桌面歌词体验与多源搜词 | 专注「**手机端播放 → 电脑同步**」跨设备场景，弱化本机播放器依赖，强化办公低打扰与老板键体验 |

---

## 2. 总体系统架构

```mermaid
flowchart LR
    subgraph Mobile["手机端（音频继续走耳机）"]
        IOS["iPhone 原生系统\n(任意音乐 App + BLE AMS)"]
        AND_APP["Android 伴侣 App\n(NotificationListener + MediaSession\n+ 复用 :shared 手机代查)"]
    end

    subgraph Transport["传输适配层"]
        BLE_BRIDGE["WinRT BLE Sidecar\n(Rust 或 C# NativeAOT)\nstdio NDJSON IPC"]
        WS_SRV["Local WebSocket Server\n(Ktor Server)\nLAN Wi-Fi / USB adb reverse"]
    end

    subgraph SharedCore["KMP 共享核心 (:shared)"]
        SRC_IF["PlaybackSource 统一抽象\n(播放状态 + 代查歌词通道)"]
        SNAP["切歌防抖 & 状态机\n(TrackSessionManager)"]
        CLOCK["本地单调时钟推演引擎\n(PlaybackClockEngine)"]
        LYRIC_ENG["多源歌词聚合与内网降级\n(网易云/QQ直连 / LRCLIB / 离线 .lrc)"]
        CACHE["SQLite 本地缓存\n(歌词 + 手动偏移/换词)"]
    end

    subgraph DesktopUI["Windows 桌面端 (:desktopApp - Compose)"]
        OVERLAY["窗口 1: 悬浮歌词条\n(AlwaysOnTop + 鼠标穿透 + 无任务栏图标)"]
        TRAY["系统托盘 + 窗口 2: 管理面板\n(配对 / 多行预览 / 换词 / 偏移)"]
        HOTKEY["Win32 JNA 模块\n(老板键 / 全局切歌热键)"]
    end

    IOS -- "BLE GATT (AMS)" --> BLE_BRIDGE
    AND_APP -- "BLE GATT (状态与 LRC 分包)" --> BLE_BRIDGE
    AND_APP -- "WebSocket JSON (LAN / USB)" --> WS_SRV

    BLE_BRIDGE <--> SRC_IF
    WS_SRV <--> SRC_IF
    SRC_IF --> SNAP
    SNAP --> CLOCK
    SNAP --> LYRIC_ENG
    LYRIC_ENG -. "受限内网降级: lyric_req / lyric_res" .-> SRC_IF
    LYRIC_ENG <--> CACHE
    CLOCK --> OVERLAY
    LYRIC_ENG --> OVERLAY
    CLOCK --> TRAY
    LYRIC_ENG --> TRAY
    HOTKEY -. "老板键 / 反控指令" .-> OVERLAY
    HOTKEY -- "RemoteCommand" --> SRC_IF
    TRAY -- "RemoteCommand" --> SRC_IF
```

---

## 3. KMP Monorepo 工程模块划分

```text
SyncLyric/
├── README.md
├── docs/
│   └── architecture-design.md           # 产品与架构设计文档
│
├── shared/                              # KMP 共享核心模块 (commonMain / androidMain / jvmMain)
│   └── src/commonMain/kotlin/com/synclyric/
│       ├── protocol/                    # 统一数据模型、WebSocket JSON 协议、BLE UUID 常量
│       ├── sync/                        # TrackSessionManager (切歌防抖) & PlaybackClockEngine (时钟推演)
│       ├── lyrics/                      # LyricAggregator、LrcParser、双语合并、歌名清洗、相似度打分
│       │   └── providers/               # NeteaseProvider、QQMusicProvider、LrcLibProvider
│       └── storage/                     # SQLDelight / SQLite 缓存 (歌词内容 + 用户偏移/指定曲目映射)
│
├── desktopApp/                          # Windows 桌面端 (Compose Multiplatform JVM)
│   └── src/jvmMain/kotlin/com/synclyric/desktop/
│       ├── transport/                   # WsPlaybackSource (Ktor WS)、AdbReverseHelper、BleSidecarSource
│       ├── win32/                       # JNA Win32 封装 (WS_EX_TRANSPARENT、WS_EX_TOOLWINDOW、WS_EX_NOACTIVATE、RegisterHotKey)
│       ├── ui/overlay/                  # 极简透明悬浮歌词窗 (1~2 行、平滑切换、悬停解锁控制)
│       ├── ui/panel/                    # 托盘管理面板 (连接配对二维码、多行滚动预览、手动搜词、偏移微调)
│       └── tray/                        # 系统托盘菜单与状态图标
│
├── androidApp/                          # Android 轻量伴侣端 (Kotlin + Jetpack Compose)
│   └── src/main/kotlin/com/synclyric/android/
│       ├── media/                       # MediaNotificationListenerService + MediaController 封装
│       ├── transport/                   # WsClientTransport (LAN/USB) + BleGattServerTransport (Milestone 2)
│       ├── service/                     # ForegroundSyncService (后台保活)
│       └── ui/                          # 单页极简 UI (权限引导、扫码/PIN 配对、连接模式切换、状态灯)
│
└── win-ble-bridge/                      # [Milestone 2] Windows 原生 WinRT BLE 轻量 Sidecar
    ├── build.ps1                        # 基于系统内置 .NET 4.8 csc.exe + WinMetadata 零依赖编译
    └── src/                             # stdio NDJSON IPC + WinRT BLE / iOS AMS / Gzip 分包 + --mock 测试模式
```

> **关于 Milestone 2 的 `win-ble-bridge` 实现说明**
> - 本工程已基于 Windows 10/11 原生 WinRT `WinMetadata` + 系统内置 `.NET Framework 4.8 csc.exe` 实现零额外 SDK 依赖编译，单文件可执行程序仅约 `51 KB`（打包进 `SyncLyric/app/resources/win-ble-bridge.exe`），并通过 **stdio NDJSON** 与 Kotlin 主进程解耦（同时提供 `--mock` 模式供自动化端到端测试）。

---

## 4. 统一通信协议设计

### 4.1 核心领域模型（`shared/protocol`）

无论底层数据来自 **iOS BLE AMS**、**Android BLE GATT** 还是 **Android WebSocket**，进入 `:shared` 后都归一化为同一组不可变事件：

```kotlin
@Serializable
enum class PlayStatus {
    PLAYING,
    PAUSED,
    STOPPED
}

@Serializable
data class TrackMetadata(
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val sourcePackage: String = "" // 如 com.netease.cloudmusic，用于清洗规则微调
)

@Serializable
data class PlaybackState(
    val status: PlayStatus,
    val positionMs: Long,
    val playbackRate: Float = 1.0f,
    val capturedAtMonoMs: Long     // 采集端单调时间戳（用于计算传输延迟）
)

@Serializable
enum class RemoteCommand {
    PLAY,
    PAUSE,
    TOGGLE_PLAY_PAUSE,
    NEXT,
    PREVIOUS,
    VOLUME_UP,
    VOLUME_DOWN
}

@Serializable
data class LyricFetchRequest(
    val requestId: String,
    val trackKey: String,
    val title: String,
    val artist: String,
    val durationMs: Long = 0L
)

@Serializable
data class LyricPayload(
    val requestId: String,
    val trackKey: String,
    val provider: String,          // e.g. "netease", "qq", "lrclib", "none"
    val lrcContent: String = "",
    val translatedLrcContent: String? = null
)
```

### 4.2 通道一：WebSocket（Android LAN Wi-Fi & USB 共用）

- **服务发现与配对**：
  - **LAN 模式**：Windows 端启动 Ktor WebSocket Server（默认端口 `18421`）并广播 mDNS（`_synclyric._tcp.local.`），同时在托盘面板展示配对二维码（内含 `ip:port` + 一次性 6 位 Token）。手机扫码后持久化信任 Token，防止公司同局域网他人误连。
  - **USB 模式（零网络兜底）**：Windows 端检测 USB 设备后自动执行 `adb reverse tcp:18421 tcp:18421`（自动探测本机 ADB 或支持内置精简 `adb.exe` 路径配置），Android 端直接连接 `ws://127.0.0.1:18421`，与 LAN 模式 100% 复用同一套 JSON 协议。
- **消息帧（JSON）**：
  - 手机 → 电脑：`{"type":"track","seq":12,"title":"晴天","artist":"周杰伦","album":"叶惠美","durationMs":269000}`
  - 手机 → 电脑：`{"type":"state","seq":13,"status":"PLAYING","positionMs":45200,"rate":1.0}`
  - 电脑 → 手机：`{"type":"cmd","command":"NEXT"}`
  - 电脑 → 手机（受限内网请求代查）：`{"type":"lyric_req","requestId":"req-12","trackKey":"晴天|周杰伦|269000","title":"晴天","artist":"周杰伦","durationMs":269000}`
  - 手机 → 电脑（代查回传 LRC）：`{"type":"lyric_res","requestId":"req-12","trackKey":"晴天|周杰伦|269000","provider":"netease","lrcContent":"[00:00.00]...","translatedLrcContent":null}`
  - 双向心跳：`{"type":"ping"}` / `{"type":"pong"}`（每 10 秒一次，断连后指数退避自动重连）。

### 4.3 通道二：BLE GATT（Milestone 2）

#### iOS 端：直连原生 Apple Media Service (AMS)
- **Service UUID**：`89D3502B-0F36-433A-8EF4-C502AD55F8DC`
- **核心 Characteristics**：
  1. `Entity Update`（`2F7CABCE-808D-411F-9A0C-BB92BA96C102`）：写入订阅 `EntityIDPlayer (PlaybackInfo)` 与 `EntityIDTrack (Artist, Album, Title, Duration)`，接收实时 Notify。
  2. `Entity Attribute`（`C6B2F38C-23AB-46D8-A6AB-A3A870BBD5D7`）：当 Notify 标志位出现 `EntityUpdateFlagTruncated`（长歌名或中文字符被 BLE MTU 截断）时，主动写入目标 Attribute ID 并 Read 完整 UTF-8 字符串。
  3. `Remote Command`（`9B3C81D8-57B1-4A8A-B8DF-0E56F7CA51C2`）：写入标准指令字节：
     - `0x00`：Play
     - `0x01`：Pause
     - `0x02`：TogglePlayPause
     - `0x03`：NextTrack
     - `0x04`：PreviousTrack
     - `0x05`：VolumeUp
     - `0x06`：VolumeDown

#### Android 端：自定义 BLE GATT Server
- 暴露 1 个自定义 Service UUID，语义与 AMS 镜像对齐，并扩展可选的手机代查歌词回传通道：
  - `TrackInfo`（Notify + Read，UTF-8 JSON，优先协商 MTU ≥ 247 字节，超长自动分包）
  - `PlaybackState`（Notify + Read，16 字节定长二进制：`status + positionMs + rate + seq`，极致省电）
  - `RemoteCommand`（Write Without Response，单字节枚举指令；复用下发 `RequestLyrics` 指令触发手机代查）
  - `LyricTransfer`（可选第 4 特征，Notify；手机将 `:shared` 搜到的歌词文本做 Gzip 压缩后按分包协议推送回电脑，单首歌仅约 1~2 KB，约 10~15 个分包可在 0.5 秒内传完）

#### WinRT Sidecar ↔ Kotlin Desktop IPC
- 启动 `win-ble-bridge.exe` 后，通过标准输出 `stdout` 按行吐出 NDJSON 事件（扫描设备列表、连接状态、Track/State 更新），Kotlin 主进程通过 `stdin` 按行下发命令（扫描、连接指定设备、发送 `RemoteCommand`）。
- 进程异常退出时由 `BleSidecarSource` 自动重启并尝试重连上次设备。

---

## 5. 核心算法与关键体验机制

### 5.1 歌词时钟推演与防抖同步（`PlaybackClockEngine`）

蓝牙和 MediaSession 都**不会**每秒推送 60 次进度，为了实现 60fps 丝滑同步且不乱跳：

1. **单调时钟外推**：每次收到有效进度锚点 `(anchorPosMs, anchorMonoMs, rate)`，桌面端用本地单调时钟 `System.nanoTime()` 推算当前精确位置：

```text
effectivePos(t) = anchorPosMs + (t_mono - anchorMonoMs) * rate + userOffsetMs
```

2. **死区防抖校准（Anti-Jitter Deadband）**：
   - 正常播放期间收到校准包时，计算偏差 `delta = |reportedPos - predictedPos|`：
   - 若 `delta <= 350 ms`：判定为网络或蓝牙传输抖动，**忽略不跳变**（避免歌词行闪烁或反复横跳）。
   - 若 `delta > 350 ms` 或播放状态发生改变（暂停 / 恢复 / 用户拖动进度条）：立即重置锚点对齐。
3. **切歌快照防抖（Snapshot Debounce）**：
   - 手机切歌时，`title`、`artist`、`durationMs` 往往在 50~150ms 内分 2~3 条事件到达。
   - 设置 **200ms 切歌防抖窗口**：元数据变更后先置空旧歌词并等待 200ms 窗口稳定，再触发一次最终歌词查询，杜绝拿“旧歌手 + 新歌名”误搜的竞态问题。

### 5.2 多源歌词清洗、聚合与打分（`LyricAggregator`）

```mermaid
flowchart TD
    IN["收到稳定 TrackMetadata"] --> NORM["歌名与歌手清洗\n(剔除 MV / Live / feat 噪声标签，同时保留原串)"]
    NORM --> CACHE{"命中本地 SQLite 缓存?\n(含用户手动绑定记录)"}
    CACHE -- "命中" --> MERGE["LRC 解析与双语时间轴对齐"]
    CACHE -- "未命中" --> FETCH["并发或瀑布流请求歌词源\n1. 网易云 / QQ音乐\n2. LRCLIB 兜底"]
    FETCH --> SCORE["候选曲目打分排序\n(歌名 40% + 歌手 30% + 时长差小于 3s 30%)"]
    SCORE --> SAVE["写入本地 SQLite 缓存"]
    SAVE --> MERGE
    MERGE --> OUT["输出 Timeline(LyricLine) 给 UI 渲染"]
```

- **双语对齐规则**：若歌词源同时返回原文 LRC 与翻译 `tlyric`，按时间戳配对（允许 `±50 ms` 误差合并到同一 `LyricLine(startMs, original, translated)`），UI 层支持一键切换「双语 / 仅原文 / 仅译文」。
- **纠偏记忆**：在托盘管理窗中支持：
  - **时间轴微调**：`-500ms / -100ms / +100ms / +500ms` 快捷按钮，实时生效并按 `trackKey` 存入 SQLite。
  - **手动换词**：输入关键词重新搜索多源候选列表并手工点选绑定，后续再播同一首歌永久优先使用该绑定。

#### 受限办公网 / 屏蔽音乐网站自适应降级策略

针对「公司电脑可上外网，但上网行为管理可能屏蔽网易云/QQ音乐等娱乐域名」的办公网络环境，搜词引擎按以下 4 级阶梯自动降级（单次切换透明无感，且均复用 `:shared` 同一套 `LyricAggregator`）：

1. **L0 — 本地缓存与离线 `.lrc` 目录优先**：优先检索 SQLite 历史缓存；未命中时可选扫描用户指定的本地离线 `.lrc` 歌词文件夹，零网络请求即刻出词。
2. **L1 — 电脑端直连国内歌词源**：优先在桌面端直连网易云 / QQ音乐源；受限环境下若无法访问，则不强行绕行，自动进入下方降级路径。
3. **L2 — 开源开发域名兜底（LRCLIB）**：若国内音乐域名触发超时、SSL 异常或拦截页熔断，自动切换至开源稳定的 LRCLIB 接口（通常不被归类为娱乐站点）。
4. **L3 — Android 手机代查歌词（Mobile-Assisted Fetch）**：由于伴侣端直接复用 `:shared` 中的 `LyricAggregator`，当电脑端受限不可达时，由电脑下发 `lyric_req`，Android 端利用手机 4G/5G 网络代查网易云 / QQ / LRCLIB，再通过 WebSocket（毫秒级）或 BLE GATT 分包（<0.5s）将结果回传电脑并写入 SQLite 缓存。
   - **可配置模式**：桌面端提供「**自动降级（推荐）** / **始终手机代查** / **仅电脑直连**」三档策略开关。
   - **iOS 免装端边界说明**：因 iPhone 端不装 App，BLE AMS 协议无法反传完整 `.lrc` 文本；在公司封锁娱乐站点时，iOS 端主要依靠 `L0`（本地缓存与离线目录）+ `L2`（LRCLIB 兜底）稳定工作（自定义反代能力可留待后续版本按需扩展）。

### 5.3 Windows 办公「摸鱼」窗口机制（`win32/`）

为了做到「上班盯屏幕时极其自然、同事/领导路过不易察觉、操作不抢工作窗口焦点」：

| 特性 | Win32 / Compose 实现方式 | 体验效果 |
| :--- | :--- | :--- |
| **透明无边框置顶** | Compose `Window(transparent = true, undecorated = true, alwaysOnTop = true)` | 纯文字悬浮，带轻微描边或阴影保证在浅色文档与深色 IDE 上都清晰可读 |
| **隐藏任务栏与 Alt+Tab** | JNA 设置 `GWL_EXSTYLE |= WS_EX_TOOLWINDOW` | 任务栏和 `Alt+Tab` 切换器里完全看不到歌词窗口 |
| **不抢当前窗口焦点** | JNA 设置 `WS_EX_NOACTIVATE` | 鼠标掠过或点击悬浮条控件时，输入光标不会从 IDE / Word / 微信里跳走 |
| **锁定后鼠标完全穿透** | JNA 动态切换 `WS_EX_TRANSPARENT \| WS_EX_LAYERED` | 锁定后点击歌词区域的任意位置直接穿透到底层软件；解锁可自由拖动位置 |
| **老板键 & 全局反控** | Win32 `RegisterHotKey` | `Ctrl+Alt+L` 秒隐/恢复歌词；`Ctrl+Alt+Space / Left / Right` 全局暂停与切歌（支持自定义改键） |
| **双屏拔插防丢失** | 启动及 `WM_DISPLAYCHANGE` 时校验窗口坐标是否在当前屏幕工作区内 | 外接显示器拔掉后自动拉回主屏底部，绝不会丢到屏幕可见区域外 |

---

## 6. 高频踩坑与规避清单

1. **国产 App 开启「车载蓝牙歌词」污染歌名**
   - *现象*：手机端网易云/QQ音乐开启蓝牙歌词后，系统 `title` 每 3 秒变成当前句歌词，导致电脑端高频误搜且全错。
   - *规避*：在 `TrackSessionManager` 中检测异常高频变更（例如 15 秒内 `title` 连续变更 `>= 3` 次且 `durationMs` 不变），自动暂停搜词并在托盘弹窗提示用户关闭手机音乐 App 的「蓝牙歌词」开关。
2. **Android 后台保活与通知权限失效**
   - *现象*：国产 ROM（MIUI / ColorOS / OriginOS / HarmonyOS）息屏几分钟后杀后台导致同步中断。
   - *规避*：使用 `ForegroundService`（低优先级静默常驻通知）+ 首次启动引导页一键跳转开启「通知使用权」与「忽略电池优化」，并展示实时健康状态灯。
3. **iOS BLE AMS 加密配对与中文截断**
   - *现象*：未配对直接读取 AMS 会报 `AccessDenied`；长歌名或中文歌手名只返回前半截。
   - *规避*：引导先在 Windows 系统蓝牙配对 iPhone；WinRT 订阅特征时显式要求 `ProtectionLevel.EncryptionRequired`；检测 `EntityUpdateFlagTruncated` 标志后自动通过 `EntityAttribute` 补拉完整 UTF-8 字符串。
4. **国内非官方歌词接口变动或限流**
   - *现象*：单一平台接口改版或频繁请求触发 403/风控。
   - *规避*：严格封装 `LyricProvider` 策略接口、本地 SQLite 缓存命中即零请求、切歌 200ms 防抖防刷接口、单源超时（2s）自动降级到其余源及开源稳定的 **LRCLIB**。
5. **公司电脑防火墙拦截局域网 WebSocket**
   - *现象*：Windows 防火墙首次弹窗被拒或被公司策略封禁，导致 Android LAN 连不上。
   - *规避*：主通道走 **BLE 蓝牙**（完全不受网络防火墙影响），备选 **USB `adb reverse`**（走本机 `127.0.0.1` 同样不走局域网防火墙），LAN 模式提供清晰端口放行提示。
6. **公司上网行为管理返回 HTTP 200 拦截 HTML 页或自签 SSL 拦截**
   - *现象*：部分企业防火墙屏蔽网易云/QQ音乐时不会直接断网，而是返回一段 HTTP 200 的“禁止访问娱乐网站”HTML 提示页或弹出证书错误，若按普通 200 响应解析会导致歌词源误判可用或解析崩溃。
   - *规避*：请求响应严格校验 `Content-Type` 为 `application/json` 且通过结构化 Schema 解析校验；一旦发生超时、SSL 证书校验异常或识别到 HTML 拦截页，立即对该直连歌词源触发 **10 分钟熔断**，跳过重试并即时降级至 **LRCLIB / Android 手机代查**。

---

## 7. 分阶段实施路线图

### Milestone 1：Android + Windows 完整闭环（WebSocket / USB）— *最快落地可用*
- [x] 初始化 KMP + Compose Multiplatform 多模块工程（`:shared`, `:desktopApp`, `:androidApp`）
- [x] 实现 `:shared` 核心：统一协议模型（含 `LyricFetchRequest` / `LyricPayload`）、`TrackSessionManager`、`PlaybackClockEngine`、LRC 解析与双语合并、多源聚合器（网易云 / QQ音乐 / LRCLIB + 拦截页熔断器）与 SQLite 缓存
- [x] 实现 `:androidApp`：通知监听 + `MediaSession` 采集/反控、前台保活服务、WebSocket 客户端（扫码配对 + USB `127.0.0.1` 模式）、复用 `:shared` 的手机代查歌词响应器（`lyric_req` / `lyric_res`）、极简状态页
- [x] 实现 `:desktopApp`：Ktor WebSocket Server + mDNS + USB `adb reverse` 辅助、本地离线 `.lrc` 目录兜底、透明穿透悬浮歌词条（`WS_EX_TOOLWINDOW` + `WS_EX_NOACTIVATE` + `WS_EX_TRANSPARENT` + 老板键 + 全局热键）、托盘管理窗（多行预览 + 手动换词 + 时间微调 + 搜词模式切换）
- [ ] **验收标准**：Android 手机连耳机播放网易云/QQ/Apple Music，Windows 电脑秒出同步双语悬浮歌词；在模拟封锁音乐域名的网络下可自动熔断并无缝通过手机代查或 LRCLIB 拿到歌词，锁定可穿透操作底层应用，快捷键可秒隐与切歌（已完成全部编码与自动化单测/集成测试，待真机实测验收）。

### Milestone 2：纯蓝牙 BLE 升级（上班免网络 + 兼容 iPhone）
- [x] 新建 `win-ble-bridge` 轻量原生 WinRT BLE Sidecar（stdio NDJSON 协议 + 零外设依赖编译 + `--mock` 端到端测试）
- [x] 实现 **iOS BLE AMS** 加密订阅、`EntityAttribute` 截断补拉与 `RemoteCommand` 反控（**iPhone 零装 App**）
- [x] 为 `:shared` 补充 16 字节状态二进制编解码、`BleChunkCodec`/`BleChunkReassembler`（Gzip）及 AMS 解析；为 `:androidApp` 增加 `BluetoothGattServer` 外设模式（含 `LyricTransfer` Gzip 分包回传特征与串行通知队列），实现桌面端 `TransportCoordinator` 自动在 USB / Wi-Fi / BLE 间无缝切换
- [ ] **验收标准**：公司电脑断外网 Wi-Fi（仅内网）或手机切 5G，在配备蓝牙 BLE 适配器的 Windows 电脑上实测 iPhone 与 Android 直接通过蓝牙稳定同步歌词与切歌，且 Android 端纯蓝牙下可代查并回传新歌歌词（已完成全部编码与自动化集成测试，待搭配蓝牙适配器真机实测验收）。

### Milestone 3：体验进阶与打包分发
- [x] 可选升级：本地 YRC / 明文 QRC 解析与逐字渐变渲染，兼容逐行 LRC 与双语合并
- [ ] 可选扩展：支持配置个人域名 / Cloudflare Worker 自定义歌词反代网关（Custom BaseURL），强化受限内网下的 iOS 免装端国内词源访问
- [x] 桌面端高级外观：系统字体、字号、描边、颜色预设，单行 / 双行 / 本地专辑封面小窗切换，以及 Windows 安装版开机自启设置
- [x] Windows 发布构建：生成 1.3.0 自包含 EXE 和 MSI，验证产品版本、安装文件及内置 `win-ble-bridge.exe`
- [ ] Android 发布构建：生成 Release APK，并使用项目既有签名身份完成正式签名和升级验证
- [ ] 架构延展：如需支持 macOS，仅需补齐 macOS CoreBluetooth Sidecar 与顶部菜单栏歌词视图，`:shared` 零改动复用。

#### 实施顺序与验收

| 顺序 | 交付项 | 验收条件 |
| --- | --- | --- |
| 1 | 保留 Windows 1.2.0 安装包作为热键和界面优化的基线 | EXE 能读取正确的产品版本，内置 WinRT 蓝牙模块，桌面端测试通过。 |
| 2 | 逐字歌词和悬浮窗外观基础 | 本地 LRC、YRC、明文 QRC 都能匹配同一首歌。有逐字时间戳时随进度着色，普通 LRC 继续逐行显示。预设、字体、描边和行数在重启后保留。 |
| 3 | 开机自启与专辑封面小窗 | 用户可在安装版主动开启或关闭自启。封面小窗有可取得的封面时显示封面，没有封面时仍显示当前曲目信息。 |
| 4 | Windows 与 Android 发布构建 | 验证 Windows EXE、MSI 包的版本及内置蓝牙模块，生成 Android Release APK；正式签名与覆盖升级使用项目已有签名身份。 |

个人歌词网关属于可选扩展，需要先确定网关地址和部署方式。macOS 支持需要独立的蓝牙与窗口验收环境。
