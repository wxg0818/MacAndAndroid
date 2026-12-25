import Foundation

struct TrustedDevice: Codable, Identifiable, Equatable {
    let id: String // deviceId
    var name: String
    var token: String
    var lastIp: String
    var bluetoothAddress: String?
    var trustedAt: Date
}

final class PendingPairingRequest: Identifiable {
    let id = UUID()
    let deviceId: String
    let phoneName: String
    let phoneIp: String
    let filePort: Int
    let pairingCode: String
    let receivedAt: Date
    private var resolved = false
    private let onDecision: (Bool, String?) -> Void

    init(
        deviceId: String,
        phoneName: String,
        phoneIp: String,
        filePort: Int,
        pairingCode: String,
        onDecision: @escaping (Bool, String?) -> Void
    ) {
        self.deviceId = deviceId
        self.phoneName = phoneName
        self.phoneIp = phoneIp
        self.filePort = filePort
        self.pairingCode = pairingCode
        self.receivedAt = Date()
        self.onDecision = onDecision
    }

    func resolve(approved: Bool, reason: String? = nil) {
        guard !resolved else { return }
        resolved = true
        onDecision(approved, reason)
    }
}

/// 持久化已信任的手机设备列表（UserDefaults），实现首次配对确认 + 后续免打扰秒连 + 全通道 Token 鉴权。
final class TrustStore {
    static let shared = TrustStore()

    private let storageKey = "com.xiaomicontinuity.trustedDevices.v1"
    private let lock = NSLock()
    private var cachedDevices: [TrustedDevice] = []

    var devices: [TrustedDevice] {
        lock.lock()
        defer { lock.unlock() }
        return cachedDevices
    }

    private init() {
        load()
    }

    func isTrusted(deviceId: String?, token: String?) -> Bool {
        guard let deviceId, !deviceId.isEmpty,
              let token, !token.isEmpty else {
            return false
        }
        lock.lock()
        defer { lock.unlock() }
        return cachedDevices.contains(where: { $0.id == deviceId && $0.token == token })
    }

    @discardableResult
    func trustDevice(deviceId: String, name: String, ip: String, bluetoothAddress: String? = nil) -> TrustedDevice {
        lock.lock()
        let token = UUID().uuidString.replacingOccurrences(of: "-", with: "")
            + UUID().uuidString.replacingOccurrences(of: "-", with: "")
        let existing = cachedDevices.first(where: { $0.id == deviceId })
        let device = TrustedDevice(
            id: deviceId,
            name: name,
            token: token,
            lastIp: ip.isEmpty ? (existing?.lastIp ?? "") : ip,
            bluetoothAddress: bluetoothAddress ?? existing?.bluetoothAddress,
            trustedAt: Date()
        )
        if let idx = cachedDevices.firstIndex(where: { $0.id == deviceId }) {
            cachedDevices[idx] = device
        } else {
            cachedDevices.insert(device, at: 0)
        }
        saveLocked()
        lock.unlock()
        return device
    }

    func updateLastSeen(deviceId: String, name: String, ip: String? = nil, bluetoothAddress: String? = nil) {
        lock.lock()
        if let idx = cachedDevices.firstIndex(where: { $0.id == deviceId }) {
            cachedDevices[idx].name = name
            if let ip, !ip.isEmpty {
                cachedDevices[idx].lastIp = ip
            }
            if let bluetoothAddress, !bluetoothAddress.isEmpty {
                cachedDevices[idx].bluetoothAddress = bluetoothAddress
            }
            saveLocked()
        }
        lock.unlock()
    }

    func revoke(deviceId: String) {
        lock.lock()
        cachedDevices.removeAll(where: { $0.id == deviceId })
        saveLocked()
        lock.unlock()
    }

    private func load() {
        guard let data = UserDefaults.standard.data(forKey: storageKey),
              let decoded = try? JSONDecoder().decode([TrustedDevice].self, from: data) else {
            cachedDevices = []
            return
        }
        cachedDevices = decoded
    }

    private func saveLocked() {
        if let data = try? JSONEncoder().encode(cachedDevices) {
            UserDefaults.standard.set(data, forKey: storageKey)
        }
    }
}
