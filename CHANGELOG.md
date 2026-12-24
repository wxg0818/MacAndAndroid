# 更新日志 (Changelog)

本文档记录 `MacAndAndroid` 双端（macOS `MacToAndroid` + Android `AndroidToMac`）自 `v0.0.1` 以来的所有重要变更。

---

## [v0.0.2] - 2026-12-24（对比 `v0.0.1`）

> 协议版本升级至 **v3**，新增反向指令通道 `TCP 38902`，实现心跳保活与设备状态同步、来电提醒与远程挂断/接听、双向剪贴板同步、短信正文直读与双端全新 UI 重构。

### 电脑端（macOS · `MacToAndroid`）

#### 新增 (Added)
- **菜单栏常驻与后台保活**：新增 `MenuBarExtra` 菜单栏图标与面板，关闭主窗口后应用及底层网络监听服务继续在后台常驻运行；菜单栏支持查看连接状态与电量、快速唤起主窗口、直达文件传输/通知/高级诊断或退出应用。
- **协议 v3 与反向指令客户端（TCP `38902`）**：新增 `PhoneCommandClient`，支持 Mac 主动向已信任手机下发 `clipboard_sync`、`call_action`（`reject` / `accept`）指令，具备 Token 鉴权、3 秒超时控制与端口不可达精准提示。
- **心跳保活与 3 态连接监测**：新增 `heartbeat` 处理与 `.unpaired` / `.connected` / `.offline` 三态状态机，实时展示手机电量、充电状态、蓝牙状态、连接方式（`wifi` / `usb` / `tailscale`）、RTT 延迟、丢包率与手机通知监听绑定状态；支持 15 秒周期巡检与系统休眠唤醒自动检测（超过 75 秒无心跳自动标为离线）。
- **双向剪贴板同步与心跳兜底**：新增 `ClipboardSyncService`，每 0.8 秒监听 `NSPasteboard` 变化并自动同步纯文本（上限 64 KB）到手机，采用 SHA-256 哈希防回环；支持自动同步开关、手动立即推送与 50 条历史记录；当手机 `38902` 暂不可达时自动入队并通过下一次心跳回包（`pendingClipboard`，TTL 300s）兜底同步。
- **来电提醒与远程挂断/接听**：接收手机 `call_event`（`ringing` / `offhook` / `idle`），支持应用内右上角悬浮来电横幅、macOS 系统来电通知（带「挂断」快捷按钮）、自动激活窗口提醒及最多 100 条来电历史记录。
- **应用内顶部浮动通知条**：收到新通知时弹出 5 秒自动消失的 `InAppNotificationBanner`（支持查看全文、一键复制、关闭），避免系统勿扰模式导致漏看。
- **自定义文件接收目录**：支持在「设置」中自定义接收路径、恢复默认目录，并在目录失效时自动回退。
- **全新模块化 UI 与设计体系**：新增 `DesignTokens`（自适应浅色/深色语义色板）、`GlassCard` 等基础组件，拆分并新增首页仪表盘（含 6 宫格快捷入口、近期动态、环形电量设备状态卡）、电话、短信、通知、文件、剪贴板、设备管理、设置与高级诊断 8 大独立功能页。

#### 优化 (Optimized)
- **单体视图架构重构**：移除原 867 行 `ContentView.swift`，按模块拆分为 `Theme/` 与 `Views/` 下 14 个视图文件；主窗口默认尺寸升级为 `960×640`（最小 `860×560`）。
- **侧边栏导航与角标重组**：由 4 项重组为 8 项产品化导航（首页 / 电话 / 短信 / 通知 / 文件 / 剪贴板 / 设备 / 设置），通知与短信支持未读数字角标（超过 99 显示 `99+`），底部新增可点击连接状态卡。
- **通知权限检测与降级兜底**：推送系统通知前实时检测 `UNUserNotificationCenter` 授权状态，未授权或投递失败时自动降级为 `osascript` 系统弹窗；通知页新增手机端监听未绑定警告条；点击短信通知自动跳转至「短信」专页。
- **默认接收目录规范化**：默认文件接收目录从 `~/Downloads/XiaomiContinuity` 统一调整为 `~/Downloads/MacToAndroid`。
- **内存上限保护**：限制运行日志最多 500 条、通知 200 条、文件传输记录 100 条、来电历史 100 条、剪贴板历史 50 条。

#### 修复 (Fixed)
- **TCP 消息通道防挂死与大包防护**：`MessageListener` 新增 15 秒读取超时自动断开与 64 KB 单行上限校验，修复半开连接泄漏与异常大包内存风险。
- **来电事件去重与信息合并**：针对手机来电先发空号码、1~2 秒后再补发联系人/号码的场景，15 秒内同一次响铃原地合并更新，避免重复弹窗与重复历史记录。
- **来电系统通知防覆盖**：采用 `incoming-call-<UUID>` 唯一通知 ID，避免系统合并覆盖导致漏提示。
- **文件拖拽解析健壮性**：兼容 `Data`、`URL`、`NSURL`、`String` 多种 `NSItemProvider` 回调类型并校验文件 URL。

---

### 手机端（Android · `AndroidToMac`）

#### 新增 (Added)
- **心跳保活与设备状态上报**：新增 `HeartbeatManager` 与 `DeviceStatusCollector`，仅在 Wi-Fi / VPN（`tailscale`）下静默保活（在线 25s 周期，失联 `10s -> 60s -> 120s -> 300s` 指数退避，20 槽滑动窗口统计 RTT 与丢包率），实时上报电量、充电、蓝牙、网络类型与通知监听绑定状态；注册网络恢复回调自动重连，并支持读取心跳回包中的 `pendingClipboard`。
- **反向指令服务（TCP `38902`）**：新增 `CommandReceiver` 常驻监听来自 Mac 的 `clipboard_sync` 与 `call_action` 指令，完成 Token 鉴权、异常退避重试并返回 `CommandAck`。
- **双向剪贴板同步（4 种触发方式）**：新增 `ClipboardSyncHelper`、`ClipboardQuickSyncActivity`、`ClipboardSyncTileService`，支持 SHA-256 防回环与 64 KB 限流。Android → Mac 支持：切回 App 自动静默同步、系统控制中心快捷磁贴「发剪贴板到 Mac」、系统分享菜单「发送到 Mac 剪贴板」、以及 App 内一键同步按钮。
- **来电状态转发与双通道挂断/接听**：新增 `CallStateReceiver` 监听来电状态并可选匹配联系人姓名（`READ_CONTACTS`）；`NotificationForwardService` 双通道兜底识别系统来电通知并缓存「挂断 / 接听」`PendingIntent`，执行远程 `call_action` 时优先调用 `TelecomManager`，未授权或失败时自动降级触发缓存通知动作。
- **短信正文直读与收件箱反查兜底**：新增 `SmsForwardReceiver` 监听 `SMS_RECEIVED` 并合并长短信分段直传验证码与正文；通知通道检测到脱敏占位文案（如 `有新信息`）时自动延迟 350ms 反查 `content://sms/inbox` 补全正文。
- **全新浅色设计系统与雷达环绕扫描舞台**：新增 `ContinuityTheme` 统一视觉规范，以及 `RadarOrbitStage` 中心流体光球 + 同心虚线轨道 + 4 象限悬浮 Mac 节点（纯 Canvas 绘制），支持点击即连。
- **开发模式本地日志与一键发 Mac 诊断**：新增 `AppLogger`（仅 Debug 构建启用，Release 自动关闭），支持 512 KB 滚动日志持久化、设置页实时查看/复制/导出，以及复用 `TCP 38901` 一键发送日志文件到 Mac 排查。
- **正式包名与 Release 签名支持**：`applicationId` 规范为 `com.mactoandroid.companion`，新增 `android/keystore.properties.example` 与 `signingConfigs.release` 自动读取配置。

#### 优化 (Optimized)
- **底部导航与首页体验重构**：底部 3 Tab 重构为「首页 / 互传 / 设置」；统一浅色背景（`#F4F7FC`）与深色状态栏图标；首页引入品牌蓝渐变已连接卡片、**2×2 跨设备协同能力总览网格**（通知同步 / 短信直读 / 来电管理 / 剪贴板），并将手动输入 IP / Tailscale 与测试消息面板默认折叠。
- **友好设备名称展示**：优先读取系统设备名与蓝牙名，避免直接暴露内部机型代号（如 `23127PN0CC`）。
- **通知正文分级解析**：按完整度降序提取 `EXTRA_MESSAGES` → `EXTRA_TEXT_LINES` → `EXTRA_BIG_TEXT` → `EXTRA_TEXT` → `EXTRA_SUB_TEXT`，提升聊天/聚合类通知正文还原度。
- **文件接收目录与设备排序**：默认接收路径统一改为 `Download/AndroidToMac/`；局域网扫描结果自动将上次记忆的 Mac 置顶至雷达第 1 象限。

#### 修复 (Fixed)
- **HyperOS / MIUI 覆盖安装后通知监听“假授权未绑定”自愈**：新增 `listenerConnected` 状态监测与 `ON_RESUME` 二段自愈机制（先温和 `requestSystemRebind`，2.5 秒仍未绑定则触发 `PackageManager` 切换强制重绑 `forceRebind`），并在设置页提供手动重绑按钮。
- **Android 15 / HyperOS 短信脱敏与重复转发去重**：建立 6 秒短信直读标记窗口与 5 秒指纹去重（`pkg|title|body`）及 `lastForwardedInboxSmsId` 记录，彻底解决双通道重复推送问题。
- **系统前台保活噪声过滤**：过滤 `FLAG_GROUP_SUMMARY`、`FLAG_FOREGROUND_SERVICE`、`CATEGORY_SERVICE/PROGRESS/TRANSPORT` 以及“正在后台运行”“点按即可了解详情或停止应用”等噪声通知。
- **来电事件防重与状态纠偏**：2.5 秒同状态防重、允许空号码后补发真实号码、来电通知移除时自动补发 `idle` 并将未接来电从响铃态剥离。
- **Android 10+ 后台剪贴板读取限制绕过**：通过快捷磁贴拉起透明 `ClipboardQuickSyncActivity`，在窗口获焦瞬间完成剪贴板读取与推送后自动退出。

---

### 工程、脚本与配置

#### 新增 (Added)
- 新增 `scripts/sign-mi-adv-empty-apk.sh`：读取 `android/keystore.properties` 对小米开发者平台（ADV）验证空包进行 `apksigner` 签名与校验。
- `.gitignore` 新增忽略 `android/keystore.properties`、`*.jks`、`*.keystore`，保护正式签名密钥安全。

#### 优化 (Optimized)
- `scripts/build-all.sh` 新增 `--release` 参数：支持一键输出正式签名包 `AndroidToMac-<VERSION>-release.apk`（默认输出 Debug 包 `AndroidToMac-<VERSION>.apk`）。

---

## [v0.0.1] - 初始版本

- 局域网 UDP `38899` 设备发现与 6 位核对码首次配对确认（协议 v2、`authToken` 鉴权）。
- Android → Mac 通知转发（TCP `38900`）与验证码提取复制。
- 双端局域网文件流式直传（TCP `38901`，`.part` 临时文件原子落盘）。
- 双端统一 `VERSION` 版本号管理与 `./scripts/build-all.sh` 一键构建脚本。
