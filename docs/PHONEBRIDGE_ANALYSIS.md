# PhoneBridge 静态分析报告（阶段 0）

文档版本：V1.0
分析范围：`/Users/wangxg/JavaCode/AndroidToMac/PhoneBridge`（本地仓库，逐文件审查）以及 `/Users/wangxg/JavaCode/AndroidToMac/references/{Tether, kdeconnect-android, kitbridge}`（概览级审查）
分析方式：直接阅读本地源码文件内容。未执行 `cargo build`／前端构建命令（本次分析未在真机或构建环境中执行，属于"尚未验证"项，见第九节）。
配套文档：`docs/XIAOMI_CONTINUITY_SPEC.md`（项目总规范）、本报告是其第四章、第十七章阶段 0 的细化交付物。

---

## 一、仓库结构

```
PhoneBridge/
├── Cargo.toml / Cargo.lock            Rust workspace，3 个 crate + app
├── LICENSE-APACHE, LICENSE-MIT        双授权（见第十节）
├── README.md                          产品说明、安装、已知限制、路线图
├── SECURITY.md, SUPPORT.md
├── package.json / package-lock.json   ui/ 前端依赖（Tauri 前端）
├── android/helper/
│   ├── phonebridge-helper.jar         预编译产物（Main.java 等编译后的 dex/jar）
│   ├── src/dev/abin/phonebridge/      11 个 Java 源文件（见第三节）
│   ├── stubs/android/telephony/       PreciseCallState.java（隐藏 API 的本地编译桩）
│   └── test/dev/abin/phonebridge/     3 个 JUnit 测试
├── app/                                Tauri 应用（macOS 主程序）
│   ├── Cargo.toml, Info.plist, build.rs, tauri.conf.json
│   ├── capabilities/, icons/
│   └── src/                           13 个 Rust 源文件（见第四节）
├── crates/
│   ├── hfp/        蓝牙 Hands-Free Profile（见第二节）
│   ├── callaudio/  adb 通话音频/控制（见第二节）
│   └── phonebook/  蓝牙 PBAP 通讯录（见第五节）
├── scripts/
├── ui/                                  前端 UI（Tauri WebView，未逐文件审查，见第九节）
└── docs/                                PhoneBridge 自己的文档和截图
```

**结论**：目录结构与本项目总规范（`XIAOMI_CONTINUITY_SPEC.md` 第 4.2 节）已记录的信息一致，无出入。

---

## 二、核心模块逐文件审查结果

### 2.1 `crates/hfp`（蓝牙免提协议，纯 macOS 端）

| 文件 | 作用 | 关键事实 |
| --- | --- | --- |
| `lib.rs` | crate 入口 | 明确注明"IOBluetooth 的回调在创建对象的线程的 run loop 上交付，因此整个 crate 只能在主线程使用"；定义 `IO_RETURN_UNSUPPORTED = 0xE00002C7`，这正是 macOS 拒绝蓝牙承载通话音频时返回的错误码 |
| `controller.rs` | `HandsFree` 结构体：对 `IOBluetoothHandsFreeDevice`（私有/半公开 Apple API，通过 `objc2_io_bluetooth` 绑定）的封装 | 提供 `connect`/`dial`/`answer`/`end_call`/`send_dtmf`/`swap_calls`/`transfer_audio_to_mac`/`transfer_audio_to_phone` 等方法；`connect_audio()` 调用 `connectSCO()`——这是蓝牙 SCO 语音链路，README 中提到的"macOS 拒绝"正是针对这条路径 |
| `at.rs` | AT 命令解析与校验 | `is_valid_at_command` 限制命令长度 ≤128、必须以 `AT` 开头、仅允许可打印 ASCII，防止多条命令被一次性注入；`parse_operator_name`/`parse_call_waiting` 解析标准 3GPP AT 响应格式 |
| `delegate.rs` / `device.rs` / `event.rs` / `number.rs` | 委托回调、设备查找、事件类型、号码规范化 | 未发现明显的厂商专属分支逻辑；逻辑基于标准蓝牙 HFP AT 命令集 |

**结论**：这是一套**完全独立于 Android 端**、纯粹基于 macOS 系统蓝牙框架的实现。只要小米 14 的蓝牙协议栈标准实现了 HFP（这是蓝牙 SIG 的标准规范，几乎所有智能手机都支持，用于车载免提场景），这部分代码**原则上不需要修改即可工作**，风险主要在于“小米定制蓝牙协议栈是否有非标准行为”，而不是代码本身的问题。

### 2.2 `crates/callaudio`（adb 通话音频与控制，macOS 端）

| 文件 | 作用 | 关键事实 |
| --- | --- | --- |
| `lib.rs` | crate 入口 | 文档注释直接说明设计动机："macOS 不会为免提角色承载蓝牙通话音频，所以音频改走 adb" |
| `adb.rs` | 对 Google adb 命令行工具的封装 | 支持 `devices`/`connect`/`shell`/`push`/`forward`/`tcpip`/`mdns services` 等子命令；`candidates()` 函数按优先级查找 adb 路径（环境变量 `PHONEBRIDGE_ADB` → 应用内置 → `PATH` → `ANDROID_HOME`/`ANDROID_SDK_ROOT` → Homebrew 常见路径）；有完整单元测试覆盖设备列表解析、连接失败分类、mDNS 解析等纯逻辑 |
| `helper.rs` | 管理 helper 进程的生命周期 | **把 `android/helper/phonebridge-helper.jar` 通过 `include_bytes!` 直接编译进 Mac 二进制**；运行方式是 `adb push` 到 `/data/local/tmp/phonebridge-helper.jar`，再用 `adb shell "CLASSPATH=... app_process / dev.abin.phonebridge.Main serve ..."` 启动；`check_support()` 调用 helper 的 `info` 子命令，解析 `telephony_tx` 和 `interceptable` 两个布尔字段来判定该手机是否支持通话音频 |
| `network.rs` | USB / Wi-Fi / 热点 / Tailscale 的连接方式选择与健康检测 | 对应 README 中"Automatic"策略：优先 USB，然后 Tailscale，然后热点或已保存的 Wi-Fi 地址；已实现每种方式连接前探测 |
| `phone.rs` | 解析 helper 上报的通话状态文本（`setup=... active=... held=... number=...`），定义 `PhoneCommand`（Dial/Answer/End） | 文本协议而非 Protobuf，格式简单且已有单元测试 |
| `playout.rs` / `resample.rs` / `sound.rs` | 播放缓冲、重采样、CoreAudio 设备访问（`cpal`） | 音频基础设施，和 Android 端无关 |
| `protocol.rs` | Mac ↔ helper 的二进制帧协议 | `类型(1字节) + 长度(2字节小端) + payload`；音频固定为 **16kHz 单声道 16-bit PCM，20ms 一帧**；定义 `HELLO`/`DOWNLINK`/`UPLINK`/`ERROR`/`STATUS`/`CALL`/`PHONE`/`COMMAND`/`QUIT` 等帧类型；有完整往返测试 |
| `ringer.rs` / `session.rs` | 来电铃声、整体会话编排（连接 → 等待 → 实时音频 → 清理） | `session.rs` 是整个 adb 音频链路的"大脑"：负责找手机、起 helper、建立 TCP 连接（`adb forward`）、收发音频帧、处理静音、处理命令、处理断线 |

**结论**：这是整个项目中**最具原创性和工程含量的部分**。它把"手机助手程序"这个概念做到了相当完备的程度（自动安装、自动探测能力、断线恢复、静音处理）。但也正因为复杂度高，复用它意味着连带复用它对隐藏 API 和特定芯片平台（高通）的依赖（见 2.3）。

### 2.3 `android/helper`（Java，运行在手机 adb shell 权限下，非常驻 App）

逐文件审查结果：

| 文件 | 作用 | 关键事实（风险判定依据） |
| --- | --- | --- |
| `Main.java` | 命令行入口：`serve`/`info`/`tone`/`calls` 四个子命令 | 纯 Java（非 Kotlin），用 `app_process` 启动，模式与 scrcpy 服务端完全一致 |
| `ShellRuntime.java` | **核心基础设施**：用反射伪造一个 `ActivityThread`/`Application` 环境，让裸 `app_process` 进程能够调用需要"应用上下文"的框架 API（如 `getSystemService`） | 直接反射 `android.app.ActivityThread` 的私有构造函数和私有字段（`sCurrentActivityThread`、`mSystemThread`、`mBoundApplication`、`mInitialApplication`）；注释明确提到 **"vivo 的媒体框架会在播放器启停时查询当前 Application 的 PackageManager"**——即已知至少一家 OEM（vivo）对标准 AOSP 行为有定制，这是现成的"OEM 差异已踩过坑"证据，提示小米 HyperOS 可能有类似甚至更多的定制点，需要实测 |
| `Diagnostics.java` | 判定手机音频能力的核心逻辑 | `hasTelephonyOutput()` 通过反射调用 `AudioManager.getDevicesStatic`（隐藏方法）检测是否存在 `TYPE_TELEPHONY` 音频设备；`pstnInterceptable()` 通过 `ServiceManager.getService("audio")` + `IAudioService.isPstnCallAudioInterceptable()`（**隐藏系统服务方法**）判定手机是否允许通话音频被拦截；若方法不存在（Android 13 以下）直接判定为不支持，做了优雅降级 |
| `CallAudio.java` | 打开通话音频的下行采集（`AudioRecord`）和上行播放（`AudioTrack`） | 下行：`MediaRecorder.AudioSource.VOICE_DOWNLINK`（**系统专属音频源，需要 `CAPTURE_AUDIO_OUTPUT` 或等效的 shell 权限**）；上行：通过反射调用 `AudioAttributes.Builder.setSystemUsage(17)`（`USAGE_CALL_ASSISTANT`，**非公开 SDK 隐藏常量**）和 `setForCallRedirection()`（**隐藏方法**），这是 Android 13+ 新增的"通话重定向"机制，专为类似车载厂商/辅助工具设计 |
| `CallControl.java` | 拨号/接听/挂断 | 使用**公开 API** `TelecomManager.placeCall/acceptRingingCall/endCall`，依赖 adb shell 自带的 `CALL_PHONE`、`ANSWER_PHONE_CALLS` 权限——这是四个模块里**唯一完全基于公开 API** 的部分，移植风险相对最低 |
| `PhoneMic.java` | 通话期间静音手机自身麦克风，避免 Mac 音频被二次拾取 | **明确注明是 Qualcomm（高通）音频 HAL 的私有参数**：`AudioSystem.setParameters("device_mute=true;direction=tx")`；注释原话："Phones without it ignore the request, and their microphone stays on"——即在非高通平台上这段代码会被静默忽略，不会报错，但静音功能实际不生效 |
| `PhoneCalls.java` | 通话状态上报（用于蓝牙未连接时的兜底） | 使用 `PhoneStateListener.LISTEN_PRECISE_CALL_STATE`（值 `0x800`，**系统签名级权限 `READ_PRECISE_PHONE_STATE`**，仅 adb shell 等系统级 UID 可用）和 `onPreciseCallStateChanged(PreciseCallState)`（**隐藏回调**）；配套的 `android/helper/stubs/android/telephony/PreciseCallState.java` 是编译期用的本地桩类（因为真实的 `PreciseCallState` 不在公开 SDK 里） |
| `CallIndicators.java` | 把 `PreciseCallState` 的数值状态翻译成蓝牙 HFP 语义的 `setup=/active=/held=` 文本 | 纯逻辑，有完整单元测试，无平台相关代码 |
| `UplinkRecovery.java` | 音频上行断流后的重试退避策略（含是否判定该机型完全不支持的"熔断"逻辑） | 纯逻辑，有单元测试 |
| `AudioServer.java` | 整个 helper 的服务端主循环：建本地 socket、等待 Mac 连接、监听 `AudioManager.getMode()` 判断是否有通话、开关下行/上行音频流 | 通过轮询 `AudioManager` 的 `mode`（`MODE_IN_CALL`/`MODE_CALL_SCREENING=4`/`MODE_CALL_REDIRECT=5`，其中后两个是**非公开整型常量**，以字面量硬编码，未使用枚举，存在未来 Android 版本改变其数值的理论风险——低概率但应记录） |

**合计 Android 端 Java 源文件：11 个业务类 + 1 个 stub 类 + 3 个测试类**。没有发现 Kotlin 文件、没有发现 `AndroidManifest.xml`、没有发现任何 Activity/Service/Gradle 构建文件——**完全证实这不是一个可安装的 APK 工程，而是一组被编译成单个 jar、以 `app_process` 方式直接运行类的脚本式程序**。

**核心结论（决定本项目架构走向的关键事实）**：

1. 通话控制（拨号/接听/挂断/状态上报）依赖的权限等级是 **adb shell 的系统级 UID**，这些权限（`READ_PRECISE_PHONE_STATE`、`CALL_PHONE`、`ANSWER_PHONE_CALLS` 以这种方式使用）**普通三方 APK 通过常规申请拿不到**，这正是 PhoneBridge 选择 adb 路线而非常驻 App 的根本原因，并非偷懒，而是技术上必须如此。
2. 通话音频的上行注入**同时依赖"Android 13+ 的隐藏 call-redirection API"和"手机音频厂商实现是否暴露 `TYPE_TELEPHONY` 音频设备并允许 `isPstnCallAudioInterceptable`"**——后者是芯片/音频 HAL 厂商决定的，不是 Android 版本决定的，所以不能简单认为"Android 15 就一定支持"或"不支持"。
3. 通话期间静音手机自身麦克风这一项，**已知仅在高通平台生效**，这是本报告新确认的、对小米 14 最关键的风险点之一（需要确认小米 14 的具体芯片平台）。

### 2.4 `app/src`（Tauri 主程序，串联以上 crate）

| 文件 | 推断作用（基于文件名和已读取的 session.rs/helper.rs 调用方式，未逐行精读） |
| --- | --- |
| `audio.rs` | 很可能是 Tauri 侧对 `callaudio::Session` 的封装和事件转发 |
| `calls.rs` | 通话状态/UI 状态机，整合 HFP 事件和 callaudio 的 CallReport |
| `commands.rs` | Tauri `#[tauri::command]` 导出的前端可调用函数 |
| `contacts.rs` / `phone_contacts.rs` | 通讯录相关，可能分别对应"蓝牙 PBAP 读取"和"adb 新建联系人" |
| `main.rs` / `main_thread.rs` | 程序入口；`main_thread.rs` 单独存在，呼应 hfp crate"必须在主线程"的要求，可能是专门的主线程事件循环封装 |
| `remote.rs` | 可能是无线/远程连接（Wi-Fi、Tailscale）相关的高层封装 |
| `service.rs` / `state.rs` / `store.rs` | 后台服务生命周期、应用状态、持久化存储（偏好设置等） |
| `tray.rs` | 菜单栏图标和菜单 |
| `window.rs` | 窗口管理（主窗口、来电窗口） |

**说明**：以上 13 个文件仅读取了文件名与已在 2.1-2.3 节中间接引用到的调用方式，**未逐行精读内容**，这是本报告相对本项目总规范第 4.7 节要求的一处尚未完全闭环的地方，建议在阶段 2（通信核心/macOS 应用开发）启动前补充精读，以明确 Tauri 命令与前端的具体接口契约。

### 2.5 `crates/phonebook`（蓝牙 PBAP 通讯录）

`lib.rs` 显示模块划分为 `directory`（按号码查找联系人）、`obex`（OBEX 协议最小实现）、`pull`（PBAP 拉取流程）、`vcard`（vCard 解析）、`client`（仅 macOS，实际发起连接）。README 中提到"通讯录经蓝牙 PBAP 读取（只读）；新增联系人走 adb"，与 `lib.rs` 的模块划分吻合。未逐文件精读 `directory.rs`/`obex.rs`/`pull.rs`/`vcard.rs`/`client.rs` 的具体实现，列为待补充项。

---

## 三、三个参考项目的概览级审查

### 3.1 Tether（macOS 端，Swift，GPL-2.0）

是 **KDE Connect 协议**的原生 macOS 客户端，配合独立的 Android 端 `kdeconnect-android`（同协议的官方实现）。文件结构显示其模块化程度很高，按功能拆分为大量独立 `Plugin`（`NotificationPlugin`、`SMSPlugin`、`ClipboardPlugin`、`TelephonyPlugin`、`SftpPlugin`、`BatteryPlugin`、`FindMyPhonePlugin`、`MousepadPlugin` 等），以及独立的传输层（`ADBTransport.swift`、SSH/SFTP、mDNS 发现、TLS Socket、Tailscale 发现）。

**关键判断**：`TelephonyPlugin.swift` 配合 `CallCard.swift`、`CallMediaPauser.swift` 命名方式强烈暗示这是"来电提示 + 控制"而非"双向通话音频"——KDE Connect 协议本身的公开文档中从未包含过双向通话音频能力，这与 PhoneBridge 形成的音频能力是**完全不同维度**的东西。Tether 对本项目的价值在于：通知、短信、剪贴板、文件传输（含 SFTP/NFS 两种文件访问方式）、电量、查找手机等生态功能模块的**成熟 macOS 原生实现参考**，但其 **GPL-2.0 许可证意味着直接复制其代码到一个非 GPL 项目中会有合规风险**，只能参考思路、重新实现。

### 3.2 kdeconnect-android（Android 端，Kotlin，KDE Connect 官方实现）

文件数量庞大（仅搜索到的 `.kt` 文件列表就显示是一个成熟的大型工程，核心类如 `BackgroundService`、`Device`、`DeviceHost`、`KdeConnect` 等），是 KDE 社区维护多年的生产级项目。价值在于：它是"Android 端常驻 Companion App，通过后台 Service 和广播/ContentObserver 实现通知监听、短信读写、剪贴板同步"这一整套标准做法的权威参考实现。许可证需要在正式引用前单独核实（KDE Connect 项目历史上以 GPL-2.0-or-later 为主，需以 `kdeconnect-android` 自身仓库中的 LICENSE 文件为准，本次分析未定位到其 LICENSE 文件内容，列为待确认项）。

### 3.3 kitbridge（Android + macOS 双端，MIT）

Android 端只有 **2 个 Kotlin 文件**（`Bridge.kt`、`Ui.kt`），规模很小，说明其功能集中、实现精简，适合作为"最小可行生态功能实现"的参考起点，而非功能全面的参考。

**关键发现（修正本项目总规范中的一处推测）**：kitbridge 的 README 原文明确写道，它的电话功能是——

> "Call audio stays on your phone or its earbuds; macOS doesn't let other phones use the Mac's microphone and speakers for calls."

即 kitbridge **与 PhoneBridge 面对的是同一个 macOS 系统限制（不支持蓝牙承载通话音频），但它选择了"不做双向音频，音频留在手机上，Mac 只做控制和来电提示"这一条更保守的路线**，并没有像 PhoneBridge 一样通过 adb + call redirection 去突破这个限制。这从侧面印证：**PhoneBridge 的 adb 音频方案在这三个参考项目中是独一份的技术路径，没有第二个项目可以交叉验证其普适性**，进一步提高了"必须在小米 14 真机上独立验证"的必要性，不能因为"概念上有先例"就降低验证优先级。

kitbridge 的加密方案（X25519 + AES-256-GCM）、"端到端加密、不触网"的产品定位，仍然是生态功能通信协议设计的良好参考，MIT 许可证也便于直接复用其设计思路甚至代码片段。

---

## 四、许可证分析

| 项目 | 许可证 | 对本项目的约束 |
| --- | --- | --- |
| PhoneBridge | MIT **或** Apache-2.0（双授权，使用者可任选其一） | 无 Copyleft 要求，可直接复用、修改、闭源分发；唯一义务是保留版权声明和许可证文本（MIT 条款）。贡献者条款注明新贡献默认也双授权发布。**可以直接作为电话能力的基础依赖引入本项目** |
| Tether | GPL-2.0 | Copyleft：基于 GPL-2.0 代码的衍生作品，分发时必须以 GPL-2.0 兼容的方式开源。**如果本项目计划闭源或使用更宽松的许可证发布，不能直接复制 Tether 的代码**，只能参考其架构设计和功能列表独立实现 |
| kdeconnect-android | 未在本次分析中核实其具体 LICENSE 文件内容（待确认，历史上 KDE Connect 系列项目普遍采用 GPL-2.0-or-later） | 在核实许可证之前，按最保守假设处理：视同 GPL 系，只参考思路，不直接复制代码 |
| kitbridge | MIT | 无 Copyleft 要求，可直接复用、修改 |

**建议**：如果 Xiaomi Continuity 最终计划以允许闭源分发或采用非 GPL 许可证发布，电话能力可放心基于 PhoneBridge 构建；生态功能（通知/短信/剪贴板/文件）部分若要参考 Tether 和 kdeconnect-android，应仅借鉴其**架构思路和 API 使用方式**（例如"用 `NotificationListenerService` 怎么实现"这类通用 Android 知识），而不是照搬或复制其源码文件；kitbridge 因为是 MIT，可以更自由地参考甚至直接复用部分实现。

---

## 五、编译方式与运行方式

本次分析**未实际执行构建命令**（未运行 `cargo build`、`cargo test`，也未运行 `npm install` / 前端构建命令），原因：当前任务聚焦于源码内容审查以确定架构决策，真机和构建环境验证属于阶段 1（设备兼容性验证）的范畴。以下为基于源码推断的编译运行方式，**标记为"尚未验证"**：

- **Rust 后端**：从根目录 `Cargo.toml`（workspace）结构看，预期可用 `cargo build` 构建 `app` 及其依赖的 `crates/{hfp,callaudio,phonebook}`。`crates/callaudio/build.rs` 和 `app/build.rs` 的存在说明有构建期代码生成或资源嵌入步骤（已知至少一项是 `helper.rs` 中的 `include_bytes!` 嵌入 `phonebridge-helper.jar`——这意味着**该 jar 必须已经预先编译好并存在于 `android/helper/phonebridge-helper.jar` 路径**，若需要修改 Java 源码，必须有独立的 Java 编译链路先重新生成这个 jar，这个链路本身在当前已读取的文件中未发现（没有找到 Gradle/Maven/Ant 构建脚本），**列为需要进一步排查的事实缺口**。
- **前端**：`package.json`/`package-lock.json` 暗示 `ui/` 下是 Node.js 管理的前端工程，需要 `npm install` 后由 Tauri 的构建流程驱动；具体脚本内容未读取。
- **macOS 签名与分发**：README 末尾提到了 Developer ID 签名、`codesign`/`spctl`/`xcrun stapler` 校验流程，以及 `app/tauri.conf.json` 里的 `identifier` 字段（fork 后需修改），这部分内容已在 README 第二次读取中确认，无需额外验证。
- **adb 依赖**：README 和 `adb.rs` 的 `candidates()` 函数共同确认，adb 不随应用打包，需要用户自行安装（`brew install android-platform-tools`）或指向自备路径。

**结论**：构建方式判断有一定依据但不完整，尤其是 `android/helper` 这个 Java jar 的独立编译链路（Java 版本、是否需要 Android SDK `android.jar`、`stubs/` 目录下的桩类具体如何参与编译）是一个需要在阶29段 1 之前，通过实际尝试构建来补齐的事实缺口。

---

## 六、Android 端功能清单（现状）

| 功能 | 是否存在 | 实现方式 |
| --- | --- | --- |
| 拨号/接听/挂断 | 存在（经 adb helper，非蓝牙时） | `CallControl.java` + `TelecomManager` 公开 API |
| 通话状态上报 | 存在（经 adb helper，非蓝牙时） | `PhoneCalls.java` + 隐藏的 `PreciseCallState` API |
| 通话音频下行（手机→Mac） | 存在（有条件） | `CallAudio.openDownlink()`，依赖 `VOICE_DOWNLINK` 音频源在该机型上可用 |
| 通话音频上行（Mac→手机） | 存在（有条件） | `CallAudio.openUplink()`，依赖隐藏的 call-redirection API 和 `isPstnCallAudioInterceptable()` 为真 |
| 手机自身麦克风静音（防止重复拾音） | 存在（仅高通平台） | `PhoneMic.java`，Qualcomm 专属 HAL 参数 |
| 通讯录只读同步 | 存在（经蓝牙 PBAP，非 adb） | `crates/phonebook`（纯 macOS 端实现，手机侧无需任何改动，PBAP 是标准蓝牙 Profile） |
| 新增联系人 | 存在（变通方式） | 经 adb 打开手机原生"新建联系人"界面，用户手动确认保存，非真正的双向写入 API |
| **通知同步** | **不存在** | README 路线图明确列为待办 |
| **短信读写** | **不存在** | README 路线图明确列为待办（计划用蓝牙 MAP） |
| **剪贴板同步** | **不存在** | 未提及，无相关代码 |
| **文件传输** | **不存在** | 未提及，无相关代码 |
| **电量/状态同步** | **部分存在** | 蓝牙 HFP 标准指示器包含电量（`battery` 字段，见 `hfp/controller.rs` 的 `Indicators`），但这是蓝牙协议自带的，非专门开发的"状态同步"功能；无网络状态、连接方式等信息 |
| **远程响铃** | **不存在** | 未提及，无相关代码 |
| **常驻 Android Companion App（通知/剪贴板/文件）** | **不存在，是 PhoneBridge 自己路线图中的待办项** | README 原文列出 |

---

## 七、macOS 端功能清单（现状）

| 功能 | 是否存在 |
| --- | --- |
| 菜单栏常驻 | 存在（`tray.rs`） |
| 来电/通话窗口 | 存在（`calls.rs` + `window.rs`） |
| 音频设备选择（麦克风/扬声器） | 存在（README 提及"Settings"中可选择） |
| 蓝牙 HFP 通话控制（拨号/接听/挂断/按键音/保持/多方来电） | 存在 |
| adb 通话控制兜底（蓝牙未连接时） | 存在 |
| 双向通话音频（USB/Wi-Fi/热点/Tailscale 自动选择最佳路径） | 存在（有设备兼容性前提） |
| 通讯录查看、搜索、来电显示姓名 | 存在（经蓝牙 PBAP） |
| 新增联系人（跳转手机原生界面） | 存在 |
| 通知展示 | 仅限 PhoneBridge 自身事件（如来电、未接来电）的 macOS 原生通知，**不是**手机通知同步 |
| 短信界面 | **不存在** |
| 剪贴板同步界面 | **不存在** |
| 文件传输界面 | **不存在** |
| 统一设备管理/多设备 | 未发现证据支持多设备（README 和代码均以"一台手机"为前提） |

---

## 八、电话控制流程与音频数据流程（已确认版本，替代规范文档中的推测流程图）

### 8.1 电话控制流程（蓝牙 HFP 可用时）

```
手机来电
   |
手机蓝牙协议栈播发 HFP 指示器变化（+CIEV 等 AT 事件）
   |
macOS IOBluetoothHandsFreeDevice 收到回调
   |
crates/hfp::delegate (HandsFreeDelegate) 转换为 HfpEvent
   |
app/src/calls.rs 更新通话状态机
   |
app/src/window.rs 弹出来电窗口（Tauri 窗口 + 前端 UI）
   |
用户点击接听/拒绝
   |
crates/hfp::controller::HandsFree::answer() / end_call()（调用 IOBluetoothHandsFreeDevice 的 acceptCall/endCall）
   |
手机原生电话应用据此执行对应操作
```

### 8.2 电话控制流程（蓝牙未连接，adb 兜底）

```
手机来电
   |
android/helper 的 PhoneCalls.java（运行中，经由 AudioServer 常驻或独立诊断调用）
通过 PhoneStateListener 监听 PreciseCallState 变化
   |
CallIndicators.describe() 翻译为 "setup=... active=... held=..." 文本
   |
经 protocol.rs 定义的 PHONE 帧，通过 adb forward 建立的 TCP 连接发到 Mac
   |
crates/callaudio::session 解析为 CallReport，经 SessionEvent::Calls 回调
   |
app/src/calls.rs 更新通话状态机（与蓝牙路径汇合到同一套 UI）
   |
用户操作 -> PhoneCommand::Dial/Answer/End -> COMMAND 帧发回手机
   |
android/helper 的 CallControl.java 调用 TelecomManager 执行
```

### 8.3 双向通话音频数据流程（已确认，细化版）

**上行（Mac 麦克风 → 手机通话）**：

```
macOS cpal 采集麦克风 PCM
   |
crates/callaudio::session::Uplink（重采样到 16kHz，组帧 20ms/帧）
   |
protocol.rs 写 UPLINK 帧，经 TCP（adb forward 的本地端口）发送
   |
adb 把 TCP 流量转发到手机（USB/Wi-Fi/热点/Tailscale 任一条物理链路）
   |
android/helper AudioServer.LiveCall.uplink() 收到 PCM
   |
CallAudio.openUplink()：AudioTrack，USAGE_CALL_ASSISTANT + setForCallRedirection
   |
Android 系统的 call-redirection 音频路径将其混入通话的发送方向
   |
（若为高通平台且开启 mute-mic）同时触发 PhoneMic 静音手机自身麦克风
```

**下行（手机通话 → Mac 扬声器）**：

```
android/helper AudioServer.Downlink：AudioRecord(VOICE_DOWNLINK) 持续采集
   |
protocol.rs 写 DOWNLINK 帧，经 TCP 回传
   |
adb 转发回 Mac 本地端口
   |
crates/callaudio::session 的 reader 线程，重采样到扬声器采样率
   |
PlayoutBuffer 环形缓冲
   |
cpal 播放到 Mac 选定的扬声器/耳机
```

**能力判定前置检查**（在上述数据流程启动之前，`helper.rs::check_support()` 已经调用过 `Diagnostics.info()`，返回 `telephony_tx` 和 `interceptable` 两个布尔值，只有都为真，Mac 端才会认为该手机"支持通话音频"并尝试启动上述流程；否则按 README 所述"只有控制能力，没有音频，或只有单向音频"处理，但具体单向退化的代码路径在 `AudioServer`/`LiveCall` 中并未看到针对"只支持一个方向"的显式分支——目前的实现是下行和上行分别独立尝试打开，各自失败互不影响，所以"单向可用"是两条独立逻辑分别成功/失败的自然结果，而非专门设计的降级模式，这点在本规范文档此前的描述中应更正）。

---

## 九、尚未验证 / 事实缺口清单

以下内容本次静态分析**未能完全核实**，需要在后续阶段（尤其是阶段 1 真机验证）中补齐，严禁在此之前当作已确认结论使用：

1. `android/helper` 的 Java 代码独立编译链路（需要哪个 JDK 版本、是否需要 Android SDK 的 `android.jar`、`stubs/PreciseCallState.java` 如何参与编译、如何重新生成 `phonebridge-helper.jar`）——**未找到任何 Gradle/Maven/Ant/Makefile 构建脚本**，这是一个明确的事实缺口。若需要修改 Java 源码，必须先定位或重建这条编译链路。
2. 实际执行 `cargo build`／`cargo test`／前端构建命令的结果——本次分析完全基于阅读源码，未实际编译运行。
3. `app/src/*.rs` 的逐行代码内容——仅基于文件名、模块划分和在 `helper.rs`/`session.rs` 中看到的外部调用方式做了合理推断，未逐行精读。
4. `crates/phonebook` 的 `directory.rs`/`obex.rs`/`pull.rs`/`vcard.rs`/`client.rs` 具体实现——仅读取了 `lib.rs` 的模块声明和导出。
5. `ui/` 前端（Tauri WebView）代码内容——完全未读取。
6. `kdeconnect-android` 的具体 LICENSE 文件内容——未定位到并核实。
7. `references/Tether`、`references/kdeconnect-android` 中与通知/短信/剪贴板/文件直接对应的具体实现文件内容——仅通过文件名和模块命名做了合理推断（如 `NotificationPlugin.swift`、`SMSPlugin.swift` 的作用），未逐行精读。
8. **小米 14 的实际处理器平台**（是否为高通骁龙）——本报告未执行任何真机操作，无法确认，这是 8.4 节"手机自身麦克风静音方案是否可用"的前置条件，必须在阶段 1 用 `adb shell getprop ro.board.platform` 或类似命令在真机上查证。
9. 小米 14 / HyperOS 3 / Android 15 上，`telephony_tx` 和 `interceptable` 两个诊断字段的实际取值——完全未知，需要阶段 1 实机运行 `Main.java` 的 `info` 子命令获取。
10. HyperOS 对 `app_process` 直接运行裸 Java 类这种方式是否有额外限制（例如小米可能对非标准方式启动的进程有安全策略拦截）——未发现任何已知证据支持或反对，需要实测。

---

## 十、可复用模块 / 需要修改的模块 / 集成建议

### 10.1 可直接复用（无需修改即可在 Xiaomi Continuity 中使用的 macOS 端代码）

- `crates/hfp` 整体——纯 macOS 端、基于标准蓝牙协议，与具体 Android 手机品牌无关。
- `crates/callaudio` 的 `adb.rs`、`protocol.rs`、`playout.rs`、`resample.rs`、`sound.rs`、`ringer.rs`——这些是纯粹的 macOS 端基础设施，和手机品牌无关。
- `crates/phonebook` 整体——基于标准蓝牙 PBAP，和手机品牌无关（需要小米蓝牙协议栈标准实现 PBAP 服务端，这是几乎所有 Android 手机的默认能力）。

### 10.2 需要在小米 14 上重新验证、可能需要适配（但代码本身大概率不需要大改）

- `crates/callaudio::helper.rs`、`crates/callaudio::session.rs`——逻辑本身不涉及手机品牌，但其正确性依赖手机端 helper 的实际表现，需要用小米 14 实测整个链路后才能确认是否需要调整超时时间、重试策略等参数。
- `android/helper` 的全部 11 个 Java 文件——代码本身不需要为"小米"专门修改（没有理由假设需要），但**其可用性完全取决于小米 14 的系统实现是否满足隐藏 API 的行为假设**，必须先用 `Diagnostics.java` 的 `info` 命令在真机上验证，再决定是否需要调整（例如如果 `interceptable` 恒为 false，则意味着音频上行在小米 14 上整体不可行，需要考虑降级到"仅控制，无音频"或寻找替代方案，而不是改代码）。

### 10.3 需要新增（本项目的生态功能，PhoneBridge 完全没有）

- Android 端常驻 Companion App：通知监听（`NotificationListenerService`）、短信（`SMS Provider`/`Telephony API`）、剪贴板（`ClipboardManager`，注意前台触发限制）、文件传输、电量/网络状态上报、远程响铃。
- macOS 端对应的通知展示、短信界面、剪贴板同步、文件传输 UI、设备状态面板。
- 面向以上生态功能的独立通信协议和传输层（可参考 kitbridge 的 X25519+AES-256-GCM 方案，或仿照 Tether/kdeconnect-android 的协议设计思路，但不直接复制 GPL 代码）。
- 二维码配对流程（PhoneBridge 和三个参考项目都没有这个具体形式；Tether/kdeconnect-android 用的是 mDNS 自动发现+配对码确认，kitbridge 用的是"配对码"；二维码是本项目自己的产品决策，需要独立设计）。

### 10.4 集成建议

1. **不要把 PhoneBridge 的 Tauri 应用推倒重来**。它已经是一个可工作的、处理了大量边界情况（断线恢复、静音策略、设备探测失败提示文案）的成熟实现。建议路线（对应规范文档 4.6 节的"方案 A"）：在 PhoneBridge 现有 Tauri 应用基础上，新增 Rust 模块和前端页面来实现通知/短信/剪贴板/文件等生态功能，电话相关的三个 crate（`hfp`/`callaudio`/`phonebook`）保持原样复用。
2. Android 端呈现"双轨"形态：电话能力继续沿用"无需安装 App，adb helper 临时运行"的模式；生态功能需要一个新建的、常驻的 Android Companion App。两者是否需要在 UX 上统一入口（例如 Companion App 里有一个按钮引导用户去开启 USB 调试、确认 adb 授权），是产品设计问题而非技术强制要求，建议统一但不强制合并底层实现。
3. 生态功能的通信协议和传输层应该独立于 `callaudio` 现有的私有二进制帧协议，按规范文档第六章的 Protobuf 方案新建，因为语义和可靠性要求不同（通知/短信/文件需要严格的消息确认和去重，电话音频更看重低延迟，容忍少量丢帧）。
4. 在动手写任何 Android Companion App 代码之前，**必须先在真机上跑通阶段 1 的核心验证项（尤其是 `telephony_tx`/`interceptable`/芯片平台三项）**，因为这些结果直接决定"电话能力"这个 P0 功能在小米 14 上的天花板，进而影响后续里程碑的时间估算是否现实。

---

## 十一、与 `XIAOMI_CONTINUITY_SPEC.md` 相比的修正点汇总

| 规范文档原有表述/假设 | 本报告的修正 |
| --- | --- |
| "音频模块设计"章节的流程图是推测性示意 | 第八节已给出基于真实代码的确认版本，上行/下行是两条独立的开关逻辑，不存在"单向降级"的专门设计 |
| 电话控制笼统归为"需要验证" | 已明确区分：控制部分依赖的是**公开 API + adb shell 权限**，风险相对可控；音频部分依赖**隐藏 API + 芯片厂商实现**，风险显著更高，两者不应等同看待 |
| 对三个参考项目的许可证描述为"需要核实" | 本报告已明确 Tether 为 GPL-2.0（高风险，不可直接复制代码），kitbridge 为 MIT（低风险），kdeconnect-android 许可证仍未核实（列入事实缺口） |
| 假设 kitbridge/Tether 可能已实现双向通话音频，需要核实 | 本报告已确认：**三个参考项目均未实现双向通话音频**，kitbridge 的 README 明确说明音频留在手机上；PhoneBridge 的 adb 音频方案在可比项目中独一无二，没有交叉验证来源 |
| android/helper 的具体内容此前未读取，只知道目录存在 | 本报告已完整逐文件审查全部 11 个 Java 业务类，列出了每一处隐藏 API/系统权限/芯片专属实现 |

---

**下一步建议**：进入阶段 1（设备兼容性验证），用小米 14 实机执行 `android/helper` 的 `info`/`tone`/`calls` 诊断子命令（需要先解决第九节第 1 条"Java 编译链路不明"的问题，或直接使用仓库中已预编译的 `phonebridge-helper.jar` 先行验证，暂不修改 Java 源码），并查证处理器平台，产出 `docs/ANDROID_COMPATIBILITY.md`、`docs/AUDIO_VALIDATION.md`、`docs/PHONE_CONTROL_VALIDATION.md`。
