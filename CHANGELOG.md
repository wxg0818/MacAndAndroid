# 更新日志 (Changelog)

本文档记录 `MacAndAndroid` 双端（macOS `MacToAndroid` + Android `AndroidToMac`）自 `v0.0.1` 以来的所有重要变更。

---

## [v0.0.4] - 2026-12-31（对比 `v0.0.3`）

> 全面加固**双端离线态同步与局域网跨网段自动重发现**能力，优化蓝牙 RFCOMM 建连稳定性与通道一致性，并新增 macOS 流体液滴切换动效与短信验证码一键复制体验。

### 电脑端（macOS · `MacToAndroid`）

#### 新增 (Added)
- **流体液滴高亮动效（Fluid Droplet Pill）**：新增 `FluidDropletSelection` 动效组件，为左侧导航栏与设置页分段选择器提供弹簧滑行与液滴弹性拉伸高亮体验。
- **短信卡片直接一键复制验证码**：在 `ReceivedNotificationItem` 抽离通用验证码提取能力，短信列表卡片内直接提供「复制验证码」按钮，点击后复制并自动标为已读。
- **手动「全部已读」操作与扩展角标**：在「短信」与「通知」页面顶部新增「全部已读」按钮；侧边栏补齐来电中、进行中文件传输、待确认配对三类实时角标。

#### 优化 (Optimized)
- **已读/未读交互与视觉层次**：移除切换 Tab 即自动全量清红点的行为，改为查看单条、复制验证码或点击「全部已读」才标已读；未读卡片增加主题色微底色与加粗正文，已读自动淡化。
- **全端四态占位文案统一**：清理旧版 `"待接入"` / `"电量待接入"` 占位词，首页设备卡、设备状态圆环、蓝牙状态、设备管理页与高级诊断页统一区分「在线有值 / 在线获取中 / 已离线 / 待连接」四态；精简首页快捷入口卡片副标题与角标。

#### 修复 (Fixed)
- **离线后残留「100% 充电中」与过时实时状态**：`AppState` 新增 `markDeviceOffline` 统一收口心跳超时、活跃超时、蓝牙断开 3 条离线路径，离线时清空电量、充电中、蓝牙开关、RTT、丢包率与通知监听状态（保留历史活跃时间），并补齐蓝牙断开时的来电清理。
- **蓝牙模式息屏误判“假离线”**：RFCOMM 物理长连接保持打开时，不再因手机息屏导致的心跳延迟超过 75 秒误判离线。
- **蓝牙 RFCOMM 通道错配（`No sessions found`）**：固定使用高通道 `21` 规避 `bluetoothd` 僵尸 SDP 记录累积，并调整下线顺序为先移除 SDP 服务记录再注销监听。

---

### 手机端（Android · `AndroidToMac`）

#### 新增 (Added)
- **切 Wi-Fi / 失联自动 UDP 重发现**：`HeartbeatManager` 在单协程循环内串行集成 `UdpDiscovery`，切入新局域网跨网段时跳过旧 IP 直接重发现，网络未断但心跳连败 2 次时先判离线再带 30 秒冷却重发现，新 IP 经心跳校验通过后自动回写 `ConnectionStore`。
- **蓝牙连接过程支持手动「取消连接」**：新增 `BluetoothRfcommClient.startUserConnect` 与 `cancelConnect`，并在蓝牙连接舞台卡片提供「取消连接」按钮。

#### 优化 (Optimized)
- **蓝牙建连多策略与超时提速**：缩短单次 Socket 超时（12s/8s → 6s/6s/5s），新增并发 watchdog 强行 `close()` 打断阻塞 `socket.connect()`，补充 `fetchUuidsWithSdp()` 主动刷新 SDP 缓存及 Insecure RFCOMM 兜底。
- **局域网握手错误提示细化**：区分建连超时、拒绝连接（提醒确认 Mac 处于局域网 Wi-Fi 模式）与等待 Mac 点击「信任并允许」超时三类提示。
- **运行日志去噪**：保留系统噪声通知（如 `com.android.mms flags=96`）与保活文案过滤逻辑，将其拦截日志从 `AppLogger` 降级至 `Log.d`，不再刷屏 App 运行日志面板。

#### 修复 (Fixed)
- **回家切 Wi-Fi / 断网后仍假显示「已连接」**：修复 `HeartbeatManager` 中 `if (!canRun)` 反向判断逻辑、补齐 `NetworkCallback.onLost` 即时置离线，并将 `MainActivity.connectedAddress` 收口为由 `HeartbeatManager`（`isWifiOnline` + `activeWifiIp`）双向驱动的单一事实来源。
- **跨网段发送测试消息超时与本机 IP 缓存过时**：握手时改为实时读取本机 IPv4；测试消息发送失败后通过 `reportWifiSendFailure` 立即置离线并跳过旧 IP 触发重发现。
- **切页或锁屏中断蓝牙建连**：将蓝牙连接流程从 Compose `rememberCoroutineScope` 迁入全局常驻协程，避免界面重组或锁屏取消连接。
- **切模式时反向指令端口 `EADDRINUSE` 冲突**：`CommandReceiver` 引入生命周期锁与代际计数，等待旧监听彻底释放端口后再重新绑定。

---

## [v0.0.3] - 2026-12-25（对比 `v0.0.2`）

> 新增**经典蓝牙 RFCOMM（SPP）无网直连通道**与「局域网 Wi-Fi / 蓝牙直连」两档互斥连接模式，支持蓝牙通知/短信/来电/剪贴板同步与 20 MB 内压缩文件传输，并完善双端后台保活、通知未读态管理与日志导出能力。

### 电脑端（macOS · `MacToAndroid`）

#### 新增 (Added)
- **经典蓝牙 RFCOMM（SPP）常驻服务端**：接入 `IOBluetooth` 框架，新增 `BluetoothRfcommServer` 与流式二进制帧编解码器 `BluetoothFrameCodec`（5 字节头，支持 JSON / 文件头 / 文件分片 / 回执），实现自定义 UUID SDP 服务发布、MTU 分片串行异步写入队列、休眠唤醒恢复与退出前同步注销。
- **蓝牙文件接收与压缩加速**：支持经经典蓝牙接收 Android 发送的文件（单文件上限 20 MB），支持 zlib/Deflate 分片流式解压与 `.btpart` 原子落盘。
- **连接方式偏好与互斥启停**：在「设置」中新增「连接方式偏好」分段切换（`局域网 Wi-Fi` / `蓝牙直连`），切换时严格互斥启停局域网端口监听与蓝牙 RFCOMM 服务；蓝牙权限异常时提供一键跳转「蓝牙隐私设置」与「重试启动」。
- **通知/短信未读状态管理**：为通知与短信新增已读/未读追踪，切换至对应页面或打开详情自动标已读；侧边栏与首页 6 宫格角标改为精确未读数（超 99 显示 `99+`），通知列表新增未读蓝点标识。
- **运行日志一键复制与导出**：在「高级诊断」页新增「复制日志」与「导出日志（`.log.txt`）」功能，并补充蓝牙 RFCOMM 服务状态行、蓝牙 MAC 地址与最近心跳通道展示。

#### 优化 (Optimized)
- **统一业务消息分发架构**：新增 `MessageDispatcher` 抽离原 `MessageListener` 中的鉴权、握手、心跳、通知、短信、剪贴板与来电处理逻辑，供 TCP 与经典蓝牙共用；`PhoneCommandClient` 支持按连接模式经蓝牙下发剪贴板与来电控制指令。
- **跨通道信任凭证互通**：`TrustStore` 新增记录设备蓝牙 MAC 地址，Wi-Fi 与蓝牙共享设备信任关系与 `authToken` 免密重连。
- **侧边栏与菜单栏双模式反馈**：补充 `蓝牙模式` / `局域网模式` 状态徽标，蓝牙未就绪时在侧边栏底部展示红色告警并支持点击直达设置页。
- **蓝牙权限声明与稳定代码签名**：`Info.plist` 新增 `NSBluetoothAlwaysUsageDescription`；打包脚本优先选用本地/开发者代码签名证书（如 `MacToAndroid Local Dev`），降低重装后 macOS 蓝牙权限重置概率。

#### 修复 (Fixed)
- **来电悬浮横幅防卡死**：新增 60 秒无续报自动收起机制与设备离线自动清理，修复空号码场景下的来电人显示格式。

---

### 手机端（Android · `AndroidToMac`）

#### 新增 (Added)
- **经典蓝牙 RFCOMM（SPP）客户端**：新增 `BluetoothRfcommClient`、`BluetoothFrameCodec` 与全双工 `reqId` 请求-回包匹配机制，支持读取已配对设备 + 主动扫描附近设备、基于设备类型（CoD）与名称优先识别电脑/Mac、未配对设备一键拉起系统配对（`createBond`）并自动建连，以及持有 Token 时的断线指数退避自动重连。
- **蓝牙文件传输与智能压缩**：`FileTransferManager` 新增蓝牙通道发送用户自选文件（SAF）及开发诊断日志（单文件上限 20 MB），对非已压缩格式自动启用 RFC 1951 裸 Deflate 压缩加速。
- **统一传输路由与双模式切换**：新增 `TransportPreference`、`TransportRouter` 与 `CommandExecutor`，将通知、短信、来电、剪贴板、心跳及反向指令统一收口至路由层；设置页新增「连接方式偏好」卡片，实现 `局域网 Wi-Fi` / `蓝牙直连` 严格隔离，并在 `ConnectionStore` 中同步跨通道 `authToken`。
- **蓝牙前台保活与国产 ROM 省电直达**：新增 `connectedDevice` 类型前台服务 `BluetoothForegroundService` 防止息屏回收蓝牙 Socket；新增 `KeepAliveHelper` 与包可见性 `<queries>` 声明，支持设置页一键精准跳转小米（HyperOS/MIUI）、华为/荣耀、OPPO/一加、vivo/iQOO 省电策略与系统电池优化白名单。
- **蓝牙主舞台动效与设备卡片**：新增 `BluetoothUiCards` 与 `LuminousFlowRing` 浅色冰蓝 60 格刻度流光圆环加载动效，连接完成后以液面落差回弹过渡为已连接主卡；优先置顶电脑设备、折叠非电脑蓝牙设备，并内置配对诊断日志折叠面板。

#### 优化 (Optimized)
- **前台剪贴板监听与蓝牙补推**：在 `MainActivity` 注册前台 `OnPrimaryClipChangedListener`，适配 HyperOS / Android 14–15 焦点延迟增加 220ms 补读，并在蓝牙建连/重连成功后自动补推当前剪贴板。
- **多页面双模式适配**：顶栏状态、首页主舞台（蓝牙模式隐藏手动 IP 折叠卡）、文件互传页与开发日志一键发送全面适配蓝牙与局域网模式。

#### 修复 (Fixed)
- **来电结束状态识别增强**：`NotificationForwardService` 将来电通知追踪升级为多 Key 集合，并扩充“已取消 / 已挂断 / 通话结束 / 已拒绝 / 对方忙 / declined / call ended”等结束态关键词，减少来电横幅残留。
- **心跳鉴权失效清理**：`HeartbeatManager` 在蓝牙模式仅于已建连时发送心跳，收到 `unauthorized` 时主动清理失效 Token 并停止后台无效重连。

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
