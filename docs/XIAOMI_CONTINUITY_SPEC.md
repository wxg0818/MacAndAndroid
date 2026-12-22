# Xiaomi Continuity

## 小米 Android 手机与 macOS 跨设备协同系统

### 完整技术架构与开发实施文档

文档版本：V1.0
项目代号：Xiaomi Continuity
工作目录（本会话范围）：`/Users/wangxg/JavaCode/AndroidToMac`
目标平台：

- Android：Xiaomi 14 / HyperOS 3 / Android 15
- macOS：Apple Silicon Mac
- 后续兼容其他 Android 设备和 macOS 版本

核心技术路线：

- Android：Kotlin + Jetpack Compose
- macOS：SwiftUI（现有 PhoneBridge 为 Tauri + Rust，见第四章说明与取舍）
- 跨平台核心：Rust
- 通信方式：USB + Wi-Fi + Tailscale
- 通信模型：双端对等通信 + 功能角色服务
- PhoneBridge：作为电话控制及音频相关能力的候选基础项目，已完成初步源码审查（见第四章），许可证为 MIT / Apache-2.0 双授权，可直接复用和修改。

本文档所有关于 PhoneBridge、Tether、Kitbridge 的描述均基于对
`/Users/wangxg/JavaCode/AndroidToMac` 目录下实际代码仓库的检查结果，不包含未验证的推测内容。电话控制和双向通话音频相关结论以第四章的实际审查结果为准，第十七章之后的开发计划据此调整。

---

# 一、项目目标

## 1.1 项目定位

开发一套类似 Apple Continuity 的跨设备协同软件，使 Android 手机和 macOS 电脑能够形成统一的设备生态。

用户在 Mac 上即可完成原本需要在手机上操作的部分任务，包括：

1. 手机来电同步。
2. Mac 接听、拒绝、挂断电话。
3. 手机通话音频通过 Mac 麦克风和扬声器进行双向传输。
4. 手机短信读取和发送。
5. Android 通知同步至 macOS。
6. 双向剪贴板同步。
7. 手机与 Mac 双向文件传输。
8. 手机电量和连接状态同步。
9. 手机远程响铃。
10. USB、Wi-Fi、Tailscale 多种连接方式。
11. 自动发现、自动配对、断线重连。
12. macOS 菜单栏常驻和原生交互。

最终目标是构建一个完整的 Android + macOS 跨设备协同生态，而不是简单的文件传输工具或手机投屏软件。

## 1.2 核心设计原则

- 优先利用成熟开源项目，不重复造轮子。
- 优先复用 PhoneBridge 中经过验证的电话控制和通话音频能力。
- 通知、短信、剪贴板、文件传输等生态功能参考 Tether（KDE Connect 协议的 macOS 客户端）和 Kitbridge（独立 Android+macOS 双端实现）的现有设计，而非从零摸索。
- Android 系统功能使用 Kotlin 原生 API 实现。
- macOS 使用原生技术保证体验（具体是 SwiftUI 新写还是在 PhoneBridge 的 Tauri/Rust 基础上扩展，取决于第四章分析结论，见 4.6）。
- Rust 负责跨平台公共核心、通信协议、传输和加密。
- USB、Wi-Fi、Tailscale 使用统一传输抽象。
- 功能模块独立，允许单独开发、测试和替换。
- 所有系统权限必须明确告知用户。
- 不允许将尚未验证的系统能力描述为已经实现。
- 先静态分析，后兼容性验证，再进入实际开发。

---

# 二、总体系统架构

## 2.1 双端软件架构

系统需要在手机和 Mac 上分别运行一个软件。

Android 端：

Xiaomi Continuity Companion

macOS 端：

Xiaomi Continuity Desktop

两端通过统一通信协议连接。

这不是传统意义上固定的客户端和服务端架构，而是双端对等通信架构。

两端均可以主动发起请求、接收消息和维护连接，但不同系统能力由对应设备负责执行。

例如：

- 电话状态由 Android 端获取。
- 电话操作由 Android 端执行。
- 来电弹窗由 macOS 端展示。
- Mac 音频由 macOS 端采集和播放。
- 音频数据通过双方通信模块传输。
- 文件可以由任意一端发起传输。

**重要例外（基于 PhoneBridge 实测架构，见第四章）：** 电话控制和通话音频这两项功能，PhoneBridge 采用的并不是"手机安装常驻 App + 双端协议"模式，而是：

- 电话控制：Mac 通过蓝牙免提（HFP）协议直接连接手机，无需在手机上安装任何软件。
- 通话音频：Mac 通过 adb 临时下发一个 helper 程序到手机并以 adb 的权限运行，不是常驻应用。

这意味着 Xiaomi Continuity 中"电话"这一能力子域，很可能需要与"通知 / 短信 / 剪贴板 / 文件"等能力子域采用不同的技术路线和设备侧前提条件。两者是否能统一到同一个 Android Companion App 架构下，需要在阶段 0（第十七章）中结合实际源码给出结论，不在本文档中预先断言。

## 2.2 整体架构图

```
                  Xiaomi Continuity
                         |
              Unified Communication
                         |
             Device / Session Manager
                         |
        +----------------+----------------+
        |                                 |
 Android Companion                  macOS Desktop
        |                                 |
 +------+-------+                  +------+-------+
 | Phone        |                  | Call UI       |
 | Notification |                  | Menu Bar      |
 | SMS          |                  | Audio         |
 | Clipboard    |                  | Notification  |
 | File         |                  | SMS UI        |
 | Battery      |                  | Clipboard     |
 +------+-------+                  +------+-------+
        |                                 |
        +---------------+-----------------+
                        |
                  Rust Core
                        |
       +----------------+----------------+
       |                |                |
    Protocol          Crypto          Device
       |                |                |
       +----------------+----------------+
                        |
                  Transport Manager
                        |
           +------------+------------+
           |            |            |
          USB         Wi-Fi       Tailscale
           |            |            |
           +------------+------------+
                        |
                 PhoneBridge
          (候选电话能力集成模块，蓝牙 HFP + adb，
           手机侧目前无需安装常驻 App)
```

## 2.3 建议项目目录

```
AndroidToMac/                        # 本会话工作范围
│
├── PhoneBridge/                     # 已存在：候选电话能力基础项目（勿改名/勿重排）
│   ├── app/                         # Tauri + Rust 的 macOS 应用
│   ├── crates/
│   │   ├── hfp/                     # 蓝牙免提协议实现
│   │   ├── callaudio/               # 基于 adb 的通话音频/控制
│   │   └── phonebook/               # 蓝牙 PBAP 通讯录
│   ├── android/helper/              # 临时下发到手机的 helper（非常驻 App）
│   └── docs/
│
├── references/                      # 已存在：生态功能参考项目（只读，不并入主仓库）
│   ├── Tether/                      # KDE Connect 的 macOS 原生客户端
│   ├── kdeconnect-android/          # KDE Connect 协议的 Android 实现
│   └── kitbridge/                   # 独立 Android+macOS 双端实现（通知/短信/剪贴板/文件）
│
├── xiaomi-continuity/               # 新建：本项目实际代码（名称可调整）
│   ├── android-companion/
│   │   ├── app/
│   │   ├── core/
│   │   ├── services/
│   │   ├── notification/
│   │   ├── sms/
│   │   ├── clipboard/
│   │   ├── file/
│   │   ├── battery/
│   │   └── transport/
│   │
│   ├── macos-desktop/
│   │   ├── App/
│   │   ├── MenuBar/
│   │   ├── Notification/
│   │   ├── SMS/
│   │   ├── Clipboard/
│   │   ├── FileTransfer/
│   │   ├── DeviceManager/
│   │   └── Settings/
│   │   # 电话/音频界面与逻辑：按 4.6 的集成方案决定是放在此处新写，
│   │   # 还是直接扩展 PhoneBridge/app 下现有的 calls.rs / audio.rs
│   │
│   ├── rust-core/
│   │   ├── protocol/
│   │   ├── transport/
│   │   ├── crypto/
│   │   ├── discovery/
│   │   ├── device/
│   │   ├── session/
│   │   └── logging/
│   │   # 注意：PhoneBridge/crates/{hfp,callaudio,phonebook} 已经是成熟的 Rust crate，
│   │   # 优先作为依赖引入，而不是在这里重写同类功能
│   │
│   ├── proto/
│   │   ├── common.proto
│   │   ├── device.proto
│   │   ├── notification.proto
│   │   ├── sms.proto
│   │   ├── clipboard.proto
│   │   └── file.proto
│   │
│   └── tests/
│       ├── integration/
│       ├── transport/
│       ├── security/
│       └── compatibility/
│
└── docs/                            # 本文档及后续分析报告存放位置
    ├── XIAOMI_CONTINUITY_SPEC.md    # 本文档
    ├── PHONEBRIDGE_ANALYSIS.md      # 阶段 0 交付物
    ├── ARCHITECTURE.md
    ├── DEVELOPMENT.md
    ├── PROTOCOL.md
    ├── TRANSPORT.md
    ├── SECURITY.md
    ├── ANDROID_COMPATIBILITY.md
    ├── MACOS_COMPATIBILITY.md
    └── TEST_PLAN.md
```

目录可以根据 PhoneBridge 和 references 下项目的实际结构调整，**不要求为了符合此目录而重写或移动 PhoneBridge / references 下的现有代码**。

---

# 三、技术选型

## 3.1 Android 端

主要技术：

| 模块 | 技术 |
| --- | --- |
| 开发语言 | Kotlin |
| UI | Jetpack Compose |
| 系统能力 | Android SDK |
| 后台运行 | Foreground Service |
| 通知读取 | NotificationListenerService |
| 电话能力 | 见第四章：以 PhoneBridge 的蓝牙 HFP + adb 方案为基准，不默认采用 Telecom/Telephony 常驻权限方案 |
| 短信 | SMS Provider / SMS API，或参考 kdeconnect-android / kitbridge 的现有实现 |
| 文件 | Storage Access Framework |
| 剪贴板 | ClipboardManager |
| 网络 | Kotlin / Rust Core |
| 本地存储 | Room / DataStore |
| Rust 集成 | JNI / UniFFI / FFI |

Android 端负责调用手机系统 API，不应将 Android 系统功能全部放到 Rust 中实现。

Rust 主要负责通信协议、加密、设备会话和公共逻辑。

**提醒：** PhoneBridge 当前版本的电话控制完全不依赖 Android 端安装任何 App（见第四章），所以"电话模块"和"通知/短信/剪贴板/文件模块"在 Android 端是否共用同一个 Companion App 进程、是否共用同一套权限模型，需要在阶段 0 分析后确定，本文档不预先假设。

## 3.2 macOS 端

主要技术：

| 模块 | 技术 |
| --- | --- |
| 开发语言 | Swift（生态功能新模块）；PhoneBridge 现有部分为 Rust + Tauri |
| UI | SwiftUI（新模块）；PhoneBridge 现有 UI 基于 Tauri（Web 技术栈） |
| 菜单栏 | MenuBarExtra（新模块）；PhoneBridge 已有独立菜单栏实现（`app/src/tray.rs`） |
| 音频 | CoreAudio / AudioUnit；PhoneBridge 已用 `cpal` 实现 Rust 侧音频采集播放 |
| 通知 | UserNotifications |
| 文件 | FileManager |
| 系统集成 | macOS 原生 API |
| 跨平台核心 | Rust |
| Rust 集成 | UniFFI / C ABI |

**与草案设计的差异（需要明确纳入规范）：** 原设计假设 macOS 端全部用 SwiftUI 从零开发。但 PhoneBridge 的 macOS 端实际是 **Tauri（Rust 后端 + Web 前端 UI）**，而非 SwiftUI/Swift 原生应用。这不是"不够原生"，PhoneBridge 用 `objc2` 直接调用 macOS 原生 API（蓝牙、音频、菜单栏），只是 UI 层走 Tauri 的 WebView 渲染而非 SwiftUI 视图树。

集成方式的两个选项，将在第四章分析结论（4.6）中确定：

1. **方案 A（扩展 PhoneBridge）**：在 PhoneBridge 现有 Tauri 应用基础上，新增通知/短信/剪贴板/文件等 UI 面板和 Rust 模块，整体保持 Tauri 技术栈，放弃"macOS 端用 SwiftUI"这一原始设定。
2. **方案 B（新建 SwiftUI 应用 + 复用 Rust crate）**：新建独立的 SwiftUI macOS 应用作为 Xiaomi Continuity Desktop，通过 UniFFI/C ABI 把 PhoneBridge 的 `hfp`、`callaudio`、`phonebook` 等 Rust crate 作为库嵌入，电话相关 UI 用 SwiftUI 重新实现，调用底层 Rust crate 提供的能力。

不要将整个 Mac 应用开发成 Electron 网页壳（PhoneBridge 用 Tauri 而非 Electron，符合这一原则：Tauri 的系统集成通过原生代码完成，不等同于 Electron）。

核心界面应支持：

- 菜单栏常驻。
- 原生通知弹窗。
- 来电悬浮窗口。
- 设备连接状态。
- 文件拖放。
- 传输进度。
- 音频设备选择。
- 统一设置界面。

## 3.3 Rust Core

Rust 负责双方共享的基础能力：

1. 通信协议。
2. 消息编解码。
3. 设备身份。
4. 加密和认证。
5. 连接管理。
6. 传输调度。
7. 会话管理。
8. 心跳和重连。
9. 文件分块和校验。
10. 音频数据传输基础设施（PhoneBridge 的 `callaudio` crate 已有一套面向通话场景的实现，含 `protocol.rs` / `resample.rs` / `playout.rs` / `session.rs` 等模块，优先复用而非重写）。

建议优先采用成熟的 Rust 网络、加密和序列化库。

不要自行设计密码学算法。

---

# 四、PhoneBridge 项目集成

## 4.1 候选项目

GitHub：

[https://github.com/AbinMadathil07/PhoneBridge](https://github.com/AbinMadathil07/PhoneBridge)

本地已克隆路径：`/Users/wangxg/JavaCode/AndroidToMac/PhoneBridge`

PhoneBridge 是本项目需要重点分析的候选基础项目。以下 4.2–4.5 节内容基于对该本地仓库 `README.md`、`LICENSE-MIT`、目录结构的直接检查，**不是基于项目名称或此前讨论的推测**。仓库内部具体源码实现细节（例如 `hfp/src/*.rs`、`callaudio/src/*.rs` 各文件的具体函数和协议状态机）尚未逐行审查，这部分工作列入阶段 0 任务（第十七章），在此明确标注为"待验证"。

## 4.2 已确认的仓库结构事实

**顶层目录：**

```
PhoneBridge/
├── Cargo.toml / Cargo.lock          # Rust workspace
├── LICENSE-APACHE, LICENSE-MIT      # 双授权
├── README.md, SECURITY.md, SUPPORT.md
├── package.json / package-lock.json # Tauri 前端依赖
├── android/helper/                  # 临时下发到手机的 helper（含预编译 phonebridge-helper.jar）
├── app/                             # Tauri 应用（macOS 侧主程序）
├── crates/
│   ├── hfp/                         # 蓝牙 Hands-Free Profile 实现
│   ├── callaudio/                   # adb 通话音频与控制
│   └── phonebook/                   # 蓝牙 PBAP 通讯录
├── scripts/
├── ui/                              # Tauri 前端（Web UI）
└── docs/
```

**`app/src/` 下的 Rust 源文件：** `audio.rs`、`calls.rs`、`commands.rs`、`contacts.rs`、`main.rs`、`main_thread.rs`、`phone_contacts.rs`、`remote.rs`、`service.rs`、`state.rs`、`store.rs`、`tray.rs`、`window.rs`。

**`crates/callaudio/src/` 下的源文件：** `adb.rs`、`helper.rs`、`lib.rs`、`network.rs`、`phone.rs`、`playout.rs`、`protocol.rs`、`resample.rs`、`ringer.rs`、`session.rs`、`sound.rs`。

**`crates/hfp/src/` 下的源文件：** `at.rs`、`controller.rs`、`delegate.rs`、`device.rs`、`event.rs`、`lib.rs`、`number.rs`。

**`android/helper/` 下：** 含一个预编译的 `phonebridge-helper.jar`，以及 `src/`、`stubs/`、`test/` 目录（具体 Java/Kotlin 源文件尚未逐一列出，列入阶段 0 任务）。

## 4.3 已确认的功能与架构事实（摘自 README）

1. **电话控制走蓝牙免提协议（HFP）**，手机侧**无需安装任何 App**；Mac 把自己伪装成车载蓝牙免提设备。支持拨号、重拨、接听、拒接、挂断、发送按键音、保持通话、多方来电、来电显示、信号/电量、通话记录。
2. **macOS 不支持通过蓝牙承载通话音频这一角色**（尝试建立蓝牙语音链路会返回 `kIOReturnUnsupported`），因此音频走另一条路径。
3. **通话音频走 adb（USB 调试）通道**：有通话发生时，PhoneBridge 把一个小的 helper 程序临时推送到手机上，以 adb 所拥有的权限运行它（与 scrcpy 启动其 server 的方式相同）。该 helper 利用 **Android 13+ 的 call redirection 音频路径**，捕获通话对方的语音并把 Mac 麦克风的音频注入通话。
4. **该音频路径存在已知副作用**：Mac 的音频会和手机自身麦克风采集的声音一起进入通话；由于 Android 的静音机制不能把手机麦克风从通话链路中摘除（Telecom 层面会把静音传导到调制解调器，连 Mac 的音频一起静音），所以 helper 在高通（Qualcomm）平台上另外通过音频驱动单独做"上行静音"，且仅在 Mac 音频正在传入时生效。非高通平台无法做到这一点。
5. **蓝牙未连接时，同一个 adb helper 可以独立充当电话状态上报和控制通道**（模拟 HFP 的语义），但此时按键音、保持、切换通话等功能不可用，需要用手机屏幕操作。
6. **通讯录经蓝牙 PBAP 读取**（只读）；新增联系人走 adb，通过自动打开手机原生"新建联系人"界面并预填信息，由用户在手机上确认保存。
7. **已知限制（README 原文"Known limits"明确列出）**：
   - 通话音频必须依赖 USB 调试（macOS 不支持蓝牙承载这一角色）。
   - 目前只在一款手机（iQOO 15，骁龙，Android 16）上测试过；不是所有手机的音频系统都支持 call redirection，部分手机可能只有控制能力、或只有单向音频。
   - 暂无回声消除，Mac 自带扬声器使用时对方可能听到回声，建议用耳机。
   - 音频链路采样率为 16kHz（接近普通电话音质）。
   - 无线 adb（Wi-Fi 调试）在手机每次重启后会失效，需要重新用 USB 线执行一次"设置无线连接"。
   - 蓝牙未连接时无法使用按键音、保持、切换通话等功能。
8. **路线图（README 原文"Roadmap"，代表尚未实现的功能）明确包含：**
   - 通过蓝牙 PBAP 读取通话记录。
   - 通过蓝牙 MAP 读写短信。
   - 回声消除。
   - **一个用于通知、剪贴板和文件的 Android 伴侣应用（Android companion app）——这在当前版本中不存在。**
9. **许可证**：MIT 与 Apache License 2.0 双授权（任选其一），贡献者提交的代码默认同样采用双授权。对二次开发没有 Copyleft 约束，可以直接复用、修改、闭源分发，只需保留版权声明（MIT 条款要求）。

## 4.4 对原始需求的关键修正

基于以上事实，原讨论中的以下假设需要修正：

- **"Android 端用 Telephony/Telecom API 实现电话控制"是不准确的默认路线。** PhoneBridge 证明了一条不需要在手机上装应用、通过蓝牙 HFP + adb 即可实现电话控制和通话音频的路径，这条路径本身就规避了"第三方 APK 能否拿到完整电话权限"这个不确定性最大的问题。阶段 0 应该评估：沿用 PhoneBridge 的蓝牙 HFP + adb 方案（风险更低，但依赖 USB 调试和蓝牙配对），还是改为 Android Companion App + Telecom API 方案（需要重新验证系统权限边界，风险未知）。不应在未验证前默认后者可行。
- **"手机需要安装 Xiaomi Continuity Companion 才能用电话功能"不成立（针对 PhoneBridge 现有方案）。** 电话控制和通话音频在 PhoneBridge 当前实现中完全不需要安装常驻 App。只有通知、短信、剪贴板、文件这些生态功能才需要 Android 端的常驻 Companion App（这也正是 PhoneBridge 自己路线图里还未做的部分）。
- **"macOS 端用 SwiftUI"与 PhoneBridge 现状不符**，需要在 4.6 中二选一决策，而不是假设重写。
- **双向通话音频"是否能实现"已经被 PhoneBridge 实测验证为"在特定设备上可行，但有限制"**，不再是完全未知状态，但也不能理解为"对任意小米手机、任意 HyperOS 版本都确定可行"——PhoneBridge 目前只验证过一款骁龙 Android 16 设备（iQOO 15），并未验证小米 14 / HyperOS 3 / Android 15。小米定制系统（HyperOS）对后台权限、USB 调试、音频驱动层的改动可能影响这条路径，**必须在小米 14 真机上重新验证，不能照搬 iQOO 15 的验证结果**。

## 4.5 参考项目补充（Tether、kdeconnect-android、kitbridge）

本地 `references/` 目录下已有三个参考项目，可用于弥补 PhoneBridge 在通知/短信/剪贴板/文件传输方向的空白：

| 项目 | 定位 | 许可证 | 与本项目的关系 |
| --- | --- | --- | --- |
| Tether | KDE Connect 协议的原生 macOS 客户端，支持通知、短信、通话提示、文件、剪贴板，体积小于 3MB | GPL-2.0 | GPL-2.0 是 Copyleft 许可证：若直接复用或衍生其代码，对应部分需要以兼容方式开源；可以参考其架构和协议设计思路，但直接拷贝代码到采用其他许可证发布的产品中需要法务评估 |
| kdeconnect-android | KDE Connect 协议的 Android 官方实现，需要在手机安装 App | 见其仓库（通常为 GPL 系列，需核实） | 作为"Android 端常驻 Companion App 实现通知/短信/剪贴板"的现成参考范例 |
| kitbridge | 独立实现的 Android + macOS 双端协同应用：通知、短信、通话（提示类）、剪贴板，E2E 加密（X25519 + AES-256-GCM），不依赖 KDE Connect 协议 | MIT | 许可证宽松，且同时覆盖 Android 和 macOS 双端、E2E 加密方案，是最贴近本项目"生态功能"部分目标形态的参考实现 |

这三个项目目前**均未经过逐行源码审查**，上表内容基于其仓库 README 的描述，具体可复用程度、协议细节、Android 端权限方案需要在阶段 0 任务中进一步核实，不能直接假设其实现可以无缝搬入本项目。

## 4.6 待阶段 0 解决的关键决策点

1. **macOS 端技术栈**：扩展 PhoneBridge 现有 Tauri 应用（方案 A），还是新建 SwiftUI 应用并通过 FFI 复用 PhoneBridge 的 Rust crate（方案 B）。两种方案的工作量、原生体验差异、长期可维护性需要对比评估后给出建议，而非由本文档直接拍板。
2. **Android 端电话能力的技术路线**：沿用 PhoneBridge 的"蓝牙 HFP + adb 临时 helper，无需安装 App"方案，还是改为"常驻 Companion App + Telecom/Telephony API"方案。两者对用户使用门槛（是否需要长期打开 USB 调试）、系统权限风险、与通知/短信等常驻功能的架构统一程度有不同影响。
3. **Android Companion App 与电话能力的整合方式**：即使电话控制本身不需要装 App，是否仍让 Companion App 承担"引导用户开启 USB 调试""显示电话连接状态"等辅助角色，需要明确。
4. **三个参考项目的代码复用边界**，尤其是 Tether（GPL-2.0）和 kdeconnect-android 的许可证对本项目最终发布许可证的约束。

## 4.7 必须输出的分析报告

`docs/PHONEBRIDGE_ANALYSIS.md`

在阶段 0 执行时，该报告需要在本文档已确认事实（4.2–4.5）的基础上进一步补充：

- `crates/hfp`、`crates/callaudio`、`crates/phonebook`、`android/helper` 四个模块的逐文件代码审查结果（而非仅目录列表）。
- `android/helper/src` 下 helper 程序的具体实现方式（当前只知道存在预编译 jar 和 `src`/`stubs`/`test` 目录，源码内容未读）。
- 编译方式和运行方式的实测记录（`cargo build`、`npm`/`pnpm` 构建前端等实际执行结果）。
- 三个参考项目（Tether / kdeconnect-android / kitbridge）中与通知、短信、剪贴板、文件传输相关模块的逐文件审查。
- 第 4.6 节四个决策点的结论和依据。
- 兼容性风险、可复用模块、需要修改的模块、集成建议。

不得虚构仓库中不存在的文件、命令、API 或模块；凡本文档未标注为"已确认"的内容，在阶段 0 报告中都必须重新核实后才能写入结论。

---

# 五、通信架构

## 5.1 USB + Wi-Fi + Tailscale 混合模式

系统必须支持三种连接方式。PhoneBridge 已经为"通话音频/控制"这一条路径实现了 USB（adb over USB）、Wi-Fi（adb over Wi-Fi / 手机热点）、Tailscale（adb over Tailscale）三种连接方式的自动选择（README 中的"Choosing a connection"表格），这部分设计可以直接作为 Rust Core 统一传输抽象的参考蓝本，而不必重新设计。

### USB

用于手机与 Mac 近距离有线连接。

要求：

- 支持设备连接检测。
- 支持 USB 连接状态检测。
- 支持连接中断检测。
- 支持数据传输。
- 支持连接恢复。

开发初期可以利用 ADB 验证 USB 通信链路（PhoneBridge 的电话音频功能本身就是常态化依赖 adb，而不仅是"验证阶段使用"），但面向通知/短信/文件等生态功能的正式业务通信，仍建议使用独立的协议层，不强制复用 adb 通道，以避免生态功能与 USB 调试权限绑定过紧。

必须明确 USB 实际传输方式及 macOS 对 Android USB 网络或调试通道的依赖。

### Wi-Fi

用于手机和 Mac 处于同一局域网的情况。

要求：

- 自动发现设备。
- 建立安全连接。
- 支持自动重连。
- 支持局域网 IP 变化。
- 支持 Wi-Fi 信号变化。
- 支持连接质量检测。

PhoneBridge 已知问题可直接复用为风险清单：部分路由器的 AP/客户端隔离会导致 Wi-Fi 直连失败，需要热点或 Tailscale 兜底；无线 adb 在手机重启后失效，需要重新用 USB 线激活。

### Tailscale

用于异地连接。

要求：

- 支持通过 Tailscale 网络访问对端。
- 不依赖同一局域网。
- 支持远程设备发现或已配对设备寻址。
- 支持网络中断恢复。
- 支持异地文件传输和消息同步。

Tailscale 应被视为底层 IP 网络，不应自行重复实现 VPN。

Android 设备需要具备可用的 Tailscale 网络环境。不能假设普通 APK 可以直接控制或自动配置 Tailscale。

## 5.2 统一传输抽象

Rust Core 中建立统一接口：

```rust
pub trait Transport {
    async fn connect(&self) -> Result<(), TransportError>;

    async fn disconnect(&self) -> Result<(), TransportError>;

    async fn send(
        &self,
        data: &[u8]
    ) -> Result<(), TransportError>;

    async fn receive(
        &self
    ) -> Result<Vec<u8>, TransportError>;

    async fn health_check(
        &self
    ) -> Result<TransportStatus, TransportError>;
}
```

具体实现：

```
Transport
    |
    +-- UsbTransport
    |
    +-- WifiTransport
    |
    +-- TailscaleTransport
```

上层业务模块不应直接依赖某一种传输方式。

阶段 0 任务中应核实：`crates/callaudio/src/network.rs` 和 `adb.rs` 是否已经实现了与上述 trait 语义相近的抽象，如果已经实现，优先适配而不是并行开发一套新的。

## 5.3 自动切换策略

优先级建议（与 PhoneBridge 实测的默认策略一致）：

1. USB：有线连接稳定时优先。
2. Wi-Fi / 手机热点：局域网或热点可用时优先。
3. Tailscale：异地或局域网不可用时使用，可直连也可中继，中继时延迟更高。

最终优先级应根据延迟、丢包、带宽和稳定性测试调整。

切换时必须考虑：

- 当前会话状态。
- 消息是否已发送。
- 是否已经收到 ACK。
- 是否存在正在传输的文件。
- 是否正在进行通话。
- 是否需要重建音频会话。

禁止因为链路切换导致短信重复发送、重复执行挂断或重复执行其他非幂等操作。

建议实现：

- Message ID。
- Request ID。
- ACK。
- 幂等处理。
- 请求超时。
- 重试机制。
- 消息去重。
- 会话恢复。

通话音频切换不能直接假设无缝完成，应在切换后重新建立音频会话并进行实际验证。PhoneBridge 的 README 已承认"If the link drops... it reconnects"，但重连后的音频连续性（是否有明显中断感）需要在小米 14 上实测，不能假设和 iQOO 15 上的表现一致。

---

# 六、通信协议设计

## 6.1 协议技术

建议：

- Protobuf：消息结构。
- Rust：协议实现。
- TLS 1.3 或成熟 Noise 实现：安全通信。
- X25519：密钥协商（kitbridge 的加密方案已采用 X25519 + AES-256-GCM，可作为生态功能通道加密方案的直接参考）。
- 审计过的 AEAD：消息加密和完整性保护。

禁止自行实现加密算法。

## 6.2 基础消息结构

```protobuf
syntax = "proto3";

package continuity;

message Message {
    string message_id = 1;
    string request_id = 2;

    string device_id = 3;

    uint64 timestamp = 4;

    MessageType type = 5;

    bytes payload = 6;
}

enum MessageType {
    UNKNOWN = 0;

    HEARTBEAT = 1;
    DEVICE_INFO = 2;

    PHONE_STATUS = 10;
    PHONE_ACTION = 11;

    NOTIFICATION = 20;
    NOTIFICATION_ACTION = 21;

    SMS_LIST = 30;
    SMS_SEND = 31;

    CLIPBOARD_UPDATE = 40;

    FILE_REQUEST = 50;
    FILE_CHUNK = 51;
    FILE_ACK = 52;

    AUDIO_DATA = 60;

    ACK = 90;
    ERROR = 91;
}
```

以上为协议初始示例，正式开发需要补充版本号、权限上下文、会话 ID、消息过期策略和错误码。

**注意：** `PHONE_STATUS` / `PHONE_ACTION` / `AUDIO_DATA` 这几类消息是否需要走这套新协议，还是继续沿用 PhoneBridge `crates/callaudio/src/protocol.rs` 中已有的协议实现，取决于第四章 4.6 的集成方案决策。如果采用方案 A（扩展 PhoneBridge），电话相关消息应直接复用其现有协议，不要在新协议里重复定义一遍。

## 6.3 协议能力

至少实现：

- 设备发现。
- 设备配对。
- 身份认证。
- 安全通信。
- 心跳检测。
- 连接状态同步。
- 消息确认。
- 超时处理。
- 自动重连。
- 版本兼容。
- 设备撤销。
- 多设备管理。

---

# 七、设备发现与安全配对

## 7.1 首次配对

建议使用二维码配对。

流程：

1. Mac 打开配对界面。
2. Mac 生成一次性配对信息。
3. Android 扫描二维码。
4. 双端进行身份认证。
5. 建立安全通信。
6. 保存对端设备身份。
7. 完成配对。

二维码中不应直接放置长期明文密钥。

**说明：** 此配对流程适用于通知/短信/剪贴板/文件等需要 Android Companion App 的生态功能。电话控制/音频功能若沿用 PhoneBridge 现有的蓝牙 HFP + adb 方案，配对方式是系统级蓝牙配对加 adb USB 调试授权，与此处的二维码配对是两套独立的信任建立机制，需要在用户体验上做清晰衔接（例如引导用户依次完成两步），而不是假设可以合并成一步。

## 7.2 设备身份

每台设备应拥有独立身份。

要求：

- 唯一 Device ID。
- 独立身份密钥。
- 密钥安全保存。
- 配对记录持久化。
- 支持撤销配对。
- 支持设备重新授权。

## 7.3 安全要求

必须实现：

- 加密通信。
- 消息完整性验证。
- 防重放。
- 配对授权。
- 权限最小化。
- 设备撤销。
- 敏感日志脱敏。

Android 端使用 Android Keystore。

macOS 端使用 Keychain。

---

# 八、电话功能

这是整个项目中技术难度最高的模块，应单独作为 P0 核心项目，且已有 PhoneBridge 的实测经验可以参考（但不能照搬到小米 14 / HyperOS 3 上，必须重新验证）。

## 8.1 功能目标

当手机收到运营商来电时：

Mac 弹出原生来电窗口。

显示：

- 联系人姓名。
- 电话号码。
- 来电状态。
- 接听按钮。
- 拒绝按钮。

通话期间：

- Mac 可以挂断。
- Mac 显示通话时长。
- Mac 显示音频连接状态。
- Mac 使用指定麦克风。
- Mac 使用指定扬声器。
- 手机和 Mac 之间传输双向通话音频。

以上功能目标与 PhoneBridge README 描述的现有能力基本一致，意味着目标本身具备可行性先例，但"先例"是在 iQOO 15（骁龙，Android 16）上验证的，**不等于在小米 14（HyperOS 3，Android 15）上自动成立**。

## 8.2 电话控制流程

PhoneBridge 实测路径（替代原设想的 Telephony/Telecom 路径）：

```
Android Phone (来电)
      |
蓝牙 HFP (车载免提协议语义)
      |
macOS: crates/hfp (AT 命令解析 / 状态机)
      |
app/src/calls.rs (通话状态管理)
      |
Native Incoming Call UI (Tauri 窗口)
      |
User Action (接听/拒绝/挂断)
      |
crates/hfp (AT 命令下发)
      |
手机原生电话应用执行对应操作
```

蓝牙未连接时，改为通过 `crates/callaudio` 的 adb helper 上报状态和下发控制指令，语义上模拟 HFP，但不经过蓝牙协议栈。

## 8.3 电话控制实现要求

需要重点研究：

- 蓝牙 HFP 的 AT 命令集在小米 14 / HyperOS 3 上的兼容性（PhoneBridge 的 `crates/hfp/src/at.rs` 已有实现，需验证小米手机是否按标准响应）。
- `android/helper` 的 adb helper 在 HyperOS 3 上的可运行性（HyperOS 对后台进程、adb shell 权限可能有定制限制）。
- Android 15 对 adb、USB 调试、前台服务的权限变化是否影响 helper 的运行方式。
- 若决定同时评估 Telecom/Telephony 常驻 App 方案：TelephonyManager、TelecomManager、InCallService、RoleManager、默认拨号器角色、小米厂商系统限制。

注意：

普通第三方 Android APK 不具备任意控制所有运营商电话和任意访问通话音频的能力，这也是 PhoneBridge 选择蓝牙 HFP + adb 而非常规 APK 权限路径的原因。即便沿用 PhoneBridge 方案，“蓝牙 HFP 控制通话”和“adb helper 承载音频”这两件事在小米设备上能否同时正常工作，仍然需要实测，不能因为架构上可行就假设功能上必然成功。

## 8.4 双向通话音频

这是一个独立技术关卡。PhoneBridge 已经实现了一版可工作的双向通话音频方案（基于 adb + Android 13+ call redirection + Qualcomm 平台专属的上行静音），但以下验证项对小米 14 / HyperOS 3 来说仍然是未知数，必须重新逐项验证：

1. 手机下行通话音频是否可以传到 Mac。
2. Mac 麦克风音频是否可以传到手机通话链路。
3. 双向音频是否能够同时工作。
4. 音频路由是否正确。
5. 是否存在回声（PhoneBridge 已知暂无回声消除，大概率存在，建议耳机）。
6. 是否存在明显延迟。
7. 锁屏后是否仍然可用。
8. 通话过程中 USB / Wi-Fi 切换是否会中断。
9. **小米 14 处理器是否为高通（Qualcomm）平台**——这决定了 PhoneBridge 的"上行静音"方案是否对该设备有效；若小米 14 的具体型号使用联发科等非高通平台芯片，该静音方案在 PhoneBridge 现有实现下可能无法生效，需要在分析报告中明确标注。

建议重点评估 PhoneBridge 已有音频实现（`crates/callaudio`）和蓝牙 HFP 相关路径（`crates/hfp`）。

不要把 Android AudioPlaybackCapture 当作电话音频捕获的替代方案（PhoneBridge 验证了这一点：它选择了 call redirection 而非应用层音频捕获 API）。

## 8.5 音频模块设计

```
Mac Microphone
      |
Audio Capture (cpal)
      |
Audio Encoder / Resample (16kHz)
      |
adb 通道 (USB / Wi-Fi / Tailscale)
      |
Android Helper: Audio Injection (call redirection)
      |
Phone Call Uplink
```

反方向：

```
Phone Call Downlink
      |
Android Helper: Audio Capture (call redirection)
      |
Audio Encoder
      |
adb 通道
      |
Mac Audio Decoder / Resample
      |
CoreAudio Playback (cpal)
      |
Mac Speaker / 耳机
```

以上流程已在 PhoneBridge 中有对应实现（`crates/callaudio/src/{playout,resample,session,sound}.rs`），阶段 0 需要逐文件核实流程的准确性，不能仅凭 README 描述直接断言源码细节。

## 8.6 音频目标

以下为工程目标，不是已经实现的指标（PhoneBridge README 未给出量化延迟数字，仅说明采样率为 16kHz 和"接近普通电话音质"）：

| 项目 | 目标 |
| --- | --- |
| 单向音频延迟 | 低于 150ms |
| 连续通话测试 | 30 分钟 |
| 音频中断 | 尽可能避免 |
| 回声 | 不应出现明显回声（需要耳机，PhoneBridge 尚无回声消除） |
| 音频丢包 | 可检测、可恢复 |
| 音频设备 | 支持 Mac 输入输出设备选择 |

## 8.7 电话模块分阶段验收

第一阶段：电话状态读取（蓝牙 HFP 或 adb helper 上报）。

第二阶段：Mac 来电弹窗。

第三阶段：接听、拒绝、挂断控制。

第四阶段：手机到 Mac 音频。

第五阶段：Mac 到手机音频。

第六阶段：双向音频并发。

第七阶段：长时间稳定性和断线恢复。

任一阶段未通过，不得直接将后续阶段标记为完成。由于 PhoneBridge 已有可工作的参考实现，第一到第六阶段的起点是"在小米 14 上复现 PhoneBridge 已验证的能力"，而非从零设计；只有复现失败或小米设备表现出系统性差异时，才进入"自主设计新方案"的范畴。

---

# 九、短信模块

## 9.1 功能

Mac 端可以：

- 查看短信对话列表。
- 查看短信内容。
- 查看联系人。
- 发送短信。
- 接收新短信通知。
- 更新短信状态。

## 9.2 Android 端

重点使用：

- SMS Provider。
- Telephony API。
- 适用的 SMS 权限。
- 必要时评估默认短信应用角色。
- 参考 kdeconnect-android 和 kitbridge 中短信模块的现有实现方式（两者均已支持短信功能，具体通过 Android 原生 API 还是蓝牙 MAP 协议实现需要阶段 0 核实）。

需要注意 Android 和 Google Play 对短信权限存在限制。

如果采用个人侧载，应仍然遵循系统权限模型，不能假设所有权限都可以无条件授予。

## 9.3 macOS 端

提供原生短信界面：

- 左侧：对话列表。
- 右侧：消息内容。
- 底部：输入框。
- 支持发送状态。
- 支持新消息提醒。

短信发送必须使用消息 ID 和幂等机制，避免网络重试导致重复发送。

---

# 十、通知同步模块

## 10.1 功能

Android 手机收到通知后：

Mac 同步显示。

内容包括：

- 应用名称。
- 通知标题。
- 通知正文。
- 应用图标。
- 通知时间。
- 通知操作按钮。

## 10.2 Android 端

使用：

`NotificationListenerService`

用户必须主动授予通知读取权限。

支持：

- 新通知同步。
- 通知更新。
- 通知撤回。
- 通知 ID 管理。
- 通知操作 Action 获取。

kitbridge 和 kdeconnect-android 均已实现通知同步，可作为 Android 端 `NotificationListenerService` 具体用法的参考范例，减少从零摸索的成本。

## 10.3 Mac 端

使用 macOS 原生通知机制。

支持：

- 显示通知。
- 点击通知。
- 通知关闭。
- 快捷回复。
- 操作按钮。

注意：只有 Android 原始通知提供 RemoteInput 或相应 Action 时，才可以实现对应的快捷回复。

不能假设所有应用通知都支持回复。

---

# 十一、双向剪贴板同步

## 11.1 功能

手机复制文字后，可以同步到 Mac。

Mac 复制文字后，可以同步到手机。

## 11.2 实现方式

Android 使用 ClipboardManager。

macOS 使用 NSPasteboard。

## 11.3 Android 系统限制

Android 10 及以上版本对后台读取剪贴板存在限制。

因此不应采用后台持续轮询剪贴板的设计。

建议支持：

- 用户主动复制后触发同步。
- 分享菜单触发同步。
- Quick Settings Tile 主动同步。
- 应用处于前台时同步。
- 用户明确授权和操作的同步机制。

kitbridge 已实现剪贴板同步并做了 E2E 加密，可参考其具体触发机制的设计。

## 11.4 防止循环同步

需要维护：

- Clipboard ID。
- 内容 Hash。
- 来源设备。
- 更新时间。
- 同步方向。

避免 Mac 同步到手机后，手机又将相同内容同步回 Mac，形成循环。

---

# 十二、文件传输模块

## 12.1 功能

支持：

- Mac 到手机。
- 手机到 Mac。
- 多文件传输。
- 文件夹传输。
- 拖放传输。
- 传输进度。
- 传输暂停。
- 传输恢复。
- 断点续传。
- 文件完整性校验。

## 12.2 传输流程

```
File Selection
      |
Create Transfer Task
      |
File Metadata
      |
Chunk Transfer
      |
Chunk ACK
      |
Resume / Retry
      |
SHA-256 Verification
      |
Transfer Complete
```

## 12.3 技术要求

文件应采用分块传输。

建议初始块大小：256KB 至 1MB，根据实际网络性能调整。

每个文件需要：

- File ID。
- 文件名。
- 文件大小。
- 文件类型。
- SHA-256。
- Chunk Index。
- Chunk Offset。
- Transfer ID。

断线恢复时应根据已确认的 Chunk 状态继续传输。

接收完成后进行 SHA-256 校验。

## 12.4 UI

Mac 端设计：

- 文件拖放区域。
- 正在传输列表。
- 上传列表。
- 下载列表。
- 传输速度。
- 剩余时间。
- 进度条。
- 暂停和取消按钮。
- 历史记录。

Android 端设计：

- 文件接收列表。
- 文件发送入口。
- 传输状态。
- 文件保存位置。
- 权限提示。

---

# 十三、设备状态与远程响铃

## 13.1 手机状态

同步：

- 电池电量。
- 是否充电。
- 网络状态。
- Wi-Fi 状态。
- 连接方式。
- 手机在线状态。
- 最后连接时间。

## 13.2 远程响铃

Mac 发送远程响铃命令。

Android 端收到请求后播放提示音。

必须支持：

- 开始响铃。
- 停止响铃。
- 响铃状态同步。
- 用户主动停止。

需要考虑 Android 后台执行限制和系统音量策略。

---

# 十四、Android 后台运行与 HyperOS 兼容性

目标设备：

小米 14（Xiaomi 14）。

系统：

HyperOS 3 / Android 15。

需要重点测试：

1. 自启动。
2. 后台运行。
3. 前台服务。
4. 锁屏运行。
5. 省电模式。
6. 电池优化。
7. 通知监听。
8. 网络变化。
9. Wi-Fi 切换。
10. USB 断开。
11. Tailscale 连接。
12. 手机重启。
13. **adb（USB 调试）在 HyperOS 3 上的行为**，包括是否有额外的授权弹窗、是否因厂商定制而与标准 AOSP 行为不同（这是 PhoneBridge 通话音频方案能否移植的前提条件之一）。
14. **小米 14 的处理器平台（是否为高通骁龙）**，直接影响 PhoneBridge 的"上行静音"方案是否可用（见 8.4）。

建议设计一个系统兼容性诊断界面，显示：

- 必要权限。
- 已授权权限。
- 后台运行状态。
- 电池优化状态。
- 通知监听状态。
- 电话相关角色（若最终采用常驻 App 方案）。
- 网络连接状态。
- adb / USB 调试状态（若沿用 PhoneBridge 方案）。

必须明确提示用户哪些权限需要手动开启。

不能通过无限重启服务、无限唤醒等方式规避 Android 系统限制。

---

# 十五、macOS 原生界面设计

## 15.1 主界面

建议分为：

```
Xiaomi Continuity
│
├── 设备
│   ├── 手机连接状态
│   ├── 电量
│   ├── 当前传输方式
│   └── 连接质量
│
├── 电话
│   ├── 当前通话
│   └── 来电记录
│
├── 短信
│   ├── 对话列表
│   └── 消息窗口
│
├── 通知
│   └── 手机通知列表
│
├── 文件
│   ├── 上传
│   ├── 下载
│   └── 历史记录
│
├── 剪贴板
│   └── 同步记录
│
└── 设置
    ├── 设备管理
    ├── 传输方式
    ├── 音频设置
    ├── 权限诊断
    └── 安全设置
```

PhoneBridge 现有 UI（`ui/` 目录，Tauri 前端）已经实现了"设备 / 电话 / 设置"对应的大部分界面雏形，若采纳第四章方案 A，此处应评估复用其现有页面结构，而非另起炉灶。

## 15.2 菜单栏

macOS 菜单栏应始终可以查看：

- 手机是否连接。
- 当前连接方式。
- 电量。
- 未读通知。
- 当前通话状态。
- 文件传输状态。

菜单栏建议使用简洁图标和状态提示。PhoneBridge 的 `app/src/tray.rs` 已实现菜单栏逻辑，可直接参考或复用。

## 15.3 来电弹窗

来电时展示：

- 联系人头像。
- 姓名。
- 电话号码。
- 接听。
- 拒绝。

通话过程中展示：

- 通话时长。
- 挂断按钮。
- 麦克风状态。
- 扬声器状态。
- 音频连接状态。

PhoneBridge 的 `app/src/calls.rs` 和 `app/src/window.rs` 已实现对应逻辑和窗口管理，阶段 0 应评估其是否可以直接满足以上展示需求。

---

# 十六、权限与安全设计

## 16.1 Android 权限

按实际功能申请：

- 通知监听授权。
- 电话相关权限（若采用常驻 App 方案；若沿用 PhoneBridge 方案则改为蓝牙配对和 USB 调试授权）。
- 短信权限。
- 蓝牙相关权限（若使用）。
- 麦克风权限（若实际需要）。
- 文件访问权限。
- 网络权限。
- 前台服务相关权限。

不要为了方便一次性申请全部权限。

## 16.2 macOS 权限

根据功能申请：

- 麦克风权限。
- 蓝牙权限（电话控制）。
- 本地网络访问权限（PhoneBridge README 已指出：macOS 的本地网络访问限制会导致无线 adb 连接出现"No route to host"，需要在 **系统设置 › 隐私与安全性 › 本地网络** 中单独允许）。
- 通知权限。
- 文件访问授权。
- 网络访问所需权限。
- 其他必要的系统授权。

## 16.3 安全设计

必须实现：

- 首次设备配对。
- 设备身份认证。
- 加密通信。
- 设备撤销。
- 消息防重放。
- 最小权限。
- 敏感数据保护。
- 日志脱敏。
- 版本兼容检查。

不允许将电话内容、短信内容和文件内容写入普通调试日志。

---

# 十七、开发阶段与里程碑

## 阶段 0：现有项目静态分析（当前阶段，立即执行）

目标：在本文档第四章已确认事实的基础上，完成逐文件级别的 PhoneBridge 源码审查，并明确三个参考项目的可复用边界，最终确定第四章 4.6 节四个关键决策点的结论。

任务：

1. 逐文件审查 `crates/hfp/src/*.rs`（蓝牙 AT 命令实现细节）。
2. 逐文件审查 `crates/callaudio/src/*.rs`（adb 通信、音频采集播放、协议细节）。
3. 审查 `crates/phonebook/src/`（PBAP 通讯录实现）。
4. 审查 `android/helper/src/`、`stubs/`、`test/` 的实际内容（当前只确认了目录存在，未读取源码）。
5. 审查 `app/src/*.rs`（Tauri 主程序如何串联以上 crate）。
6. 审查 `ui/` 下前端代码结构，评估是否可扩展。
7. 尝试在本机执行构建（`cargo build`，以及前端 `npm`/`pnpm` 相关命令），记录实际结果（成功/失败及原因）。
8. 审查 `references/Tether`、`references/kdeconnect-android`、`references/kitbridge` 中通知、短信、剪贴板、文件相关模块的实现方式和许可证条款细节。
9. 确认小米 14 的处理器平台（是否为高通骁龙），为 8.4 节的音频静音方案可行性判断提供依据。
10. 输出第四章 4.6 节四个决策点的结论和依据。
11. 输出风险清单。

本阶段禁止：

- 大规模重构。
- 删除原有模块。
- 直接重写音频核心。
- 未经分析修改系统权限。
- 直接开发全部功能。
- 移动或重命名 `PhoneBridge/` 和 `references/` 目录下的现有文件。

交付：

`docs/PHONEBRIDGE_ANALYSIS.md`

`docs/ARCHITECTURE.md`

`docs/DEVELOPMENT.md`

## 阶段 1：设备兼容性验证

使用小米 14 进行实际验证（而非沿用 PhoneBridge 在 iQOO 15 上的验证结果）。

重点：

- ADB 设备信息。
- Android 15 / HyperOS 3 权限情况。
- HFP 能力（小米蓝牙协议栈是否标准兼容）。
- 电话状态读取。
- 电话控制。
- 音频下行。
- 音频上行。
- 双向音频。
- 锁屏运行。
- USB 连接。
- Wi-Fi 连接。
- Tailscale 连接。

交付：

`docs/ANDROID_COMPATIBILITY.md`

`docs/AUDIO_VALIDATION.md`

`docs/PHONE_CONTROL_VALIDATION.md`

所有结果必须标记：

- 已验证成功。
- 已验证失败。
- 部分可用。
- 尚未验证。
- 需要系统级权限。

## 阶段 2：通信核心

实现：

- Rust Core（按第四章决策，优先扩展 PhoneBridge 现有 crate，而非并行重写）。
- Protobuf（生态功能部分；电话部分视决策结果决定是否复用 PhoneBridge 现有协议）。
- 设备发现。
- 配对。
- 身份认证。
- 加密通信。
- 心跳。
- 连接管理。
- ACK。
- 消息去重。
- 断线重连。

交付：

可运行的双端通信 Demo。

## 阶段 3：传输层

实现：

- USB Transport。
- Wi-Fi Transport。
- Tailscale Transport。
- Transport Manager。
- 自动切换。
- 网络健康检测。
- 断线恢复。

交付：

三种传输方式均可独立验证的 Demo。

## 阶段 4：Android Companion

实现：

- 原生 UI。
- 设备配对。
- 后台服务。
- 通知监听。
- 短信。
- 剪贴板。
- 文件。
- 电量。
- 权限诊断。
- （若阶段 0 决策要求）电话状态辅助展示。

交付：

Android APK。

## 阶段 5：macOS Desktop

实现（具体是扩展 PhoneBridge 还是新建 SwiftUI 应用，取决于阶段 0 的 4.6 决策）：

- 主界面。
- 菜单栏。
- 设备管理。
- 通话界面（若方案 A，评估复用 `app/src/calls.rs` 和 `window.rs`）。
- 音频设置。
- 通知展示。
- 短信界面。
- 剪贴板。
- 文件传输。

交付：

macOS App。

## 阶段 6：电话与音频

重点：

- 来电同步。
- 接听。
- 拒绝。
- 挂断。
- 音频下行。
- 音频上行。
- 双向音频。
- 音频设备选择。
- 音频断线恢复。

此阶段的起点是"在小米 14 上复现阶段 1 已验证的 PhoneBridge 能力"，而非从零设计。

交付：

电话协同测试版本。

## 阶段 7：完整生态集成

实现：

- 通知。
- 短信。
- 剪贴板。
- 文件。
- 电量。
- 远程响铃。
- 多设备。
- 自动重连。
- 统一设置。

交付：

完整测试版本。

## 阶段 8：稳定性和正式发布

完成：

- 安全测试。
- 长时间运行测试。
- 断线测试。
- 设备重启测试。
- 多设备测试。
- 性能测试。
- UI 优化。
- 安装包制作。
- 签名。
- macOS 公证。
- 使用说明。

---

# 十八、优先级规划

| 优先级 | 功能 | 说明 |
| --- | --- | --- |
| P0 | 双端通信 | 所有功能基础 |
| P0 | 设备配对 | 建立安全连接 |
| P0 | 电话状态 | 获取手机来电状态；PhoneBridge 已有参考实现，需在小米 14 复现 |
| P0 | 电话控制 | PhoneBridge 已验证可行（其他设备），小米 14 上需通过系统能力验证 |
| P0 | 双向音频 | 项目核心难点；PhoneBridge 已有参考实现但有已知限制，需验证是否适用于小米 14 处理器平台 |
| P1 | 通知同步 | 系统 API 相对明确，kitbridge/kdeconnect-android 有现成参考 |
| P1 | 短信 | 受权限和角色限制 |
| P2 | 剪贴板 | 受后台访问限制 |
| P2 | 文件传输 | 需要断点续传 |
| P2 | 电量同步 | 相对容易 |
| P2 | 远程响铃 | 需要后台运行 |
| P3 | 多设备管理 | 体验增强 |
| P3 | 自动发现 | 体验增强 |
| P3 | 自动传输切换 | 稳定性增强 |

注意：P0 表示产品目标优先级，不代表相关 Android 系统能力已经在小米 14 / HyperOS 3 上确认可用。即便 PhoneBridge 在其他设备上验证成功，也仅代表技术路线具备先例，不等于在目标设备上必然成功。

---

# 十九、测试与验收标准

## 19.1 通信测试

- 双端正常配对。
- 加密连接成功。
- 设备重启后能够恢复连接。
- USB 断开后能够切换到 Wi-Fi。
- Wi-Fi 不可用时能够尝试 Tailscale。
- 重复消息不会重复执行。
- 非法设备无法接入。

## 19.2 电话测试

- 正确识别来电。
- Mac 弹窗正常。
- 接听操作正确。
- 拒绝操作正确。
- 挂断操作正确。
- 双向音频正常。
- 30 分钟持续通话测试。
- 网络中断后正确恢复或提示。

## 19.3 通知测试

- 通知及时同步。
- 通知撤回同步。
- 支持的通知能够快捷回复。
- 不支持的通知正确显示不可操作。

## 19.4 文件测试

- 大文件传输。
- 多文件传输。
- 断点续传。
- 文件校验。
- 文件取消。
- 传输中断恢复。
- 文件名和目录正确。

## 19.5 性能目标

以下指标作为初期工程目标：

| 项目 | 目标 |
| --- | --- |
| 电话控制 P95 | 小于 1 秒 |
| 通知同步 P95 | 小于 500ms |
| 音频单向延迟 | 小于 150ms |
| 断线重连 | 目标小于 10 秒 |
| 连续通话 | 30 分钟 |
| 文件完整性 | SHA-256 一致 |

测试必须记录实际测量结果，不能把目标值当作已达成结果。

---

# 二十、发布规划

## v0.1：基础通信验证版

包括：

- Android Companion。
- macOS Desktop。
- 设备配对。
- USB / Wi-Fi 基础通信。
- Tailscale 基础通信。
- 设备状态。

## v0.5：跨设备生态测试版

包括：

- 通知同步。
- 短信。
- 文件传输。
- 剪贴板。
- 电量同步。
- 远程响铃。
- 基础电话控制（以验证结果为准）。

## v1.0：正式版本

目标：

- 完整设备管理。
- 稳定多传输方式。
- 电话和双向音频（仅在通过兼容性验证后纳入正式承诺）。
- 完整通知。
- 短信。
- 剪贴板。
- 文件传输。
- 安全配对。
- 自动重连。
- 完整原生 UI。

---

# 二十一、开发 Agent 工作规范

本项目可以交给 Codex、Antigravity 或其他代码 Agent 实施（本会话范围内不使用 Kiro）。

必须遵守以下规范：

1. 每个阶段开始前先检查当前代码（包括本文档第四章已经确认的 PhoneBridge 和 references 目录内容，避免重复分析或得出矛盾结论）。
2. 不允许直接假设 PhoneBridge 的代码结构——本文档第 4.2 节已提供经过检查的目录和文件列表，可作为起点，但逐文件内容仍需 Agent 自行审查确认。
3. 不允许虚构文件路径、类名、函数名和编译命令。
4. 不允许未分析就重写现有核心模块。
5. 不允许删除原有有效功能。
6. 不允许一次性实现全部模块。
7. 每个阶段都必须有独立验收。
8. 每次修改必须说明修改文件和原因。
9. 每个新功能必须提供测试。
10. 对系统能力无法确认的部分必须明确标记。
11. 重要模块优先使用独立接口和适配层。
12. 不允许为了绕过系统限制而引入不安全的权限方案。
13. 所有外部依赖必须检查许可证（特别注意：`references/Tether` 为 GPL-2.0，与本项目最终拟定的许可证可能存在 Copyleft 冲突，复用其代码前必须评估）。
14. 保留上游项目来源和必要的许可证声明（PhoneBridge 为 MIT/Apache-2.0 双授权，需在集成后的项目中保留其版权声明）。
15. 使用 Git 分支管理，不直接覆盖原始仓库；`PhoneBridge/` 和 `references/` 目录视为只读参考，不在其中直接提交业务代码。

建议 Git 分支：

```
main
develop
feature/rust-core
feature/android-companion
feature/macos-desktop
feature/transport-usb
feature/transport-wifi
feature/transport-tailscale
feature/phone-integration
feature/audio
feature/notification
feature/sms
feature/file-transfer
```

每个阶段完成后提交独立 Commit，并更新开发文档。

---

# 二十二、第一阶段 Agent 执行指令

当前不要直接开始完整开发。

先执行第一阶段：PhoneBridge 静态分析与整体架构评估（在本文档第四章已确认事实的基础上深化）。

执行要求：

1. 对 `/Users/wangxg/JavaCode/AndroidToMac/PhoneBridge` 仓库进行逐文件源码审查（目录结构已在 4.2 节确认，无需重新列目录，直接进入文件内容分析）。
2. 核实 LICENSE-MIT / LICENSE-APACHE 的完整内容（本文档 4.3 节第 9 条已摘录关键结论：双授权、无 Copyleft 约束）。
3. 分析 `crates/hfp`、`crates/callaudio`、`crates/phonebook` 三个 Rust crate 的具体实现（蓝牙 AT 命令状态机、adb 通信协议、音频编解码与重采样逻辑、PBAP 通讯录读取逻辑）。
4. 分析 `app/src/*.rs` 如何把以上 crate 组织成最终的 Tauri 应用（状态管理 `state.rs`、托盘 `tray.rs`、窗口 `window.rs`、远程通信 `remote.rs` 等）。
5. 分析 `android/helper/` 目录的实际源码（而非只看预编译 jar 和目录名），确认 helper 具体做了什么、需要哪些 adb 权限、是否有 Android 版本相关的条件分支。
6. 重点分析电话控制（`crates/hfp`）和音频链路（`crates/callaudio`）在小米 14 / HyperOS 3 / Android 15 上的兼容性风险点（结合本文档 8.3、8.4、14 节已列出的具体风险项，如处理器平台、adb 行为差异）。
7. 分析 `references/Tether`、`references/kdeconnect-android`、`references/kitbridge` 三个项目中通知、短信、剪贴板、文件相关模块，评估可复用程度和许可证约束。
8. 给出第四章 4.6 节四个决策点的结论和依据（macOS 技术栈选型、Android 电话能力技术路线、Companion App 与电话能力整合方式、参考项目复用边界）。
9. 给出完整目标架构（基于决策结论细化，而非重复本文档已有的架构图）。
10. 给出阶段性开发计划（在本文档第十七章基础上补充具体任务粒度）。
11. 给出每个模块的实现难度和技术风险。

本阶段严格禁止：

- 修改 `PhoneBridge/` 和 `references/` 下的现有业务源码。
- 重构现有 Rust Core。
- 删除或替换现有模块。
- 直接生成完整 Android APK。
- 直接生成完整 macOS App。
- 未验证就实现通话音频（PhoneBridge 已有实现可以参考和复现，但"复现成功"本身需要在小米 14 上实测验证，不能假设）。
- 虚构测试成功结果。

如果仓库无法访问或依赖无法构建，应明确说明，并给出可复现的原因。

最终必须输出：

```
docs/
├── PHONEBRIDGE_ANALYSIS.md
├── ARCHITECTURE.md
├── DEVELOPMENT.md
├── ANDROID_COMPATIBILITY.md
├── MACOS_COMPATIBILITY.md
├── TRANSPORT.md
├── SECURITY.md
└── TEST_PLAN.md
```

同时提供：

- 项目现状总结。
- 已有能力清单。
- 缺失能力清单。
- 需要新增的模块。
- 需要修改的模块。
- 技术风险清单。
- 预计开发顺序。
- 可执行的下一阶段任务。

完成静态分析后暂停，等待人工审查和确认，再进入第二阶段。

---

# 二十三、最终产品形态

最终用户体验应当是：

1. 小米手机安装 Xiaomi Continuity Companion（承担通知、短信、剪贴板、文件等生态功能；电话控制和音频功能是否需要安装它，取决于阶段 0 决策）。
2. Mac 安装 Xiaomi Continuity Desktop。
3. 两端通过二维码完成生态功能的首次配对；电话控制功能通过系统蓝牙配对单独建立（若沿用 PhoneBridge 方案）。
4. 手机和 Mac 自动发现彼此。
5. 有 USB 时优先使用 USB。
6. USB 不可用时根据网络情况使用 Wi-Fi 或 Tailscale。
7. Mac 菜单栏显示手机状态。
8. 手机来电时 Mac 显示原生来电窗口。
9. 在系统权限和音频能力允许的前提下，通过 Mac 接听和使用双向通话音频。
10. 手机通知同步到 Mac。
11. Mac 可以查看和发送短信。
12. 手机和 Mac 可以双向传输文件。
13. 双向剪贴板在 Android 系统允许的触发条件下同步。
14. 所有设备状态集中在 Mac 管理。

最终形成一套完整的 Xiaomi Continuity 生态。

**项目最重要的开发原则：先确保通信架构可靠，再实现生态功能；电话控制和双向音频必须以真实设备验证为准，不允许通过理论推断代替实测——即便 PhoneBridge 已经在其他设备上验证过同类能力，也必须在小米 14 / HyperOS 3 上重新验证，不能假设结果可以直接迁移。**

## 建议的实际开发顺序

虽然最终目标是完整生态，但不建议一开始就让 Agent 同时开发所有功能。按下面顺序推进更稳妥：

**第一步：PhoneBridge 静态分析（当前优先，见第二十二节）**

对 `PhoneBridge/` 和 `references/` 下已有的四个项目做逐文件源码审查，确认现有 Rust 核心、电话控制、音频链路、许可证和双端代码的真实可复用程度，并对第四章 4.6 节的决策点给出结论。

**第二步：双端最小通信 Demo**

小米 14 与 Mac 建立配对，验证 USB、Wi-Fi、Tailscale 三种连接（面向生态功能的通信通道；若电话功能走独立的蓝牙 HFP + adb 路径，这一步也应同步验证该路径在小米 14 上的连通性）。

**第三步：电话能力验证**

分别验证电话状态、接听控制、音频下行、音频上行，不要将它们混为一个任务；起点是复现 PhoneBridge 已验证的能力，而非从零设计。

**第四步：生态功能开发**

按通知、短信、文件、剪贴板、电量的顺序逐步增加，参考 kitbridge / kdeconnect-android / Tether 的现有实现思路。

**第五步：原生 UI 和稳定性**

完善 macOS 菜单栏、来电弹窗、传输面板、Android 后台服务及自动重连。

## 需要特别注意的问题

1. **PhoneBridge 能复用多少，已通过本次检查确认了架构和许可证层面的基本事实**（双授权、蓝牙 HFP + adb 的技术路线、Android 端目前无需常驻 App），但具体代码实现细节仍需逐文件审查，不能把本文档的摘要当作最终结论。
2. **电话控制与双向音频是两个独立难点，但 PhoneBridge 已经分别验证过两者在特定设备上可行。** 这降低了"完全未知"的风险，但不能消除"小米 14 / HyperOS 3 上是否同样可行"这一新的未知数，尤其是处理器平台和厂商定制系统的影响。
3. **USB、Wi-Fi、Tailscale 不是简单的三个连接按钮。** PhoneBridge 已经为电话音频/控制这条线实现了统一的连接选择和断线恢复策略，可以作为 Rust Core 统一传输抽象的设计参考，但生态功能（通知/短信/文件/剪贴板）是否复用同一套连接管理，还是独立一套，需要在阶段 0 决策。

**下一步**：直接执行本文档第二十二节的第一阶段任务——对 `PhoneBridge/` 和 `references/` 下的真实源码做逐文件审查，产出静态分析报告，并对 4.6 节的关键决策点给出结论，再根据结论确定最终项目目录和改造范围。这样可以避免在基础架构尚未确认时投入大量开发成本。
