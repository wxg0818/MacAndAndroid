import Foundation
import Combine

enum SidebarTab: String, CaseIterable, Identifiable {
    case overview = "设备概览"
    case notifications = "手机通知"
    case files = "文件互传"
    case logs = "运行日志"

    var id: String { rawValue }

    var systemImage: String {
        switch self {
        case .overview: return "laptopcomputer.and.iphone"
        case .notifications: return "bell.badge"
        case .files: return "folder.badge.arrow.up.right"
        case .logs: return "terminal"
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

    init(
        id: UUID = UUID(),
        fromDevice: String,
        appName: String? = nil,
        title: String? = nil,
        text: String,
        receivedAt: Date = Date()
    ) {
        self.id = id
        self.fromDevice = fromDevice
        self.appName = appName
        self.title = title
        self.text = text
        self.receivedAt = receivedAt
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

final class AppState: ObservableObject {
    static let shared = AppState()

    @Published var discoveryReady: Bool = false
    @Published var messageReady: Bool = false
    @Published var fileServerReady: Bool = false
    @Published var lastConnectedDevice: String? = nil
    @Published var lastPeerHost: String? = nil
    @Published var lastSeenAt: Date? = nil
    /// 握手成功后记下的手机信息；与 lastConnectedDevice/lastPeerHost 不同，
    /// 这个状态专门由握手协议设置，不依赖"用户发过一条测试消息"这个前提条件。
    @Published var handshakedPhoneName: String? = nil
    @Published var handshakedPhoneFilePort: Int? = nil
    @Published var selectedTab: SidebarTab = .overview
    @Published var activeNotificationDetail: ReceivedNotificationItem? = nil
    @Published var notificationAuthStatus: NotificationAuthStatus = .unknown
    @Published var pendingPairing: PendingPairingRequest? = nil
    @Published var trustedDevices: [TrustedDevice] = TrustStore.shared.devices
    @Published var notifications: [ReceivedNotificationItem] = []
    @Published var fileTransfers: [FileTransferItem] = []

    let hostName: String = Host.current().localizedName ?? "Mac"

    private init() {}

    func setDiscoveryReady(_ ready: Bool) {
        DispatchQueue.main.async { self.discoveryReady = ready }
    }

    func setMessageReady(_ ready: Bool) {
        DispatchQueue.main.async { self.messageReady = ready }
    }

    func setFileServerReady(_ ready: Bool) {
        DispatchQueue.main.async { self.fileServerReady = ready }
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
    func recordHandshake(phoneName: String, phoneIp: String, filePort: Int) {
        DispatchQueue.main.async {
            self.handshakedPhoneName = phoneName
            self.handshakedPhoneFilePort = filePort
            self.lastConnectedDevice = phoneName
            self.lastPeerHost = phoneIp
            self.lastSeenAt = Date()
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
            self.lastConnectedDevice = fromDevice
            self.lastSeenAt = Date()
            if let peerHost, !peerHost.isEmpty {
                self.lastPeerHost = peerHost
            }
            self.notifications.insert(item, at: 0)
        }
        return item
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
            self.selectedTab = .notifications
            self.activeNotificationDetail = item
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
}
