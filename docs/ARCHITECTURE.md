# Xiaomi Continuity — 目标架构（阶段 0 产出）

文档版本：V1.0
修订：V1.1（已根据用户在 `USER_ARCHITECTURE_PROPOSAL.md` 讨论后作出的决策更新决策 1 和目录结构，见文末修订记录）
依据：`docs/PHONEBRIDGE_ANALYSIS.md` 的审查结论，以及 `docs/XIAOMI_CONTINUITY_SPEC.md` 第四章 4.6 节提出的四个决策点。
本文档对这四个决策点给出结论，并据此细化总规范第二章的架构图和目录结构。

---

## 一、4.6 节四个决策点的结论

### 决策 1：macOS 端技术栈——扩展 PhoneBridge（方案 A）还是新建独立应用（方案 B）【已修订】

**最终结论（V1.1，用户已确认）：采用方案 B——Android Companion 和 macOS Desktop 定义为两个独立产品，各自独立工程，共享 Rust Core 和通信协议；PhoneBridge 不作为"被扩展的宿主应用"，而是作为 macOS Desktop 引用的依赖（其 `hfp`/`callaudio`/`phonebook` 三个 crate 直接作为 Cargo 依赖被新应用引用，原有实现不改动）。**

这是对阶段 0 最初结论的调整。原始阶段 0 分析（见下方"曾经的方案 A 评估"）出于短期开发成本考虑，建议直接在 PhoneBridge 现有 Tauri 应用里新增生态功能模块。用户明确提出"Android Companion 和 macOS Desktop 定义为两个独立产品，共享 Rust Core 和通信协议"，是面向未来扩展性（iPad/Windows/Linux 等客户端）的架构选择，优先级高于短期开发成本，予以采纳。

**这一调整的具体含义**：

1. macOS Desktop 是一个新建的独立工程（具体用 SwiftUI、还是继续用 Tauri 作为新工程的 UI 技术栈，本次讨论未重新展开，仍待定——用户确认的是"独立产品"这个产品/工程边界，不是 UI 技术栈本身；若后续需要，可另行讨论 UI 技术栈选型）。
2. PhoneBridge 的 `crates/hfp`、`crates/callaudio`、`crates/phonebook` 三个 Rust crate 是独立的 library crate（不依赖 PhoneBridge 的 `app/` 本身），可以被新的 macOS Desktop 工程直接作为 Cargo 依赖引用，这是技术上可行的路径，不需要额外的 FFI/UniFFI 包装层（因为新工程如果仍然是 Rust 应用，可以直接 `use` 这些 crate；只有当新工程的 UI 层改用 Swift 原生代码调用 Rust 时，才需要 UniFFI/C ABI 这一层）。
3. `android/helper`（电话音频的手机侧 adb helper）保持 PhoneBridge 原有实现不变，由 macOS Desktop 新工程中的 `callaudio` 依赖按原方式调用（`helper.rs` 中 `include_bytes!` 嵌入 jar 的机制不变）。
4. PhoneBridge 仓库本身保持不动，不在其内部新增生态功能代码；它的角色从"被扩展的宿主"变为"被引用的依赖库"。

**曾经的方案 A 评估（保留存档，不再作为当前结论）**：

最初理由：

1. PhoneBridge 的 `app/src/*.rs`（13 个文件）和 `ui/` 前端已经是一个可工作、处理了大量边界情况的成熟程序（断线恢复、静音策略、多种连接方式探测、来电窗口、菜单栏）。方案 B 需要用 SwiftUI 重新实现这些 UI 和状态管理逻辑，还要通过 UniFFI/C ABI 重新包装 `hfp`/`callaudio`/`phonebook` 三个 crate 的接口，工作量和风险都显著高于方案 A，却不会带来电话功能本身能力上的提升（电话能力的天花板由第四章已分析的隐藏 API 和芯片平台决定，与 UI 层用 SwiftUI 还是 Tauri 无关）。
2. Tauri 通过 `objc2` 系列 crate 直接调用 macOS 原生 API（蓝牙、音频、菜单栏），不是 Electron 式的网页壳，符合总规范"不要把 Mac 应用做成网页壳"的原则。
3. 新增的生态功能（通知、短信、剪贴板、文件）模块，技术上同样可以用 Tauri 的 Rust 后端 + WebView 前端实现，对应的 macOS 系统能力（UserNotifications、NSPasteboard、FileManager）都可以通过 Rust 的 `objc2`/`objc2-foundation`/`objc2-user-notifications` 等 crate 或现成的 Rust 封装调用，不强制要求 SwiftUI。

**此评估被推翻的原因**：以上理由只权衡了短期开发成本，没有充分权衡"两个产品边界是否清晰、是否方便未来独立演进和多端扩展"这一更长期的架构考量。用户在看到此结论后，基于产品规划的考虑，明确选择了独立产品路线。

**待定事项（本次讨论未涉及，需要后续单独决策）**：macOS Desktop 新工程的 UI 实现技术栈（SwiftUI 原生 / 继续用 Tauri 包一层新壳 / 其他）尚未选定，这不影响"两个独立产品、共享 Rust Core"这一结构性决策，但会影响后续 UI 代码怎么写，建议在阶段 5（macOS Desktop 开发）启动前明确。

### 决策 2：Android 端电话能力的技术路线

**结论：沿用 PhoneBridge 的"蓝牙 HFP（控制）+ adb 临时 helper（音频与兜底控制），手机侧无需安装常驻 App"方案，不采用"常驻 Companion App + Telecom/Telephony API"方案作为电话能力的主路线。**

理由（基于 `PHONEBRIDGE_ANALYSIS.md` 第六节的权限分析）：

1. PhoneBridge 之所以选择 adb 路线，是因为通话音频注入所需的 `USAGE_CALL_ASSISTANT`/`setForCallRedirection`（隐藏 API）和通话精确状态所需的 `READ_PRECISE_PHONE_STATE`（签名级权限），**普通三方 APK 通过标准权限申请流程无法获得**，这是 Android 系统的权限模型决定的，不是 PhoneBridge 的技术选择偏好。换句话说，即使本项目自己重新开发一个 Android Companion App，用标准 Telecom/Telephony API，也大概率无法获得完整的通话音频能力——这不是"重写一遍就能解决"的问题。
2. 唯一完全基于公开 API 的部分（`CallControl.java` 用 `TelecomManager.placeCall/acceptRingingCall/endCall`）依赖的也是 adb shell 自带的 `CALL_PHONE`/`ANSWER_PHONE_CALLS` 权限，这些权限虽然理论上可以通过"设为默认拨号器"等系统角色由普通 APK 获得，但那是一条全新的、未经验证的路径，复杂度和用户门槛（要求用户把本应用设为默认拨号器）都显著提高，且仍然解决不了音频注入的隐藏 API 问题。
3 因此，电话功能继续采用"adb + 临时 helper"路线是现阶段风险最低、最贴近已验证先例的选择。

**随之而来的调整**：总规范文档第 3.1 节"电话能力：Telecom/Telephony API"这一表述，应理解为仅适用于"若未来决定做独立于 PhoneBridge 之外的电话能力路线"的备选项，当前阶段默认路线是 adb + helper，不需要在 Android Companion App 中实现电话控制逻辑。

### 决策 3：Android Companion App 与电话能力的整合方式

**结论：Android Companion App（新建）只承担生态功能（通知/短信/剪贴板/文件/电量/远程响铃），不承担电话控制和音频逻辑；但在 UX 上提供"引导用户开启 USB 调试、检查 adb 授权状态"的辅助入口，与电话能力形成体验上的统一入口，底层实现保持独立。**

理由：

1. 这是风险最小的整合方式——两套能力的权限模型完全不同（adb shell 权限 vs. 应用自身申请的权限），强行合并到同一个运行时只会增加复杂度，不会增加能力。
2. 用户仍然需要一个单一的"这是我的小米手机协同状态"视图，所以 Companion App 的某个页面/卡片应该展示"电话功能：USB 调试已开启/未开启，adb 已授权/未授权，Check phone 结果：支持/不支持通话音频"，这个页面展示的信息来自 macOS 端通过某种方式读到的 adb 诊断结果（例如 macOS 端完成 adb 诊断后，把结果同步一份到 Companion App 展示，或者该页面只是一个引导说明，不追求与 Mac 端数据实时同步）。具体交互设计留给阶段 4（Android Companion 开发）细化。

### 决策 4：参考项目的复用边界

**结论：**

- PhoneBridge（MIT/Apache-2.0）：电话相关三个 Rust crate 和 Tauri 应用框架直接作为依赖/基础代码复用。
- kitbridge（MIT）：生态功能（通知/短信/剪贴板/文件）的协议设计思路（尤其是 X25519 + AES-256-GCM 的加密方案）和产品体验参考，代码层面可以视情况直接复用其实现思路甚至片段，因为许可证允许。
- Tether（GPL-2.0）：仅做架构思路和"用什么系统 API 做什么事"层面的参考，**不直接复制其 Swift 源码**到本项目中，因为本项目的目标是基于 PhoneBridge（MIT/Apache-2.0）构建、不强制走 GPL 路线。
- kdeconnect-android（许可证待核实，按保守假设视为 GPL 系）：同 Tether，仅做架构思路参考，不直接复制代码。

---

## 二、细化后的总体架构图【已按 V1.1 决策更新】

```
                        Xiaomi Continuity
                               |
          +--------------------+--------------------+
          |                                          |
   电话能力子域（沿用 PhoneBridge 路线）         生态功能子域（新建）
          |                                          |
  +-------+--------+                         +-------+--------+
  | 手机侧：        |                         | 手机侧（独立产品）：|
  | 无需安装 App    |                         | Xiaomi Continuity|
  | 蓝牙 HFP 标准   |                         | Companion（常驻  |
  | 协议 + adb      |                         | App，新建）      |
  | 临时 helper     |                         |                 |
  | (android/helper)|                         | 通知/短信/剪贴板 |
  +-------+--------+                         | /文件/电量/响铃  |
          |                                   | （Transport：仅Wi-Fi，见四）|
          |                                          |
          |（PhoneBridge 原有实现，不改动）             +-------+--------+
  +-------+--------+                         +-------+--------+
  | PhoneBridge     |                         | macOS Desktop   |
  | crates/hfp      |◄----被引用的依赖-------| （独立产品，新建 |
  | crates/callaudio|  (Cargo dependency)    |  工程，UI 技术栈 |
  | crates/phonebook|                         |  待定）          |
  +-------+--------+                         +-------+--------+
          |                                          |
          +--------------------+--------------------+（同一个 Mac 应用内汇合展示）
                               |
                      app/（Tauri 主程序，扩展现有）
                               |
                     +---------+---------+
                     |                   |
              现有 PhoneBridge UI   新增生态功能 UI
                     |                   |
                     +---------+---------+
                               |
                      Transport Manager（新建，生态功能专用）
                               |
                  +------------+------------+
                  |            |            |
                 USB         Wi-Fi       Tailscale
          （生态功能走独立协议，不复用 adb 二进制帧协议）
```

**关键说明**：电话能力子域和生态功能子域在传输层上是**两条独立的通道**：

- 电话音频/控制：Mac ↔ `adb forward` 建立的 TCP 连接 ↔ 手机上的 adb helper 进程，协议是 `crates/callaudio/src/protocol.rs` 定义的私有二进制帧协议。
- 生态功能：Mac ↔ 新建的 Transport Manager（USB/Wi-Fi/Tailscale 统一抽象）↔ 手机上的 Companion App，协议是总规范第六章定义的 Protobuf 协议。

两条通道不共享连接、不共享协议，只在 UI 层（同一个 Tauri 应用窗口）汇合展示给用户。这是本次阶段 0 分析后，相对总规范文档原始架构图的**最重要的调整**：原图暗示两端是单一的"Rust Core"统一承载所有通信，而实际落地应该是两套独立的通信栈并存。

---


**V1.1 补充说明（已根据用户决策更新）**：

1. 上图中"app/（Tauri 主程序，扩展现有）"这一层，在 V1.1 决策后不再准确——macOS Desktop 是独立新建工程，不是直接扩展 PhoneBridge 的 `app/`。PhoneBridge 的 `app/` 保持原样不变，继续作为 PhoneBridge 自己的独立电话管理小工具存在（用户仍可单独使用它）；新的 macOS Desktop 工程通过 Cargo 依赖方式引用 `crates/hfp`、`crates/callaudio`、`crates/phonebook`，在自己的 UI 中重新组织这些能力的呈现（具体 UI 技术栈待定，见决策 1）。
2. 生态功能的 Transport Manager，用户已明确范围："先通过 Wi-Fi 单一实现"——即第一版只做 `WifiTransport`，不实现 `UsbTransport`、`TailscaleTransport`。总规范第五章描述的 USB/Tailscale 支持保留为后续版本的目标，不是当前开发范围。详见第四节。
## 三、细化后的项目目录【已按 V1.1 决策更新】
**V1.1 调整说明**：原 V1.0 版本（见文末修订记录存档）建议直接在 `PhoneBridge/app/src/` 下新增生态功能代码。V1.1 改为：PhoneBridge 仓库保持完全原样不动（不新增任何代码），生态功能和新的 macOS Desktop / Android Companion 均在独立的新目录中开发，`PhoneBridge/crates/*` 作为 Cargo 依赖被引用。

```
AndroidToMac/
│
├── PhoneBridge/                      # 保持完全原样，不新增任何代码，仅作为依赖来源
│   ├── app/                          # PhoneBridge 自己的电话管理小工具，不改动，继续独立存在
│   ├── crates/{hfp,callaudio,phonebook}/  # 被新 macOS Desktop 工程作为 Cargo 依赖引用
│   └── android/helper/               # 保持原样，电话能力的手机侧 helper，被新工程按原方式调用
│
├── references/                       # 只读参考，不并入主仓库
│
├── xiaomi-continuity/                 # 新建：两个独立产品 + 共享 Rust Core
│   ├── android-companion/            # Android Companion App（独立产品，新建 Gradle 工程）
│   ├── macos-desktop/                # macOS Desktop（独立产品，新建工程；依赖 PhoneBridge 的三个 crate）
│   └── rust-core/                    # 两个产品共享的通信协议、加密、设备发现等（生态功能专用，不含电话音频逻辑）
│
└── docs/                             # 本文档所在目录
    ├── XIAOMI_CONTINUITY_SPEC.md
    ├── PHONEBRIDGE_ANALYSIS.md
    ├── ARCHITECTURE.md                # 本文档
    ├── USER_ARCHITECTURE_PROPOSAL.md
    ├── DEVELOPMENT.md
    ├── ANDROID_COMPATIBILITY.md       # 阶段 1 产出（当前为骨架）
    ├── MACOS_COMPATIBILITY.md         # 阶段 1 产出（当前为骨架）
    ├── TRANSPORT.md                   # 阶段 2-3 产出（当前为骨架，范围已收窄为 Wi-Fi）
    ├── SECURITY.md                    # 阶段 2 产出（当前为骨架）
    └── TEST_PLAN.md                   # 阶段 1 起持续更新（当前为骨架）
```

**待定事项**：`xiaomi-continuity/macos-desktop/` 的具体工程形态（Xcode SwiftUI 工程 / 新的独立 Tauri 工程）尚未选定，不影响当前的目录占位。

---

## 四、Transport Manager 范围（已收窄，V1.1）

用户明确："Transport Manager 先通过 Wi-Fi 单一实现"。这意味着：

- 生态功能（通知/短信/剪贴板/文件/电量/响铃）的第一版传输层**只实现 `WifiTransport`**，不实现 `UsbTransport`、`TailscaleTransport`。总规范第五章的 `Transport` trait 设计仍然保留，作为后续扩展的接口形状，但当前只需要一个实现。
- 这一范围收窄**只影响生态功能通道**，不影响电话能力通道——电话音频/控制仍然沿用 PhoneBridge 原有的 `crates/callaudio::network` 逻辑（已经支持 USB/Wi-Fi/热点/Tailscale），这部分不需要改动，也不在本次范围收窄之列。
- 对应到开发计划（`DEVELOPMENT.md` 第五节阶段 3），第一版只需交付 Wi-Fi 一种传输方式的 Demo，USB/Tailscale 的生态功能传输实现推迟到后续版本。

---

## 附：V1.0 原始项目目录（存档，不再是当前结论）

在总规范文档第 2.3 节目录基础上，补充阶段 0 结论后的实际建议：

```
AndroidToMac/
│
├── PhoneBridge/                      # 保持原样，不移动不重命名
│   ├── app/                          # 后续直接在这里新增生态功能的 Rust 模块和 Tauri 命令
│   ├── crates/{hfp,callaudio,phonebook}/  # 保持原样，电话能力的基础
│   └── android/helper/               # 保持原样，電話能力的手机侧 helper
│
├── references/                       # 只读参考，不并入主仓库
│
└── docs/                             # 本文档所在目录
    ├── XIAOMI_CONTINUITY_SPEC.md
    ├── PHONEBRIDGE_ANALYSIS.md
    ├── ARCHITECTURE.md                # 本文档
    ├── DEVELOPMENT.md
    ├── ANDROID_COMPATIBILITY.md       # 阶段 1 产出（当前为骨架）
    ├── MACOS_COMPATIBILITY.md         # 阶段 1 产出（当前为骨架）
    ├── TRANSPORT.md                   # 阶段 2-3 产出（当前为骨架）
    ├── SECURITY.md                    # 阶段 2 产出（当前为骨架）
    └── TEST_PLAN.md                   # 阶段 1 起持续更新（当前为骨架）
```

**说明**：不再单独新建 `xiaomi-continuity/` 顶层目录作为"全新代码"的容器。根据决策 1（扩展 PhoneBridge），新增的生态功能代码应直接加入 `PhoneBridge/app/src/` 下（新建子模块，如 `notification.rs`、`sms.rs`、`clipboard.rs`、`file_transfer.rs`、`ecosystem_transport/` 等），以及 `PhoneBridge/ui/` 下新增对应的前端页面；手机侧新建一个独立的 Android Gradle 工程（例如 `PhoneBridge/android/companion/`，与现有的 `android/helper/`平级，二者是完全独立的两个产物：一个是编译成 jar 临时运行的脚本，一个是正式的 APK 工程）。这一调整需要在阶段 2 启动编码前与仓库维护策略（是否要 fork PhoneBridge 仓库、如何管理上游同步）一并确认。

---

## 修订记录

| 版本 | 日期范围 | 变更 |
| --- | --- | --- |
| V1.0 | 阶段 0 初次产出 | 决策 1 结论为"扩展 PhoneBridge 现有 Tauri 应用"；项目目录直接在 `PhoneBridge/app/` 下新增代码 |
| V1.1 | 用户在 `USER_ARCHITECTURE_PROPOSAL.md` 讨论后确认 | 决策 1 改为"Android Companion 和 macOS Desktop 为两个独立产品，共享 Rust Core"；PhoneBridge 保持原样不动，作为依赖被引用；新建 `xiaomi-continuity/` 顶层目录承载两个独立产品；生态功能 Transport Manager 范围收窄为仅 Wi-Fi；Audio Helper 的运行权限模型问题（新 Companion App 中的电话相关模块到底以什么身份运行）用户明确"暂不处理"，保持悬而未决，继续按 PhoneBridge 原有 adb helper 方式理解，不展开评估"普通应用权限独立实现"这条未经验证的路径 |
