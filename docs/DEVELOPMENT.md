# Xiaomi Continuity — 开发计划细化（阶段 0 产出）

文档版本：V1.0
依据：`docs/PHONEBRIDGE_ANALYSIS.md`、`docs/ARCHITECTURE.md`

本文档在总规范 `XIAOMI_CONTINUITY_SPEC.md` 第十七章"开发阶段与里程碑"基础上，结合阶段 0 的实际分析结论，给出更具体的任务粒度、每个模块的实现难度/技术风险评级，以及可以立即执行的下一步任务。

---

## 一、已有能力清单（无需重新开发）

| 能力 | 来源 | 状态 |
| --- | --- | --- |
| 蓝牙 HFP 通话控制（拨号/接听/挂断/按键音/保持/多方来电/来电显示/信号/电量） | `PhoneBridge/crates/hfp` + `app/src/calls.rs` | 代码已存在，需在小米 14 上验证蓝牙协议栈兼容性 |
| adb 兜底通话控制（蓝牙未连接时） | `PhoneBridge/android/helper` + `crates/callaudio` | 代码已存在，同上需验证 |
| 双向通话音频（USB/Wi-Fi/热点/Tailscale 自动选择） | `PhoneBridge/crates/callaudio` + `android/helper` | 代码已存在，**可用性取决于小米 14 的隐藏 API 支持情况和芯片平台**，是最大不确定性来源 |
| 通讯录只读同步 + 新增联系人变通方案 | `PhoneBridge/crates/phonebook` | 代码已存在，基于标准蓝牙 PBAP，预期兼容性较好 |
| macOS 菜单栏、来电窗口、设置界面框架 | `PhoneBridge/app/src/{tray,window,calls}.rs` + `ui/` | 代码已存在 |
| USB/Wi-Fi/热点/Tailscale 连接选择与健康检测（电话音频专用） | `PhoneBridge/crates/callaudio/src/network.rs` | 代码已存在，仅服务于电话音频，不通用于生态功能 |

## 二、缺失能力清单（需要新开发）

| 能力 | 优先级 | 备注 |
| --- | --- | --- |
| Android Companion App（新建 Gradle 工程） | P0（基础设施） | 通知/短信/剪贴板/文件/电量/响铃功能的载体 |
| 通知同步（Android `NotificationListenerService` → macOS `UserNotifications`） | P1 | 可参考 kdeconnect-android/kitbridge 思路，不复制代码（除 kitbridge） |
| 短信读写（Android SMS Provider ↔ macOS 短信界面） | P1 | 需评估默认短信应用角色的必要性 |
| 剪贴板双向同步 | P2 | 需规避 Android 10+ 后台读取限制，设计触发式同步 |
| 文件双向传输（含断点续传） | P2 | 需要新的分块传输协议 |
| 电量/网络状态/在线状态同步 | P2 | 相对简单 |
| 远程响铃 | P2 | 需要 Android 后台可靠执行 |
| 生态功能专用的统一传输抽象（USB/Wi-Fi/Tailscale） | P0（基础设施） | 独立于电话音频的 `network.rs`，新建 |
| 生态功能专用的 Protobuf 协议与加密（X25519 + AEAD） | P0（基础设施） | 参考 kitbridge 方案 |
| 二维码配对流程 | P0（基础设施） | 产品自定设计，三个参考项目均无此形式 |
| Companion App 的"电话功能辅助引导"页面 | P1 | 展示 USB 调试/adb 授权/通话音频支持状态 |

## 三、需要修改的模块

严格来说，阶段 0 的结论是**代码本身大概率不需要修改**，需要修改的只有"运行参数或体验上的微调"，具体要等阶段 1 真机验证结果出来后才能定论：

| 模块 | 可能需要的调整 | 触发条件 |
| --- | --- | --- |
| `crates/callaudio::session`（超时时间、重试策略） | 根据小米 14 实测的网络延迟/adb 响应时间调整常量（如 `CONNECT_TIMEOUT`、`READY_TIMEOUT`） | 若真机测试发现默认超时过短/过长 |
| `android/helper::PhoneMic`（静音方案） | 若小米 14 非高通平台，静音方案不生效，需要在产品体验上明确告知用户"此机型无法避免回声/重复拾音"，而非改代码本身 | 确认芯片平台后 |
| `app/src/*.rs`（Tauri 命令层） | 新增生态功能对应的 `#[tauri::command]` 导出函数 | 阶段 4/5 开发生态功能时 |

## 四、每个模块的实现难度与技术风险评级

| 模块 | 实现难度 | 技术风险 | 说明 |
| --- | --- | --- | --- |
| 双向通话音频在小米 14 上的可用性 | 不适用（验证而非开发） | **高** | 依赖隐藏 API 和芯片厂商实现，PhoneBridge 目前只在一台骁龙 Android 16 设备上验证过，没有同类项目可交叉验证 |
| 蓝牙 HFP 通话控制在小米 14 上的可用性 | 不适用（验证而非开发） | 中低 | 基于标准蓝牙 Profile，预期兼容性较好，但小米定制蓝牙栈的具体行为仍需实测 |
| Android Companion App 基础框架搭建 | 低 | 低 | 标准 Android 开发，无特殊系统能力依赖 |
| 通知同步 | 低中 | 低 | API 路径明确（`NotificationListenerService`），风险主要在于用户授权体验和各应用通知的 Action 兼容性，而非系统能力不确定性 |
| 短信读写 | 中 | 中 | 权限和默认应用角色的限制需要进一步调研，Google Play 政策限制不适用于本项目（非上架 Play 商店），但仍需遵循 Android 系统权限模型 |
| 剪贴板同步 | 中 | 低中 | 主要难点是设计一个不依赖后台轮询、用户体验仍然顺畅的触发机制 |
| 文件传输（含断点续传） | 中高 | 低 | 技术方案成熟（分块+校验+ACK），难度在工程量而非不确定性 |
| 生态功能传输层（USB/Wi-Fi/Tailscale 统一抽象） | 中 | 低 | 可参考 PhoneBridge 电话音频传输层的设计思路，重新实现一套独立的 |
| 二维码配对 | 中 | 低 | 需要设计防止长期明文密钥暴露的协议，细节见总规范第七章 |

## 五、预计开发顺序（细化版，对应总规范第十七章并补充粒度）

1. **（已完成）阶段 0**：静态分析，产出 `PHONEBRIDGE_ANALYSIS.md`、`ARCHITECTURE.md`、本文档。
2. **阶段 1：设备兼容性验证**（下一步，需要实际接触小米 14 真机和 adb 环境）：
   a. 确认小米 14 处理器平台（`adb shell getprop ro.board.platform` 或 `ro.hardware`）。
   b. 尝试运行 PhoneBridge 仓库中**已预编译**的 `phonebridge-helper.jar`（不修改 Java 源码，先验证现成产物），执行 `info`/`tone`/`calls` 子命令，记录 `telephony_tx`、`interceptable` 的实际取值。
   c. 验证蓝牙 HFP 配对和基本指示器读取。
   d. 验证 USB/Wi-Fi/热点/Tailscale 四种 adb 连接方式在小米 14 + HyperOS 3 上的实际表现。
   e. 产出 `ANDROID_COMPATIBILITY.md`、`AUDIO_VALIDATION.md`、`PHONE_CONTROL_VALIDATION.md`，每一项结果标注"已验证成功/已验证失败/部分可用/尚未验证/需要系统级权限"。
3. **阶段 2：生态功能通信核心**：新建 Protobuf 协议、设备发现、配对、加密通信、心跳、ACK、去重（独立于电话音频通道）。
4. **阶段 3：生态功能传输层**：USB/Wi-Fi/Tailscale 统一抽象（独立实现，不复用 `callaudio::network`）。
5. **阶段 4：Android Companion App**：新建 Gradle 工程，实现配对、通知、短信、剪贴板、文件、电量、权限诊断页面。
6. **阶段 5：macOS 端生态功能 UI**：在 PhoneBridge 现有 Tauri 应用中新增页面和 Tauri 命令。
7. **阶段 6：电话与音频的小米 14 适配**：基于阶段 1 的验证结果，做必要的参数调优或体验降级处理（而非假设一定能达到完整双向音频）。
8. **阶段 7**：完整生态集成测试。
9. **阶段 8**：稳定性测试和正式发布。

## 六、可立即执行的下一阶段任务

1. 获取一台小米 14 实机，确认 HyperOS 3 / Android 15 的具体版本号。
2. 在 Mac 上安装 adb（`brew install android-platform-tools`），按 PhoneBridge README 的"Set up"流程配对蓝牙并打开 USB 调试。
3. 运行 PhoneBridge 现有的 `.dmg`（若有发布版本）或从源码构建，直接验证"现成的 PhoneBridge 本身在小米 14 上能跑到什么程度"——这是成本最低、信息量最大的第一步验证，在动手写任何新代码之前应该先做这一步。
4. 基于以上验证结果，决定阶段 2 是否可以按计划开始，还是需要先解决电话音频方面发现的新问题。

---

**提醒**：本文档所有"预计"性质的时间或工作量判断均未给出具体人日估算，原因是阶段 1 的真机验证结果会直接影响后续阶段的范围（尤其是电话音频能否按原计划推进，还是需要调整为"仅控制、不承诺音频"的降级目标），在验证结果出来之前给出具体工时估算没有依据，容易产生虚假的确定性。
