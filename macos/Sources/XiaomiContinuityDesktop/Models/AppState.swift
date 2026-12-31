import AppKit
import Foundation
import Combine

enum SidebarTab: String, CaseIterable, Identifiable {
    case home = "首页"
    case phone = "电话"
    case messages = "短信"
    case notifications = "通知"
    case files = "文件"
    case clipboard = "剪贴板"
    case devices = "设备"
    case settings = "设置"

    var id: String { rawValue }

    var systemImage: String {
        switch self {
        case .home: return "house.fill"
        case .phone: return "phone"
        case .messages: return "message"
        case .notifications: return "bell"
        case .files: return "folder"
        case .clipboard: return "doc.on.clipboard"
        case .devices: return "iphone"
        case .settings: return "gearshape"
        }
    }

    var isPlanned: Bool {
        false
    }
}

enum SettingsSubTab: String, CaseIterable, Identifiable {
    case general = "常规设置"
    case diagnostics = "高级诊断"

    var id: String { rawValue }
}

enum DeviceConnectionStatus: Equatable {
    case unpaired
    case connected
    case offline
}

enum ConnectionTransportType: String {
    case none = "未连接"
    case wifi = "Wi-Fi"
    case usb = "USB"
    case tailscale = "Tailscale"
    case bluetooth = "蓝牙"

    var systemImage: String {
        switch self {
        case .none: return "wifi.slash"
        case .wifi: return "wifi"
        case .usb: return "cable.connector"
        case .tailscale: return "network"
        case .bluetooth: return "dot.radiowaves.left.and.right"
        }
    }
}

enum TransportPreferenceMode: String, CaseIterable, Identifiable {
    case wifiOnly = "wifi_only"
    case bluetoothOnly = "bluetooth_only"

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .wifiOnly: return "局域网 Wi-Fi"
        case .bluetoothOnly: return "蓝牙直连"
        }
    }

    var detailText: String {
        switch self {
        case .wifiOnly: return "仅监听局域网端口（UDP 38899 / TCP 38900-38901），关闭蓝牙服务"
        case .bluetoothOnly: return "仅监听经典蓝牙 RFCOMM，关闭局域网发现与 TCP 监听"
        }
    }
}

struct ReceivedNotificationItem: Identifiable, Equatable {
    let id: UUID
    let fromDevice: String
    let appName: String?
    let title: String?
    let text: String
    let receivedAt: Date
    var isRead: Bool

    init(
        id: UUID = UUID(),
        fromDevice: String,
        appName: String? = nil,
        title: String? = nil,
        text: String,
        receivedAt: Date = Date(),
        isRead: Bool = false
    ) {
        self.id = id
        self.fromDevice = fromDevice
        self.appName = appName
        self.title = title
        self.text = text
        self.receivedAt = receivedAt
        self.isRead = isRead
    }

    var isSms: Bool {
        guard let appName else { return false }
        let lower = appName.lowercased()
        return appName == "短信" || lower.contains("sms") || lower.contains("message")
    }

    var detectedVerificationCode: String? {
        let pattern = #"(?<!\d)(\d{4,8})(?!\d)"#
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return nil }
        let range = NSRange(text.startIndex..<text.endIndex, in: text)
        guard let match = regex.firstMatch(in: text, options: [], range: range),
              let codeRange = Range(match.range(at: 1), in: text) else {
            return nil
        }
        return String(text[codeRange])
    }

    var displayTitle: String {
        if let app = appName, !app.isEmpty, let title, !title.isEmpty {
            return "【\(app)】\(title)"
        }
        if let app = appName, !app.isEmpty {
            return "【\(app)】来自 \(fromDevice)"
        }
        if let title, !title.isEmpty {
            return title
        }
        return "来自 \(fromDevice)"
    }
}

enum NotificationAuthStatus: Equatable {
    case unknown
    case authorized
    case denied
    case notDetermined
    case fallbackCli
}

enum TransferDirection {
    case incoming
    case outgoing
}

enum TransferStatus: Equatable {
    case inProgress
    case completed
    case failed(String)
}

struct FileTransferItem: Identifiable {
    let id: UUID
    let direction: TransferDirection
    let peerDevice: String
    let fileName: String
    let totalBytes: Int64
    var transferredBytes: Int64
    var status: TransferStatus
    var localURL: URL?
    let timestamp: Date

    var progress: Double {
        guard totalBytes > 0 else { return status == .completed ? 1.0 : 0.0 }
        return min(1.0, max(0.0, Double(transferredBytes) / Double(totalBytes)))
    }
}

struct ClipboardHistoryItem: Identifiable {
    let id: UUID
    let direction: TransferDirection
    let fromDevice: String
    let text: String
    let timestamp: Date

    init(
        id: UUID = UUID(),
        direction: TransferDirection,
        fromDevice: String,
        text: String,
        timestamp: Date = Date()
    ) {
        self.id = id
        self.direction = direction
        self.fromDevice = fromDevice
        self.text = text
        self.timestamp = timestamp
    }
}

struct CallRecordItem: Identifiable {
    let id: UUID
    let fromDevice: String
    let phoneNumber: String
    let contactName: String?
    var state: String // "ringing" | "offhook" | "idle" | "rejected"
    let timestamp: Date

    init(
        id: UUID = UUID(),
        fromDevice: String,
        phoneNumber: String,
        contactName: String? = nil,
        state: String,
        timestamp: Date = Date()
    ) {
        self.id = id
        self.fromDevice = fromDevice
        self.phoneNumber = phoneNumber
        self.contactName = contactName
        self.state = state
        self.timestamp = timestamp
    }

    var displayCaller: String {
        if let name = contactName, !name.isEmpty {
            return phoneNumber.isEmpty ? name : "\(name)（\(phoneNumber)）"
        }
        return phoneNumber.isEmpty ? "未知来电" : phoneNumber
    }
}

struct RecentActivityItem: Identifiable {
    enum Kind {
        case call
        case sms
        case notification
        case fileIncoming
        case fileOutgoing
    }

    let id: String
    let kind: Kind
    let title: String
    let subtitle: String
    let timestamp: Date
    let targetTab: SidebarTab
    let notificationRef: ReceivedNotificationItem?
}

final class AppState: ObservableObject {
    static let shared = AppState()

    @Published var discoveryReady: Bool = false
    @Published var messageReady: Bool = false
    @Published var fileServerReady: Bool = false
    @Published var bluetoothServerReady: Bool = false
    @Published var bluetoothConnected: Bool = false
    @Published var bluetoothServerError: String? = nil
    @Published var lastPeerBluetoothAddress: String? = nil
    @Published var preferredTransportMode: TransportPreferenceMode = {
        let raw = UserDefaults.standard.string(forKey: "com.xiaomicontinuity.transportMode.v1") ?? "wifi_only"
        // 兼容旧版 "auto" 配置，统一迁移为局域网模式
        return TransportPreferenceMode(rawValue: raw) ?? .wifiOnly
    }() {
        didSet {
            UserDefaults.standard.set(preferredTransportMode.rawValue, forKey: "com.xiaomicontinuity.transportMode.v1")
            applyTransportMode(preferredTransportMode)
        }
    }

    /// 严格按当前连接模式互斥启停局域网服务与蓝牙 RFCOMM 服务。
    func applyTransportMode(_ mode: TransportPreferenceMode) {
        switch mode {
        case .wifiOnly:
            BluetoothRfcommServer.shared.stop()
            DiscoveryResponder.shared.start()
            MessageListener.shared.start()
            FileTransferService.shared.start()
        case .bluetoothOnly:
            DiscoveryResponder.shared.stop()
            MessageListener.shared.stop()
            FileTransferService.shared.stop()
            BluetoothRfcommServer.shared.start()
        }
    }
    @Published var menuBarReady: Bool = true
    @Published var lastConnectedDevice: String? = nil
    @Published var lastPeerHost: String? = nil
    @Published var lastSeenAt: Date? = nil
    /// 握手成功后记下的手机信息；与 lastConnectedDevice/lastPeerHost 不同，
    /// 这个状态专门由握手协议设置，不依赖"用户发过一条测试消息"这个前提条件。
    @Published var handshakedPhoneName: String? = nil
    @Published var handshakedPhoneFilePort: Int? = nil
    @Published var selectedTab: SidebarTab = .home
    @Published var settingsSubTab: SettingsSubTab = .general
    @Published var activeNotificationDetail: ReceivedNotificationItem? = nil
    @Published var toastBanner: ReceivedNotificationItem? = nil
    @Published var notificationAuthStatus: NotificationAuthStatus = .unknown
    @Published var pendingPairing: PendingPairingRequest? = nil
    @Published var trustedDevices: [TrustedDevice] = TrustStore.shared.devices
    @Published var notifications: [ReceivedNotificationItem] = []
    @Published var fileTransfers: [FileTransferItem] = []
    @Published var clipboardHistory: [ClipboardHistoryItem] = []
    @Published var clipboardAutoSyncEnabled: Bool = {
        if UserDefaults.standard.object(forKey: "com.xiaomicontinuity.clipboardAutoSync.v1") == nil {
            return true
        }
        return UserDefaults.standard.bool(forKey: "com.xiaomicontinuity.clipboardAutoSync.v1")
    }() {
        didSet {
            UserDefaults.standard.set(clipboardAutoSyncEnabled, forKey: "com.xiaomicontinuity.clipboardAutoSync.v1")
        }
    }
    @Published var activeCall: CallRecordItem? = nil
    @Published var activeCallActionError: String? = nil
    @Published var callHistory: [CallRecordItem] = []
    @Published var receiveDirectoryPath: String = FileTransferService.shared.receiveDirectory.path
    @Published var isCustomReceiveDirectory: Bool = FileTransferService.shared.isUsingCustomReceiveDirectory

    // 心跳与设备状态字段（由 v3 心跳包实时更新）
    @Published var connectionStatus: DeviceConnectionStatus = .unpaired
    @Published var reportedTransport: ConnectionTransportType = .none
    @Published var now: Date = Date()
    @Published var batteryLevel: Int? = nil
    @Published var isCharging: Bool? = nil
    @Published var bluetoothEnabled: Bool? = nil
    @Published var rttMs: Int? = nil
    @Published var packetLossRate: Double? = nil
    @Published var lastHeartbeatAt: Date? = nil
    @Published var lastHeartbeatTransport: ConnectionTransportType = .none
    @Published var lastConnectionError: String? = nil
    @Published var phoneNotificationListenerBound: Bool? = nil
    @Published var hasPendingClipboardForPhone: Bool = false

    private let pendingClipboardLock = NSLock()
    private var pendingClipboardPayload: ClipboardSyncMessage? = nil
    private var pendingClipboardEnqueuedAt: Date? = nil
    private let pendingClipboardTTL: TimeInterval = 300

    let hostName: String = Host.current().localizedName ?? "Mac"
    private let maxNotifications = 200
    private let maxFileTransfers = 100
    private let maxClipboardHistory = 50
    private let maxCallHistory = 100
    private let heartbeatOfflineThreshold: TimeInterval = 75
    private let legacyIdleOfflineThreshold: TimeInterval = 300
    private let incomingCallAutoDismissSeconds: TimeInterval = 60
    private var toastDismissWorkItem: DispatchWorkItem? = nil
    private var activeCallTimeoutWorkItem: DispatchWorkItem? = nil
    private var presenceTimer: Timer? = nil
    private var wakeObserver: NSObjectProtocol? = nil

    private init() {
        startPresenceMonitoring()
    }

    var isDeviceConnected: Bool {
        connectionStatus == .connected
    }

    var activeChannelCount: Int {
        [discoveryReady, messageReady, fileServerReady].filter { $0 }.count
    }

    var connectionTransport: ConnectionTransportType {
        guard connectionStatus == .connected else { return .none }
        return reportedTransport == .none ? .wifi : reportedTransport
    }

    private func startPresenceMonitoring() {
        DispatchQueue.main.async {
            self.presenceTimer?.invalidate()
            self.presenceTimer = Timer.scheduledTimer(withTimeInterval: 15, repeats: true) { [weak self] _ in
                self?.refreshClockAndPresence()
            }
            self.wakeObserver = NSWorkspace.shared.notificationCenter.addObserver(
                forName: NSWorkspace.didWakeNotification,
                object: nil,
                queue: .main
            ) { [weak self] _ in
                self?.refreshClockAndPresence()
            }
        }
    }

    func refreshClockAndPresence() {
        let current = Date()
        self.now = current

        guard self.connectionStatus == .connected else { return }

        // 蓝牙模式使用全双工 RFCOMM 持久长连接：
        // 手机息屏后 CPU 休眠会导致定时心跳间隔超过 75s，但底层 RFCOMM 通道仍保持打开（通知/来电可随时到达）。
        // 真正断开时会由 rfcommChannelClosed 回调 setBluetoothState(connected: false) 立即置为离线，
        // 因此只要 RFCOMM 物理通道依然打开，不因息屏心跳延迟误判“假离线”。
        if self.preferredTransportMode == .bluetoothOnly,
           self.bluetoothConnected,
           BluetoothRfcommServer.shared.isConnected {
            return
        }

        if let lastHb = self.lastHeartbeatAt {
            if current.timeIntervalSince(lastHb) > heartbeatOfflineThreshold {
                self.markDeviceOffline(
                    reason: "设备离线",
                    logMessage: "设备已离线（超过 \(Int(heartbeatOfflineThreshold)) 秒未收到心跳）：\(self.lastConnectedDevice ?? "未知设备")"
                )
            }
        } else if let lastSeen = self.lastSeenAt {
            if current.timeIntervalSince(lastSeen) > legacyIdleOfflineThreshold {
                self.markDeviceOffline(
                    reason: "设备离线",
                    logMessage: "设备长时间未活跃（超过 \(Int(legacyIdleOfflineThreshold / 60)) 分钟），已切换为离线状态"
                )
            }
        }
    }

    /// 统一离线收口：切为 .offline，清空强时效遥测字段（保留 lastSeenAt/lastHeartbeatAt 等历史记录），
    /// 并清理进行中的来电状态与记录日志。
    private func markDeviceOffline(reason: String, logMessage: String? = nil) {
        self.connectionStatus = .offline
        self.batteryLevel = nil
        self.isCharging = nil
        self.bluetoothEnabled = nil
        self.rttMs = nil
        self.packetLossRate = nil
        self.phoneNotificationListenerBound = nil
        self.clearActiveCallDueToTimeoutOrOffline(reason: reason)
        if let logMessage {
            AppLog.shared.append(logMessage)
        }
    }

    var smsNotifications: [ReceivedNotificationItem] {
        notifications.filter { $0.isSms }
    }

    var unreadSmsCount: Int {
        notifications.reduce(0) { $0 + (($1.isSms && !$1.isRead) ? 1 : 0) }
    }

    /// 仅统计非短信的未读通知，避免同一条未读短信同时在「短信」和「通知」两个入口重复计入红点。
    var unreadNotificationCount: Int {
        notifications.reduce(0) { $0 + ((!$1.isSms && !$1.isRead) ? 1 : 0) }
    }

    var hasAnyUnreadNotification: Bool {
        notifications.contains { !$0.isRead }
    }

    var inProgressFileTransferCount: Int {
        fileTransfers.reduce(0) { $0 + ($1.status == .inProgress ? 1 : 0) }
    }

    func markSmsAsRead() {
        DispatchQueue.main.async {
            var changed = false
            for idx in self.notifications.indices where self.notifications[idx].isSms && !self.notifications[idx].isRead {
                self.notifications[idx].isRead = true
                changed = true
            }
            if changed {
                self.objectWillChange.send()
            }
        }
    }

    func markAllNotificationsAsRead() {
        DispatchQueue.main.async {
            var changed = false
            for idx in self.notifications.indices where !self.notifications[idx].isRead {
                self.notifications[idx].isRead = true
                changed = true
            }
            if changed {
                self.objectWillChange.send()
            }
        }
    }

    func markNotificationAsRead(_ id: UUID) {
        DispatchQueue.main.async {
            if let idx = self.notifications.firstIndex(where: { $0.id == id }), !self.notifications[idx].isRead {
                self.notifications[idx].isRead = true
            }
        }
    }

    var recentActivities: [RecentActivityItem] {
        var items: [RecentActivityItem] = []

        for c in callHistory.prefix(8) {
            let stateText: String
            switch c.state {
            case "ringing": stateText = "来电响铃"
            case "offhook": stateText = "已接听"
            case "rejected": stateText = "已挂断"
            default: stateText = "通话结束"
            }
            items.append(
                RecentActivityItem(
                    id: "call-\(c.id.uuidString)",
                    kind: .call,
                    title: "来电：\(c.displayCaller)",
                    subtitle: "\(stateText) · \(c.fromDevice)",
                    timestamp: c.timestamp,
                    targetTab: .phone,
                    notificationRef: nil
                )
            )
        }

        for n in notifications.prefix(12) {
            if n.isSms {
                let sender = (n.title?.isEmpty == false) ? n.title! : "新短信"
                items.append(
                    RecentActivityItem(
                        id: "sms-\(n.id.uuidString)",
                        kind: .sms,
                        title: "短信：\(sender)",
                        subtitle: n.text,
                        timestamp: n.receivedAt,
                        targetTab: .messages,
                        notificationRef: n
                    )
                )
            } else {
                items.append(
                    RecentActivityItem(
                        id: "notif-\(n.id.uuidString)",
                        kind: .notification,
                        title: n.displayTitle,
                        subtitle: n.text,
                        timestamp: n.receivedAt,
                        targetTab: .notifications,
                        notificationRef: n
                    )
                )
            }
        }

        for f in fileTransfers.prefix(12) {
            let prefix = f.direction == .incoming ? "接收文件" : "发送文件"
            items.append(
                RecentActivityItem(
                    id: "file-\(f.id.uuidString)",
                    kind: f.direction == .incoming ? .fileIncoming : .fileOutgoing,
                    title: "\(prefix)：\(f.fileName)",
                    subtitle: "\(f.peerDevice) · \(ByteCountFormatter.string(fromByteCount: f.totalBytes, countStyle: .file))",
                    timestamp: f.timestamp,
                    targetTab: .files,
                    notificationRef: nil
                )
            )
        }

        return items.sorted { $0.timestamp > $1.timestamp }
    }

    func setDiscoveryReady(_ ready: Bool) {
        DispatchQueue.main.async { self.discoveryReady = ready }
    }

    func setMessageReady(_ ready: Bool) {
        DispatchQueue.main.async { self.messageReady = ready }
    }

    func setFileServerReady(_ ready: Bool) {
        DispatchQueue.main.async { self.fileServerReady = ready }
    }

    func setBluetoothState(
        serverReady: Bool,
        connected: Bool,
        peerAddress: String?,
        error: String? = nil
    ) {
        DispatchQueue.main.async {
            self.bluetoothServerReady = serverReady
            self.bluetoothConnected = connected
            self.bluetoothServerError = serverReady ? nil : error
            if let peerAddress, !peerAddress.isEmpty {
                self.lastPeerBluetoothAddress = peerAddress
            }
            if !connected && self.reportedTransport == .bluetooth && self.connectionStatus == .connected {
                self.markDeviceOffline(
                    reason: "蓝牙连接已断开",
                    logMessage: "蓝牙 RFCOMM 已断开，设备已离线"
                )
            }
        }
    }

    func recordConnectionError(_ message: String) {
        DispatchQueue.main.async { self.lastConnectionError = message }
    }

    func markDevicePinged(peerHost: String?) {
        DispatchQueue.main.async {
            self.lastSeenAt = Date()
            if let peerHost, !peerHost.isEmpty {
                self.lastPeerHost = peerHost
            }
        }
    }

    /// 握手成功后调用：立即把顶部状态切到"已连接"，并把手机 IP 记为文件互传的默认目标，
    /// 不必像以前那样靠"发一条测试消息"才能触发识别。
    func recordHandshake(
        phoneName: String,
        phoneIp: String?,
        filePort: Int,
        transport: ConnectionTransportType = .wifi
    ) {
        DispatchQueue.main.async {
            let current = Date()
            self.handshakedPhoneName = phoneName
            self.handshakedPhoneFilePort = filePort
            self.lastConnectedDevice = phoneName
            if let phoneIp, !phoneIp.isEmpty {
                self.lastPeerHost = phoneIp
            }
            self.lastSeenAt = current
            self.now = current
            self.connectionStatus = .connected
            self.reportedTransport = transport
            self.lastConnectionError = nil
        }
    }

    func recordHeartbeat(
        _ request: HeartbeatRequest,
        peerHost: String?,
        peerBluetoothAddress: String? = nil,
        overrideTransport: ConnectionTransportType? = nil
    ) {
        DispatchQueue.main.async {
            let current = Date()
            let wasOfflineOrNew = (self.connectionStatus != .connected)
            let previousTransport = self.reportedTransport

            self.lastConnectedDevice = request.fromDevice
            if let peerHost, !peerHost.isEmpty {
                self.lastPeerHost = peerHost
            }
            if let peerBluetoothAddress, !peerBluetoothAddress.isEmpty {
                self.lastPeerBluetoothAddress = peerBluetoothAddress
            }
            self.lastHeartbeatAt = current
            self.lastSeenAt = current
            self.now = current
            self.connectionStatus = .connected
            self.lastConnectionError = nil

            if let battery = request.batteryLevel {
                self.batteryLevel = battery
            }
            if let charging = request.isCharging {
                self.isCharging = charging
            }
            if let bt = request.bluetoothEnabled {
                self.bluetoothEnabled = bt
            }
            if let rtt = request.lastRttMs {
                self.rttMs = rtt
            }
            if let loss = request.packetLossRate {
                self.packetLossRate = loss
            }
            if let bound = request.notificationListenerBound {
                self.phoneNotificationListenerBound = bound
            }

            let resolvedTransport: ConnectionTransportType
            if let overrideTransport {
                resolvedTransport = overrideTransport
            } else {
                switch request.networkType?.lowercased() {
                case "usb": resolvedTransport = .usb
                case "tailscale": resolvedTransport = .tailscale
                case "bluetooth": resolvedTransport = .bluetooth
                default: resolvedTransport = .wifi
                }
            }
            self.reportedTransport = resolvedTransport
            self.lastHeartbeatTransport = resolvedTransport

            let transportDetail: String
            switch resolvedTransport {
            case .bluetooth:
                if let addr = self.lastPeerBluetoothAddress, !addr.isEmpty {
                    transportDetail = "蓝牙 · \(addr)"
                } else {
                    transportDetail = "蓝牙"
                }
            case .wifi:
                if let host = peerHost, !host.isEmpty {
                    transportDetail = "局域网 Wi-Fi · \(host)"
                } else {
                    transportDetail = "局域网 Wi-Fi"
                }
            case .tailscale:
                if let host = peerHost, !host.isEmpty {
                    transportDetail = "Tailscale · \(host)"
                } else {
                    transportDetail = "Tailscale"
                }
            case .usb:
                transportDetail = "USB"
            case .none:
                transportDetail = "未知通道"
            }

            if wasOfflineOrNew {
                AppLog.shared.append("设备心跳已恢复在线：\(request.fromDevice)（\(transportDetail)）")
            } else if previousTransport != .none && previousTransport != resolvedTransport {
                AppLog.shared.append("设备心跳通道已切换：\(request.fromDevice)（\(previousTransport.rawValue) -> \(transportDetail)）")
            }
        }
    }

    @discardableResult
    func recordIncomingMessage(
        fromDevice: String,
        appName: String? = nil,
        title: String? = nil,
        text: String,
        peerHost: String?
    ) -> ReceivedNotificationItem {
        let item = ReceivedNotificationItem(
            fromDevice: fromDevice,
            appName: appName,
            title: title,
            text: text,
            receivedAt: Date()
        )
        DispatchQueue.main.async {
            let current = Date()
            self.lastConnectedDevice = fromDevice
            self.lastSeenAt = current
            self.now = current
            self.connectionStatus = .connected
            if let peerHost, !peerHost.isEmpty {
                self.lastPeerHost = peerHost
            }
            var storedItem = item
            let isViewingTargetTab = NSApplication.shared.isActive &&
                ((storedItem.isSms && self.selectedTab == .messages) || self.selectedTab == .notifications)
            if isViewingTargetTab {
                storedItem.isRead = true
            }
            self.notifications.insert(storedItem, at: 0)
            if self.notifications.count > self.maxNotifications {
                self.notifications.removeLast(self.notifications.count - self.maxNotifications)
            }
        }
        return item
    }

    func showToastBanner(_ item: ReceivedNotificationItem, duration: TimeInterval = 5.0) {
        DispatchQueue.main.async {
            self.toastDismissWorkItem?.cancel()
            self.toastBanner = item
            let work = DispatchWorkItem { [weak self] in
                if self?.toastBanner?.id == item.id {
                    self?.toastBanner = nil
                }
            }
            self.toastDismissWorkItem = work
            DispatchQueue.main.asyncAfter(deadline: .now() + duration, execute: work)
        }
    }

    func dismissToastBanner() {
        DispatchQueue.main.async {
            self.toastDismissWorkItem?.cancel()
            self.toastDismissWorkItem = nil
            self.toastBanner = nil
        }
    }

    func presentPairingRequest(_ request: PendingPairingRequest) {
        DispatchQueue.main.async {
            // 若已有未决请求，先温和拒绝旧请求
            self.pendingPairing?.resolve(approved: false, reason: "已被新的连接请求替代")
            self.pendingPairing = request
        }
    }

    func clearPendingPairing(matching id: UUID) {
        DispatchQueue.main.async {
            if self.pendingPairing?.id == id {
                self.pendingPairing = nil
            }
        }
    }

    func refreshTrustedDevices() {
        DispatchQueue.main.async {
            self.trustedDevices = TrustStore.shared.devices
        }
    }

    func revokeTrustedDevice(deviceId: String) {
        TrustStore.shared.revoke(deviceId: deviceId)
        refreshTrustedDevices()
        AppLog.shared.append("已移除信任设备：\(deviceId)")
    }

    func findNotification(idString: String?) -> ReceivedNotificationItem? {
        guard let idString, let uuid = UUID(uuidString: idString) else { return nil }
        return notifications.first(where: { $0.id == uuid })
    }

    func openNotificationDetail(_ item: ReceivedNotificationItem) {
        DispatchQueue.main.async {
            if let idx = self.notifications.firstIndex(where: { $0.id == item.id }) {
                self.notifications[idx].isRead = true
            }
            self.selectedTab = item.isSms ? .messages : .notifications
            self.activeNotificationDetail = item
        }
    }

    func openDiagnostics() {
        DispatchQueue.main.async {
            self.settingsSubTab = .diagnostics
            self.selectedTab = .settings
        }
    }

    func setNotificationAuthStatus(_ status: NotificationAuthStatus) {
        DispatchQueue.main.async {
            self.notificationAuthStatus = status
        }
    }

    func clearNotifications() {
        DispatchQueue.main.async { self.notifications.removeAll() }
    }

    func upsertFileTransfer(_ item: FileTransferItem) {
        DispatchQueue.main.async {
            if let idx = self.fileTransfers.firstIndex(where: { $0.id == item.id }) {
                self.fileTransfers[idx] = item
            } else {
                self.fileTransfers.insert(item, at: 0)
                if self.fileTransfers.count > self.maxFileTransfers {
                    self.fileTransfers.removeLast(self.fileTransfers.count - self.maxFileTransfers)
                }
            }
        }
    }

    func updateFileTransferProgress(id: UUID, transferredBytes: Int64) {
        DispatchQueue.main.async {
            if let idx = self.fileTransfers.firstIndex(where: { $0.id == id }) {
                self.fileTransfers[idx].transferredBytes = transferredBytes
            }
        }
    }

    func finishFileTransfer(id: UUID, status: TransferStatus, transferredBytes: Int64? = nil, localURL: URL? = nil) {
        DispatchQueue.main.async {
            if let idx = self.fileTransfers.firstIndex(where: { $0.id == id }) {
                if let transferredBytes {
                    self.fileTransfers[idx].transferredBytes = transferredBytes
                }
                if let localURL {
                    self.fileTransfers[idx].localURL = localURL
                }
                self.fileTransfers[idx].status = status
            }
        }
    }

    func clearFileTransfers() {
        DispatchQueue.main.async { self.fileTransfers.removeAll() }
    }

    func recordClipboardItem(text: String, direction: TransferDirection, fromDevice: String) {
        let item = ClipboardHistoryItem(direction: direction, fromDevice: fromDevice, text: text)
        DispatchQueue.main.async {
            self.clipboardHistory.insert(item, at: 0)
            if self.clipboardHistory.count > self.maxClipboardHistory {
                self.clipboardHistory.removeLast(self.clipboardHistory.count - self.maxClipboardHistory)
            }
        }
    }

    func clearClipboardHistory() {
        DispatchQueue.main.async { self.clipboardHistory.removeAll() }
    }

    func enqueuePendingClipboard(_ payload: ClipboardSyncMessage) {
        pendingClipboardLock.lock()
        pendingClipboardPayload = payload
        pendingClipboardEnqueuedAt = Date()
        pendingClipboardLock.unlock()
        DispatchQueue.main.async {
            self.hasPendingClipboardForPhone = true
        }
    }

    func consumePendingClipboard() -> ClipboardSyncMessage? {
        pendingClipboardLock.lock()
        defer { pendingClipboardLock.unlock() }
        guard let payload = pendingClipboardPayload,
              let enqueuedAt = pendingClipboardEnqueuedAt else {
            return nil
        }
        pendingClipboardPayload = nil
        pendingClipboardEnqueuedAt = nil
        DispatchQueue.main.async {
            self.hasPendingClipboardForPhone = false
        }
        if Date().timeIntervalSince(enqueuedAt) > pendingClipboardTTL {
            return nil
        }
        return payload
    }

    func recordCallEvent(_ msg: CallEventMessage, peerHost: String?) {
        DispatchQueue.main.async {
            let current = Date()
            self.lastConnectedDevice = msg.fromDevice
            self.lastSeenAt = current
            self.now = current
            self.connectionStatus = .connected
            if let peerHost, !peerHost.isEmpty {
                self.lastPeerHost = peerHost
            }

            let number = msg.phoneNumber?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            let name = msg.contactName?.trimmingCharacters(in: .whitespacesAndNewlines)

            switch msg.state {
            case "ringing":
                // 同一次来电可能先收到空号码广播，1~2 秒后再收到带姓名/号码的补发；此时原地合并更新，不重复插入记录
                if let existing = self.activeCall,
                   current.timeIntervalSince(existing.timestamp) < 15 {
                    let mergedNumber = !number.isEmpty ? number : existing.phoneNumber
                    let mergedName = (name?.isEmpty == false) ? name : existing.contactName
                    let updated = CallRecordItem(
                        id: existing.id,
                        fromDevice: msg.fromDevice,
                        phoneNumber: mergedNumber,
                        contactName: mergedName,
                        state: "ringing",
                        timestamp: existing.timestamp
                    )
                    self.activeCall = updated
                    if let idx = self.callHistory.firstIndex(where: { $0.id == existing.id }) {
                        self.callHistory[idx] = updated
                    }
                    self.scheduleActiveCallTimeout(for: updated.id)
                    return
                }
                let record = CallRecordItem(
                    fromDevice: msg.fromDevice,
                    phoneNumber: number,
                    contactName: name,
                    state: "ringing",
                    timestamp: current
                )
                self.activeCall = record
                self.activeCallActionError = nil
                self.callHistory.insert(record, at: 0)
                if self.callHistory.count > self.maxCallHistory {
                    self.callHistory.removeLast(self.callHistory.count - self.maxCallHistory)
                }
                self.scheduleActiveCallTimeout(for: record.id)
                AppLog.shared.append("收到来电提醒：\(record.displayCaller)")
            case "offhook":
                self.activeCallTimeoutWorkItem?.cancel()
                self.activeCallTimeoutWorkItem = nil
                if let active = self.activeCall {
                    if let idx = self.callHistory.firstIndex(where: { $0.id == active.id }) {
                        self.callHistory[idx].state = "offhook"
                    }
                }
                self.activeCall = nil
            default: // idle
                self.activeCallTimeoutWorkItem?.cancel()
                self.activeCallTimeoutWorkItem = nil
                if let active = self.activeCall {
                    if let idx = self.callHistory.firstIndex(where: { $0.id == active.id }),
                       self.callHistory[idx].state == "ringing" {
                        self.callHistory[idx].state = "idle"
                    }
                }
                self.activeCall = nil
            }
        }
    }

    private func scheduleActiveCallTimeout(for callId: UUID) {
        activeCallTimeoutWorkItem?.cancel()
        let work = DispatchWorkItem { [weak self] in
            guard let self, self.activeCall?.id == callId else { return }
            self.clearActiveCallDueToTimeoutOrOffline(reason: "超过 \(Int(self.incomingCallAutoDismissSeconds)) 秒未收到续报")
        }
        activeCallTimeoutWorkItem = work
        DispatchQueue.main.asyncAfter(deadline: .now() + incomingCallAutoDismissSeconds, execute: work)
    }

    private func clearActiveCallDueToTimeoutOrOffline(reason: String) {
        activeCallTimeoutWorkItem?.cancel()
        activeCallTimeoutWorkItem = nil
        guard let active = self.activeCall else { return }
        if let idx = self.callHistory.firstIndex(where: { $0.id == active.id }),
           self.callHistory[idx].state == "ringing" {
            self.callHistory[idx].state = "idle"
        }
        self.activeCall = nil
        self.activeCallActionError = nil
        AppLog.shared.append("来电悬浮提示已自动收起（\(reason)）")
    }

    func markActiveCallRejected() {
        DispatchQueue.main.async {
            self.activeCallTimeoutWorkItem?.cancel()
            self.activeCallTimeoutWorkItem = nil
            if let active = self.activeCall,
               let idx = self.callHistory.firstIndex(where: { $0.id == active.id }) {
                self.callHistory[idx].state = "rejected"
            }
            self.activeCall = nil
            self.activeCallActionError = nil
        }
    }

    func dismissActiveCall() {
        DispatchQueue.main.async {
            self.activeCallTimeoutWorkItem?.cancel()
            self.activeCallTimeoutWorkItem = nil
            self.activeCall = nil
            self.activeCallActionError = nil
        }
    }

    func clearCallHistory() {
        DispatchQueue.main.async { self.callHistory.removeAll() }
    }

    func refreshReceiveDirectory() {
        let path = FileTransferService.shared.receiveDirectory.path
        let isCustom = FileTransferService.shared.isUsingCustomReceiveDirectory
        DispatchQueue.main.async {
            self.receiveDirectoryPath = path
            self.isCustomReceiveDirectory = isCustom
        }
    }
}
