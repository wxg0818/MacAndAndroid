# 双端协议扩展与待实现功能规划

本文档整理了在当前架构（SwiftUI macOS 客户端 + Kotlin Android 伴侣端）下**尚未实现、但技术上可行**的功能清单、双端协议扩展方向及平台限制说明，供后续迭代开发参考。

---

## 一、当前协议现状

当前双端协议定义位于：
- macOS：`macos/Sources/XiaomiContinuityDesktop/Models/Protocol.swift`
- Android：`android/app/src/main/java/com/xiaomicontinuity/companion/protocol/Protocol.kt`

现有能力与端口：
- **UDP `38899`**：局域网广播发现（Android 广播 `XIAOMI_CONTINUITY_DISCOVER`，Mac 回应 `XIAOMI_CONTINUITY_HERE:<MacName>`）
- **TCP `38900`**：握手配对（`handshake`）与消息/通知推送（`chat` / `notification`），当前为 **Android → Mac 单向短连接**
- **TCP `38901`**：双向流式文件传输（Mac 与 Android 均监听）
- **协议版本**：`protocolVersion = 2`（支持首次 6 位核对码配对、已信任设备 `authToken` 免密重连与鉴权）

---

## 二、待实现功能清单与技术方案

| 序号 | 功能项 | 可行性 | 涉及端 | 核心改动点 |
| :---: | :--- | :---: | :--- | :--- |
| 1 | 手机电量 / 充电 / Wi-Fi / 蓝牙状态 | 高 | 双端 | 新增 `device_status` 状态上报协议 |
| 2 | 高级诊断（延迟 / 心跳 / 丢包率 / 连接错误） | 高 | 双端 | 新增轻量 `ping` / `pong` 心跳包与错误记录 |
| 3 | 短信发送与历史会话查看 | 中～高 | 双端 | 补齐 Mac → Android 反向指令通道与 `SEND_SMS` 权限 |
| 4 | Tailscale 跨网直连 | 高 | 双端 | 支持手动配置/保存 `100.x.y.z` 地址，跳过 UDP 广播直连 |
| 5 | USB 连接方式 | 中 | 双端 | 通过 `adb reverse` / `adb forward` 转发 38900 / 38901 端口 |
| 6 | 剪贴板同步 | 受限（单向易、双向难） | 双端 | Mac → Android 自动推送；Android → Mac 受 Android 10+ 后台限制 |

---

## 三、分项设计说明

### 1. 设备状态上报（电量 / 充电状态 / Wi-Fi / 蓝牙）

- **现状**：握手包与通知包中未携带手机硬件与连接状态。
- **Android 端实现**：
  - 电量与充电状态：通过 `BatteryManager` / `Intent.ACTION_BATTERY_CHANGED` 读取电量百分比与充电状态。
  - 网络状态：通过 `ConnectivityManager` 判断当前为 Wi-Fi / 蜂窝 / VPN（Tailscale）。
  - 蓝牙状态：通过 `BluetoothManager` / `BluetoothAdapter` 读取开关与已连接状态（Android 12+ 需注意 `BLUETOOTH_CONNECT` 权限，仅读开关状态可降级处理）。
- **协议扩展**：
  - 在 `handshake` 中附带初始设备快照，并新增 `type: "device_status"` 消息定时或状态变化时上报。
  - 建议字段：`batteryLevel`（0–100）、`isCharging`、`networkType`（`wifi` / `usb` / `tailscale`）、`wifiSsid`（可选）、`bluetoothEnabled`、`reportedAtMillis`。
- **macOS 端实现**：
  - 在 `AppState` 中新增 `DeviceStatus` 模型，绑定至首页右上角设备卡片与右下角「设备状态」卡片。

### 2. 高级诊断（延迟 / 心跳时间 / 丢包率 / 最近连接错误）

- **现状**：当前为短连接（发完即断），无法感知实时在线状态、延迟或丢包；错误信息仅写入文本日志 `AppLog`。
- **协议扩展**：
  - 新增轻量 `type: "ping"` / `type: "pong"` 心跳包（例如每 15–30 秒一次，携带 `seq` 与发送时间戳 `sentAtMillis`）。
  - 根据回包计算 **RTT 网络延迟**，根据滑动窗口（如最近 20 次心跳）统计 **丢包率**，并在连续超时后将设备状态切换为「离线 / 未响应」。
- **macOS 端实现**：
  - 在 `AppState` 中新增诊断状态字段：`lastHeartbeatAt`、`rttMs`、`packetLossRate`、`transportMode`、`lastConnectionError`（含错误时间与原因）。
  - 在「设置 → 高级诊断」页面统一展示端口监听状态、网络指标与运行日志。

### 3. 短信发送与历史会话查看

- **现状**：
  - Android 端 `AndroidManifest.xml` 已声明 `RECEIVE_SMS` 和 `READ_SMS`，并通过 `SmsForwardReceiver` 与 `NotificationForwardService` 实现了新短信转发到 Mac。
  - 尚未实现短信历史会话拉取，也未实现 Mac 端回复/发送短信。
- **核心前置（反向指令通道）**：
  - 目前消息通道仅为 Android → Mac 单向短连接。要支持 Mac 主动发指令给手机（发短信、拉会话、推剪贴板），需二选一：
    1. **双端对称监听**：Android 端也监听消息 TCP 端口（类似文件传输端口 `38901` 的做法），Mac 主动连手机下发鉴权指令；
    2. **升级为长连接会话**：Android 主动连 Mac 保持长连接（带心跳），双向复用同一条 TCP 通道（对 NAT / Tailscale / 手机后台保活更友好）。
- **Android 端实现**：
  - 新增 `SEND_SMS` 运行时权限，调用 `SmsManager` 发送短信，并通过 `content://sms` 查询最近会话与消息记录。
  - **HyperOS / MIUI 限制**：小米系统对「通知类短信」读取和后台发送短信有独立权限开关，需要在手机端引导用户手动开启。
- **协议扩展**：
  - `sms_list_request` / `sms_list_response`（拉取会话/消息列表）
  - `sms_send_request` / `sms_send_result`（下发发送请求并回传发送状态）

### 4. Tailscale 跨网直连

- **现状**：仅支持同局域网 Wi-Fi 下的 UDP 广播发现。
- **原因与限制**：Tailscale 虚拟网卡不转发局域网 UDP 广播，因此自动发现不会生效，但 TCP 点对点通信天然可用。
- **双端实现**：
  - 允许用户在 Android 端（或 Mac 端）手动输入/保存对端的 Tailscale IP（`100.x.y.z`）或 MagicDNS 主机名。
  - 跳过 UDP `38899` 发现流程，直接使用 TCP `38900` 发起握手配对（沿用现有 6 位核对码与 `authToken` 鉴权）及 `38901` 文件传输。
  - 连接方式字段标记为 `tailscale`，供首页设备卡片和高级诊断区分显示。

### 5. USB 连接方式

- **现状**：尚未支持有线连接。
- **技术方案**：
  - 通过 Android 调试桥端口转发实现，无需重写业务协议：
    - `adb reverse tcp:38900 tcp:38900`（手机访问 `127.0.0.1:38900` 映射到 Mac）
    - `adb reverse tcp:38901 tcp:38901` 与 `adb forward tcp:38901 tcp:38901`（双向文件传输）
- **实现难点与注意事项**：
  - 需要用户开启手机「USB 调试」，且 Mac 端需要检测本机 `adb` 或内置 `adb` 二进制并监听 USB 设备插拔。
  - 工程复杂度与环境依赖高于 Wi-Fi 和 Tailscale，建议排在后期实现。

### 6. 剪贴板同步

- **现状**：仅在 Mac 通知详情中支持手动复制到本地剪贴板，尚未实现跨设备剪贴板同步。
- **Mac → Android（可行性高）**：
  - Mac 端定时检测 `NSPasteboard.general.changeCount` 变化，提取文本内容并通过反向通道推送到 Android，Android 端写入 `ClipboardManager`。
- **Android → Mac（受系统严格限制）**：
  - **Android 10+ 限制**：系统禁止后台应用读取剪贴板，普通权限下**无法实现真正的后台静默自动同步**。
  - **可行替代方案**：
    1. **前台自动同步**：仅当伴侣 App 处于前台获得焦点时读取并推送；
    2. **手动快捷推送**：通过常驻通知栏按钮、快捷设置磁贴（Quick Settings Tile）或「分享到 Mac」菜单触发一次同步；
    3. **防循环去重**：同步包需携带 `originDeviceId` 与内容哈希/时间戳，避免 A → B → A 死循环。

---

## 四、建议实施顺序

1. **阶段一（基础状态与诊断闭环）**：设备状态上报（电量 / 网络 / 蓝牙） + 心跳机制（RTT / 丢包率 / 在线检测 / 最近错误）。
2. **阶段二（反向指令通道与高频能力）**：建立 Mac → Android 反向指令通道（优先考虑长连接） → 短信发送与历史查询 → 剪贴板同步（Mac 自动推 + Android 前台/快捷推）。
3. **阶段三（多连接方式扩展）**：Tailscale 固定 IP 直连 → USB（`adb` 端口转发）。

> 协议演进建议：上述扩展可作为 `protocolVersion = 3` 推出，保留对现有 v2 握手的向后兼容，并通过 `HandshakeResponse.capabilities` 协商双方已启用的能力集合（例如 `["message", "notification", "file", "device_status", "heartbeat", "sms_send", "clipboard"]`）。
