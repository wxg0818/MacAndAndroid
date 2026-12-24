# MacAndAndroid

> **打破生态壁垒，让 Android 手机与 Apple Mac 像同生态设备一样自然互联。**

轻量级、纯本地局域网跨品牌协同工具（Monorepo 双端同仓）。无需注册账号、无需云端中转，所有通知、短信验证码、来电提醒、剪贴板与文件均在你的局域网（或 Tailscale 私有网络）内直连传输。

- **电脑端（`MacToAndroid`）**：位于 `macos/`，原生 Swift + SwiftUI + Network framework（macOS 13.0+）
- **手机端（`AndroidToMac`）**：位于 `android/`，原生 Kotlin + Jetpack Compose + Material 3（Android 8.0 / API 26+）

---

## 开发初衷

苹果生态的「连续互通（Continuity）」与各安卓厂商的自家跨屏协同都很顺手，但现实中大量开发者与用户使用的是 **「Android 手机 + Mac 电脑」** 组合：

- 手机放在桌面或充电时，收个短信验证码、看条重要通知、确认谁打来电话，都要频繁拿起手机解锁；
- 想把电脑上复制的链接或文本发给手机，或者把手机刚拍的照片/文件传到 Mac，往往还得靠微信「文件传输助手」来回中转；
- 市面上的跨端工具要么依赖云端服务器与账号体系、要么过于笨重或对国产系统（如 HyperOS / MIUI）的短信脱敏与通知监听兼容性欠佳。

**MacAndAndroid** 正是为了解决这一跨品牌割裂体验而生：用最轻量的双端原生实现，把 **通知实时同步、短信验证码直读、来电提醒与远程挂断、双向剪贴板、局域网极速文件互传** 这些高频刚需能力，安全、低延迟地装进你的 Mac 与 Android 手机之间。

---

## 核心能力全景

| 能力 | 方向 | 说明 |
| :--- | :---: | :--- |
| **局域网发现与配对** | 双端 | UDP 自动扫描附近 Mac，首次 6 位核对码配对 + 全通道 `authToken` 鉴权，亦支持手动输入 IP / Tailscale 直连 |
| **实时通知转发** | 手机 → 电脑 | 原生通知中心 + 应用内顶部浮动横幅双通道提醒，自动提取 4~8 位验证码一键复制，过滤系统噪声 |
| **短信正文直读** | 手机 → 电脑 | 绕过 Android 15 / HyperOS 短信通知脱敏，完整直传验证码与正文，内置防重去重 |
| **来电提醒与控制** | 双向 | Mac 实时弹出悬浮来电卡与系统来电横幅，支持一键**远程挂断 / 手机接听**与来电历史记录 |
| **双向剪贴板同步** | 双向 | Mac 复制自动同步手机（支持心跳兜底队列）；手机支持切回自动同步、控制中心磁贴、系统分享与一键推送 |
| **局域网文件直传** | 双向 | TCP 流式 64 KB 分块直传，支持 Mac 拖拽发送、手机 SAF 选文件，`.part` 原子落盘，支持自定义接收目录 |
| **心跳保活与状态监测** | 双端 | 实时同步手机电量、充电、蓝牙、网络类型、RTT 延迟、丢包率与通知监听绑定状态 |

```mermaid
flowchart LR
    subgraph Android["Android 手机 (AndroidToMac)"]
        A1["通知监听 / 短信直读 / 来电状态"]
        A2["心跳与设备状态 / 剪贴板推送"]
        A3["文件直传服务 :38901"]
        A4["反向指令服务 :38902"]
    end

    subgraph Mac["macOS 电脑 (MacToAndroid)"]
        M1["UDP 发现响应 :38899"]
        M2["消息与心跳监听 :38900"]
        M3["文件直传服务 :38901"]
        M4["反向指令客户端 PhoneCommandClient"]
    end

    Android -- "UDP 38899 广播发现" --> M1
    A1 & A2 -- "TCP 38900 (JSON v3 / Token)" --> M2
    A3 <-- "TCP 38901 双向流式直传" --> M3
    M4 -- "TCP 38902 (剪贴板 / 来电挂断)" --> A4
```

---

## 电脑端介绍（MacToAndroid · macOS）

> 详细图文使用说明请参阅 [macOS 电脑端文档](docs/MACOS_GUIDE.md)。

### 特点与核心功能

- **原生 SwiftUI 模块化界面 + 菜单栏常驻**：关闭主窗口后自动驻留顶部菜单栏（`MenuBarExtra`），所有监听与同步服务在后台持续运行，随时查看手机在线状态与电量。
- **8 大侧边栏功能页**：
  - **首页（Dashboard）**：连接概览、6 宫格快捷入口、近期动态与环形电量设备状态卡。
  - **电话（Phone）**：来电悬浮横幅、远程挂断 / 手机接听按钮与来电历史记录。
  - **短信（Messages）**：自动聚合短信通知，点击弹窗即可查看全文并一键复制验证码。
  - **通知（Notifications）**：实时同步手机通知，内置手机监听未绑定提醒与系统通知权限降级兜底。
  - **文件（Files）**：拖拽或选择文件直传手机，默认接收至 `~/Downloads/MacToAndroid`（支持在设置中自定义）。
  - **剪贴板（Clipboard）**：自动监听 Mac 剪贴板推送到手机（支持心跳捎带兜底），查看 50 条双向历史并一键复制。
  - **设备（Devices）**：6 位核对码首次配对确认、已信任设备管理与移除。
  - **设置与高级诊断（Settings & Diagnostics）**：通知权限检查、自定义接收目录、4 项本地端口监听状态、RTT/丢包率/心跳指标与实时运行日志。

### 电脑端 UI 界面预览

| 首页仪表盘 | 通知与来电横幅 | 文件互传与剪贴板 |
| :---: | :---: | :---: |
| ![macOS 首页仪表盘](docs/images/macos-dashboard.png) | ![macOS 通知与来电](docs/images/macos-notifications-call.png) | ![macOS 文件与剪贴板](docs/images/macos-files-clipboard.png) |

| 设备管理与配对 | 高级诊断与日志 | 顶部菜单栏常驻 |
| :---: | :---: | :---: |
| ![macOS 设备管理](docs/images/macos-devices.png) | ![macOS 高级诊断](docs/images/macos-diagnostics.png) | ![macOS 菜单栏](docs/images/macos-menubar.png) |

---

## 手机端介绍（AndroidToMac · Android）

> 详细图文使用说明与 HyperOS / MIUI 权限保活指引请参阅 [Android 手机端文档](docs/ANDROID_GUIDE.md)。

### 特点与核心功能

- **极简浅色 Material 3 视觉 + 雷达环绕扫描**：打开即自动扫描局域网内 Mac，中心流体光球配合 4 象限悬浮 Mac 节点，点击即可发起 4 步可视化配对；上次连接的 Mac 自动置顶支持一键重连。
- **3 大底部导航页**：
  - **首页**：雷达扫描/已连接状态主卡、**2×2 跨设备协同能力总览网格**（通知同步 / 短信直读 / 来电管理 / 剪贴板一键发送）、折叠式手动输入 IP / Tailscale 直连入口。
  - **互传**：一键调用系统文件选择器（SAF）向 Mac 发送文件、发送当前剪贴板快捷卡片、实时传输进度与本地打开（默认接收至 `Download/AndroidToMac/`）。
  - **设置**：通知使用权授权与 **HyperOS / MIUI 覆盖安装未绑定自动重绑自愈**、短信正文直读开关、来电挂断授权、后台保活指引，以及 Debug 模式下的本地运行日志查看与一键发送给 Mac 排查。
- **突破 Android 10+ 限制的 4 种剪贴板同步入口**：
  1. 打开或切回 App 时自动静默去重同步；
  2. 系统下拉控制中心快捷磁贴 **「发剪贴板到 Mac」**；
  3. 任意 App 选中文本通过系统分享菜单 **「发送到 Mac 剪贴板」**；
  4. App 首页 / 互传页 / 设置页一键点击同步。

### 手机端 UI 界面预览

| 首页（已连接与 2×2 能力网格） | 互传（文件与剪贴板） | 设置与权限自愈 |
| :---: | :---: | :---: |
| ![Android 首页](docs/images/android-home.png) | ![Android 互传](docs/images/android-transfer.png) | ![Android 设置](docs/images/android-settings.png) |

---

## 端口与协议概览（Protocol v3）

| 通道 | 协议 / 端口 | 方向 | 说明 |
| :--- | :---: | :---: | :--- |
| 设备发现 | UDP `38899` | Android → Mac | 局域网广播发现（`XIAOMI_CONTINUITY_DISCOVER` / `XIAOMI_CONTINUITY_HERE:`） |
| 消息与心跳 | TCP `38900` | Android → Mac | JSON 按行协议 v3：握手配对、Token 鉴权、心跳与设备状态、通知/短信、来电事件、手机推剪贴板 |
| 文件互传 | TCP `38901` | 双端互传 | 64 KB 流式分块直传 + `.part` 临时文件原子落盘 |
| 反向指令 | TCP `38902` | Mac → Android | Mac 主动下发剪贴板同步（`clipboard_sync`）与来电挂断/接听（`call_action`） |

---

## 快速构建与运行

### 环境要求

- **macOS 端**：macOS 13+，Swift 5.9+（Xcode 或 Command Line Tools）
- **Android 端**：JDK 17（Gradle 8.10 / AGP 8.5.2 不支持 JDK 25+），Android SDK（含 API 35 与 build-tools）

### 一键编译双端安装包（推荐）

```bash
# 编译 Debug 版 APK + Release 版 macOS DMG，产物输出至 release/
./scripts/build-all.sh

# 编译正式签名 Release 版 APK（需先配置 android/keystore.properties）+ macOS DMG
./scripts/build-all.sh --release
```

### 单独开发与调试

**macOS 端**：

```bash
# 开发期秒级组装并启动原生 MacToAndroid.app（带 Bundle ID 与图标，支持系统通知中心）
./macos/scripts/run-macos-app.sh
```

**Android 端**：

```bash
cd android
JAVA_HOME="$(/usr/libexec/java_home -v 17)" \
ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}" \
./gradlew assembleDebug
```

安装至已连接的 Android 设备：

```bash
"$HOME/Library/Android/sdk/platform-tools/adb" install -r android/app/build/outputs/apk/debug/app-debug.apk
```

### 版本号统一管理

修改根目录 [`VERSION`](VERSION) 中的 `VERSION` 与 `BUILD_NUMBER` 后重新执行 `./scripts/build-all.sh`，即可同步更新双端应用版本号及安装包文件名。

---

## 文档索引

- [更新日志（Changelog）](CHANGELOG.md)
- [macOS 电脑端使用与界面说明](docs/MACOS_GUIDE.md)
- [Android 手机端使用与权限指南](docs/ANDROID_GUIDE.md)
- [UI 截图清单与放图说明](docs/images/README.md)
- [协议扩展与功能规划](docs/PROTOCOL_AND_FEATURE_ROADMAP.md)
- [架构设计与早期调研文档](docs/ARCHITECTURE.md)
