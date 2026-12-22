# 用户架构提案（P2P + 统一控制端）与阶段 0 已确认事实的对照

文档版本：V1.0
性质：本文档忠实记录用户在阶段 0 分析完成后提出的架构建议（双端对等 P2P + 统一 Transport Manager），并逐项对照 `docs/PHONEBRIDGE_ANALYSIS.md`、`docs/ARCHITECTURE.md` 中已经基于真实源码验证的事实，标注一致、冲突和待澄清之处。

**重要前提**：本文档不改变 `docs/ARCHITECTURE.md` 中已确认的四个决策点（见其第一节）。凡是本提案与已验证事实冲突的部分，仍以 `ARCHITECTURE.md` 为准，待阶段 1 真机验证结果出来后再决定是否需要修订。这是遵循总规范文档反复强调的原则："不能在未经验证的情况下直接承诺电话控制和双向通话音频能够实现"。

---

## 一、用户提案原文摘要

用户提出的核心主张：

1. 小米 14 运行一个 Android Companion App（Kotlin + Jetpack Compose），Mac 运行一个 macOS Client（SwiftUI + Rust）。
2. 架构形态是"双端对等（P2P）+ 统一控制端"：两端可互相发现、互相通信、互相发起操作；Mac 侧重桌面交互和音频设备管理，Android 侧重手机系统能力、电话状态和手机资源管理。
3. Android Companion 的职责表里包含 **Audio Helper（配合 Mac 实现通话音频）**、Phone Service（监听电话状态、辅助电话控制）等模块，与通知/短信/剪贴板/文件/连接/设备服务并列，全部放在同一个 Companion App 里。
4. 通信层建议统一做一个 `Transport Manager`，USB/Wi-Fi/Tailscale 三种传输方式都通过它调度，优先级 USB > Wi-Fi > Tailscale，业务层（电话状态、通知、短信、剪贴板、文件）统一走这一个 Transport Manager，而不是分别开发三个互不相关的模块。
5. 用户同时明确提出了审慎的提醒："不能因为 USB 断开就假设可以无缝迁移到 Wi-Fi，必须先验证 PhoneBridge 的音频协议是否支持网络传输，并实现独立的音频重建机制"，以及"需要统一消息 ID 和请求去重，避免切换链路时重复执行电话挂断、短信发送等命令"。
6. 项目结构建议：`android-companion/`（含 `phone/`、`audio/` 子模块）、`macos-desktop/`、`rust-core/`、`phonebridge/`（原始项目参考与集成）、`docs/`、`tests/`。并提出"Android 端不一定要直接运行完整 Rust Core，第一版可保留 Kotlin 负责系统 API，通过 JNI/UniFFI 接入 Rust 公共协议和传输模块，PhoneBridge 原有 HFP 和音频核心先按原有实现集成"。
7. 最终产品体验描述：自动发现、配对后自动连接、来电弹窗、Mac 麦克风扬声器通话、通知同步、剪贴板同步、文件拖拽。
8. 建议把 Android Companion 和 macOS Desktop 定义为两个独立产品，共享 Rust Core 和通信协议，为未来扩展 iPad/Windows/Linux 客户端留空间。

---

## 二、逐项对照：与阶段 0 已确认事实的关系

### 2.1 "Android Companion App 里包含 Audio Helper（配合 Mac 实现通话音频）"——**与已确认事实存在冲突，需要澄清**

`PHONEBRIDGE_ANALYSIS.md` 第三节和 `ARCHITECTURE.md` 决策 2 已经基于对 `android/helper` 全部 11 个 Java 源文件的逐行审查确认：

- 通话音频注入依赖 `AudioAttributes.setSystemUsage(17)`（`USAGE_CALL_ASSISTANT`，隐藏常量）和 `setForCallRedirection()`（隐藏方法），这两者只有在**运行身份具备 `CAPTURE_AUDIO_OUTPUT`/`CALL_AUDIO_INTERCEPTION` 等系统级权限**时才能成功调用；PhoneBridge 现有实现是通过 **adb shell 的系统级 UID**（而不是普通应用 UID）来获得这个权限的，具体做法是 `app_process` 直接运行裸 Java 类，而不是作为一个安装后的 APK 进程运行。
- `PhoneCalls.java` 用到的 `PhoneStateListener.LISTEN_PRECISE_CALL_STATE` 需要 `READ_PRECISE_PHONE_STATE`，这是**签名级权限**，普通三方 APK 即使在清单文件里声明也不会被系统授予，只有系统应用或 adb shell 这类特权 UID 才能拿到。

**结论**：如果用户设想的"Android Companion App"是一个**普通用户像装其他 App 一样从 APK 安装、走标准运行时权限申请流程**的应用，那么把 Audio Helper 和 Phone Service 放进这个 App 里，在不做特殊处理的情况下，大概率无法获得 `CallAudio.java`/`PhoneCalls.java` 所需的权限等级——这不是"代码应该怎么写"的问题，而是 Android 系统权限模型本身的限制，重写一遍业务代码不会改变这个限制。

**可能的澄清方向（留给用户确认，不在本文档单方面下结论）**：
- 若用户设想的 Companion App 本来就计划要求用户"设为默认拨号器"或通过其他系统角色/设备管理员权限来争取更高权限等级，这是一条**全新的、PhoneBridge 没有验证过的路径**，需要单独评估其可行性，不能假设它能达到 adb shell 权限的效果。
- 若用户只是想在**产品体验和项目代码组织**层面，把"电话"模块和其他生态功能模块放在同一个 Android 工程目录下（就像用户提案的目录结构 `android-companion/phone/`、`android-companion/audio/`），而底层实现仍然是"由这个 App 在手机本地触发/配合 adb helper 运行"，那么这是可以接受的，和阶段 0 决策 3（"Companion App 承担辅助引导角色，电话能力底层实现独立"）并不冲突，只是需要明确"配合"的具体含义是什么。

**建议**：在继续细化设计之前，请用户明确：Audio Helper 打算以什么身份运行（普通应用权限，还是仍然借助 adb，只是从 UI/工程组织上放进同一个 App 概念里）。这个问题的答案会决定后续工作量和风险评级有本质差异。

### 2.2 "统一 Transport Manager，电话音频和生态功能共用同一套 USB/Wi-Fi/Tailscale 调度"——**与已确认事实存在冲突**

`ARCHITECTURE.md` 第二节已经基于审查结论，明确设计为**电话音频/控制和生态功能走两条独立通道**，原因：

- 电话音频走的是 `adb forward` 建立的 TCP 连接，其"USB/Wi-Fi/Tailscale"选择逻辑（`crates/callaudio/src/network.rs`）本质上是在**选择 adb 用什么底层链路连接手机**，这是 adb 协议自身的连接寻址方式（`adb connect <ip:port>`、USB 走 adb 的 USB 传输、Tailscale 本质是 adb 通过 IP 网络连接），而不是一个本项目自己设计的通用传输协议。
- 生态功能（通知/短信/剪贴板/文件）如果用常驻 Companion App 实现，走的会是一个**独立于 adb 的标准网络连接**（例如 Companion App 自己监听一个 TCP/TLS 端口，Mac 端连接过去），这和 adb 的连接方式在协议栈上完全不是一回事。

**用户提案中的 Transport Manager 示意图**把"电话状态、通知、短信、剪贴板、文件"全部画成业务层，底下统一接一个 Transport Manager，再接 USB/Wi-Fi/Tailscale——这个图在概念上是合理的产品愿景（用户不需要关心底层细节），但在**当前已验证的技术实现层面，电话音频这条线事实上就是 adb 本身，无法被改造成和生态功能共用的"统一传输协议"，除非放弃 adb 路线、改为常驻 App 自己实现音频能力**（而如 2.1 所述，这条路径的可行性本身未经验证，且面临隐藏 API 权限问题）。

**结论**：用户提案中"不能因为 USB 断开就假设可以无缝迁移，必须先验证 PhoneBridge 的音频协议是否支持网络传输"这一提醒，与阶段 0 结论的精神是一致的——事实上 `crates/callaudio/src/network.rs` 已经实现了这种验证和自动切换（USB/Wi-Fi/热点/Tailscale 四种方式，针对的正是 adb 的连接方式切换），这部分工作 PhoneBridge 已经做过。但"统一 Transport Manager 同时调度电话音频和生态功能"这个具体的架构形态，建议不采纳，保留 `ARCHITECTURE.md` 的双通道设计，除非用户决定放弃 adb 路线（见 2.1 的澄清）。

### 2.3 "双端对等（P2P），两端都可以发起操作"——**与已确认事实基本一致，需要注意例外**

这与总规范文档原有表述（"双端对等通信架构"）和 `ARCHITECTURE.md` 的设计方向基本一致，生态功能（通知同步、短信收发、剪贴板、文件传输）天然适合双端对等模型。

**需要注意的例外**：电话相关操作本质上**不是真正对等**的——电话状态只能由 Android 端（无论是蓝牙 HFP 还是 adb helper）产生和上报，Mac 端只能"请求"（拨号/接听/挂断），不能反向模拟电话状态；音频也是单向职责划分（Mac 负责采集播放，手机负责接入通话链路），这一点在总规范文档原文中已有说明（"不同系统能力由对应设备负责执行"），用户提案没有改变这一点，只是在措辞上更强调了"P2P"这个框架定位，需要在后续细化协议时保持这个例外清晰，避免"P2P"这个词被误解为"任何一端都能执行任何操作"。

### 2.4 "Android 端第一版保留 Kotlin，通过 JNI/UniFFI 接入 Rust 公共协议和传输模块；PhoneBridge 原有 HFP 和音频核心先按原有实现集成"——**与阶段 0 决策完全一致，予以采纳**

这一条用户建议与 `ARCHITECTURE.md` 决策 2、决策 3 的精神完全吻合：电话能力（HFP、音频核心）保持 PhoneBridge 原有实现不变，Android Companion App 的新开发工作集中在生态功能上，必要时才通过 JNI/UniFFI 接入 Rust 核心逻辑。这一条可以直接采纳进入正式架构。

### 2.5 "Android Companion 和 macOS Desktop 定义为两个独立产品，共享 Rust Core 和通信协议，为未来扩展 iPad/Windows/Linux 留空间"——**产品规划层面的建议，技术上不冲突，可以采纳**

这是一个面向未来扩展性的产品/工程组织建议，不涉及第四章四个决策点讨论的具体技术路线问题，和已确认事实不冲突，可以作为长期演进方向采纳，但不影响当前阶段（阶段 0/1）的具体任务。

### 2.6 项目目录结构——**部分与阶段 0 结论冲突，需要协调**

用户提案的目录结构是全新的 `xiaomi-continuity/android-companion/` + `macos-desktop/` + `rust-core/` + `phonebridge/`（作为参考/集成子目录），这是"平行新建一套工程，PhoneBridge 作为被引用的子模块"的组织方式。

而 `ARCHITECTURE.md` 第三节基于决策 1（扩展 PhoneBridge 而非新建 SwiftUI 应用）给出的建议是"直接在 `PhoneBridge/app/src/` 下新增生态功能模块，不新建顶层 `xiaomi-continuity/` 目录"。

**这是两种不同的工程组织哲学**，不是对错问题，而是取舍问题：

| | 用户提案（新建独立工程，引用 PhoneBridge） | 阶段 0 建议（直接扩展 PhoneBridge 仓库） |
| --- | --- | --- |
| macOS 端 | 新建 SwiftUI 工程 | 扩展现有 Tauri 应用 |
| 优点 | 架构更"干净"，长期看更容易独立于 PhoneBridge 上游演进，天然支持用户设想的"共享 Rust Core"多端扩展愿景 | 复用现有 UI 和状态管理代码，开发量显著更小，不需要重新包装三个 crate 的 FFI 接口 |
| 缺点 | 需要重新实现来电窗口、菜单栏、音频设置等 UI（PhoneBridge 已有），且需要设计 UniFFI/C ABI 接口层 | 长期和 PhoneBridge 上游代码耦合更深，未来若要支持 iPad/Windows 等新客户端，现有 Tauri UI 代码复用价值有限 |

**这一点需要用户明确取舍**：如果用户认为"面向未来多端扩展的架构干净度"比"短期内降低 macOS 端开发成本"更重要，那么应该采纳用户提案的方案 B（新建 SwiftUI + UniFFI），这意味着需要推翻 `ARCHITECTURE.md` 决策 1 的结论，重新评估开发计划的工作量和时间线。

---

## 三、需要用户决策的问题（汇总）

1. **Audio Helper 的运行权限模型**：设想的 Companion App 中的"Audio Helper"是否仍然依赖 adb shell 权限运行（即与现有 `android/helper` 本质相同，只是在工程组织/UX 上归入同一个 App 概念），还是设想让它作为普通应用权限运行（这需要全新的可行性验证，当前没有证据支持可行）？
2. **macOS 端技术栈最终选型**：是否要推翻 `ARCHITECTURE.md` 决策 1（扩展 PhoneBridge 的 Tauri 应用），改为新建 SwiftUI 应用 + UniFFI 封装 PhoneBridge 的 Rust crate？这直接决定项目目录结构应该采用哪一版。
3. **Transport Manager 的范围**：是否接受"电话音频通道"和"生态功能通道"在底层实现上保持独立（各自对应各自的 USB/Wi-Fi/Tailscale 逻辑），只在产品体验和文档描述上呈现为统一的"Transport Manager"概念？还是坚持要在代码层面做成一个物理上统一的模块？

在以上三个问题得到用户决策之前，建议暂不修改 `ARCHITECTURE.md` 和 `DEVELOPMENT.md` 中已经确定的结论，以避免在同一个问题上出现互相矛盾的正式文档。本文档的作用是把用户提案如实记录下来，并清楚指出哪些地方是自然兼容、哪些地方需要进一步决策，供后续讨论和阶段 1 真机验证结果共同参考。

---

## 四、用户决策结果（本轮已回答）

| 问题 | 用户决策 | 已落地到的文档 |
| --- | --- | --- |
| 2. macOS 端技术栈最终选型 | 明确："Android Companion 和 macOS Desktop 定义为两个独立产品，共享 Rust Core 和通信协议。" 即采纳方案 B：推翻阶段 0 最初"扩展 PhoneBridge"的结论，PhoneBridge 保持原样不动，作为依赖被新建的 macOS Desktop 工程引用（`crates/hfp`/`callaudio`/`phonebook` 作为 Cargo 依赖）。 | `ARCHITECTURE.md` 决策 1（已修订为 V1.1）、第二节架构图、第三节项目目录 |
| 3. Transport Manager 的范围 | 明确："Transport Manager 先通过 Wi-Fi 单一实现。" 即生态功能传输层第一版只做 `WifiTransport`，不做 USB/Tailscale；此范围收窄只影响生态功能通道，电话能力通道（PhoneBridge 原有的 USB/Wi-Fi/热点/Tailscale 自动切换）不受影响、不改动。 | `ARCHITECTURE.md` 新增第四节、`TRANSPORT.md` |
| 1. Audio Helper 的运行权限模型 | 用户明确："第一个暂时不管。" 即这个问题继续保持悬而未决，不在当前阶段展开评估或决策，按 PhoneBridge 原有 adb helper 方式理解（不是普通应用权限独立实现）。 | 无需改动已有文档结论，仅在 `ARCHITECTURE.md` 修订记录中注明"继续按原方式理解，不展开未经验证的新路径" |

**后续待办**（非本轮决策范围，留待后续）：

- macOS Desktop 新工程的具体 UI 实现技术栈（SwiftUI 原生 / Tauri 新壳 / 其他）尚未选定，建议在阶段 5（macOS Desktop 开发）启动前明确。
- Audio Helper 的运行权限模型问题仍然悬而未决，一旦讨论切换权限路径，将直接影响新 Android Companion App 能否独立承担电话音频能力，须在正式开发该功能前解决，不能跳过。
- Transport Manager 后续是否要扩展到 USB/Tailscale，以及扩展时机，待 Wi-Fi 单一实现验证完成后再议。
