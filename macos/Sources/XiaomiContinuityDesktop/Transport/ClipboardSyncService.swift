import AppKit
import CryptoKit
import Foundation

/// Mac 剪贴板监听与防回环同步服务：
/// - 每 0.8s 检查 `NSPasteboard.general.changeCount`（纯整数对比，极低开销）。
/// - 检测到 Mac 本机复制新文本时自动推送到手机；收到手机剪贴板时记录 hash 防止死循环回写。
final class ClipboardSyncService {
    static let shared = ClipboardSyncService()

    private let maxTextBytes = 64 * 1024
    private var timer: Timer?
    private var lastChangeCount: Int = NSPasteboard.general.changeCount
    private var lastSyncedHash: String? = nil

    private init() {}

    func start() {
        DispatchQueue.main.async {
            self.lastChangeCount = NSPasteboard.general.changeCount
            self.timer?.invalidate()
            self.timer = Timer.scheduledTimer(withTimeInterval: 0.8, repeats: true) { [weak self] _ in
                self?.checkLocalPasteboard()
            }
        }
    }

    func stop() {
        DispatchQueue.main.async {
            self.timer?.invalidate()
            self.timer = nil
        }
    }

    enum PushOutcome {
        case sentRealtime
        case queuedForHeartbeat
        case failed(String)
    }

    func pushCurrentClipboardNow(completion: ((PushOutcome) -> Void)? = nil) {
        guard let text = NSPasteboard.general.string(forType: .string)?.trimmingCharacters(in: .whitespacesAndNewlines),
              !text.isEmpty else {
            completion?(.failed("当前 Mac 剪贴板为空或非纯文本"))
            return
        }
        guard text.utf8.count <= maxTextBytes else {
            completion?(.failed("剪贴板文本超过 64 KB 上限"))
            return
        }
        let hash = sha256Hex(text)
        lastSyncedHash = hash
        let fallbackPayload = PhoneCommandClient.shared.makeClipboardPayload(text: text, contentHash: hash)

        PhoneCommandClient.shared.sendClipboard(text: text, contentHash: hash) { result in
            switch result {
            case .success:
                AppState.shared.recordClipboardItem(
                    text: text,
                    direction: .outgoing,
                    fromDevice: AppState.shared.hostName
                )
                completion?(.sentRealtime)
            case .failure(let err):
                if let fallbackPayload {
                    AppState.shared.enqueuePendingClipboard(fallbackPayload)
                    AppLog.shared.append("手机 38902 暂未响应，剪贴板已转入心跳捎带队列等待自动同步")
                    completion?(.queuedForHeartbeat)
                } else {
                    completion?(.failed(err.localizedDescription))
                }
            }
        }
    }

    func applyIncomingFromPhone(_ msg: ClipboardSyncMessage) {
        let trimmed = msg.text
        guard !trimmed.isEmpty, trimmed.utf8.count <= maxTextBytes else { return }
        let hash = msg.contentHash.isEmpty ? sha256Hex(trimmed) : msg.contentHash

        DispatchQueue.main.async {
            if self.lastSyncedHash == hash {
                return
            }
            self.lastSyncedHash = hash
            NSPasteboard.general.clearContents()
            NSPasteboard.general.setString(trimmed, forType: .string)
            self.lastChangeCount = NSPasteboard.general.changeCount
            AppState.shared.recordClipboardItem(
                text: trimmed,
                direction: .incoming,
                fromDevice: msg.fromDevice
            )
            AppLog.shared.append("已同步来自 \(msg.fromDevice) 的剪贴板（\(trimmed.count) 字）")
        }
    }

    private func checkLocalPasteboard() {
        let currentCount = NSPasteboard.general.changeCount
        guard currentCount != lastChangeCount else { return }
        lastChangeCount = currentCount

        guard AppState.shared.clipboardAutoSyncEnabled,
              AppState.shared.connectionStatus == .connected else {
            return
        }

        guard let text = NSPasteboard.general.string(forType: .string),
              !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              text.utf8.count <= maxTextBytes else {
            return
        }

        let hash = sha256Hex(text)
        guard hash != lastSyncedHash else { return }
        lastSyncedHash = hash

        let fallbackPayload = PhoneCommandClient.shared.makeClipboardPayload(text: text, contentHash: hash)
        PhoneCommandClient.shared.sendClipboard(text: text, contentHash: hash) { result in
            switch result {
            case .success:
                AppState.shared.recordClipboardItem(
                    text: text,
                    direction: .outgoing,
                    fromDevice: AppState.shared.hostName
                )
            case .failure:
                if let fallbackPayload {
                    AppState.shared.enqueuePendingClipboard(fallbackPayload)
                }
            }
        }
    }

    private func sha256Hex(_ text: String) -> String {
        let digest = SHA256.hash(data: Data(text.utf8))
        return digest.map { String(format: "%02x", $0) }.joined()
    }
}
