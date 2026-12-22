import Foundation
import Network

/// 与 Android 端 `Protocol.kt` 对应的协议常量和数据结构。
enum Protocol {
    /// UDP 发现广播监听端口，与 Android 端 `Protocol.DISCOVERY_PORT` 一致。
    static let discoveryPort: UInt16 = 38899

    /// TCP 消息与握手监听端口，与 Android 端 `Protocol.MESSAGE_PORT` 一致。
    static let messagePort: UInt16 = 38900

    /// TCP 文件流式互传端口（双端均监听此端口，支持双向直传）。
    static let filePort: UInt16 = 38901

    /// 协议版本号（v2：支持配对确认、Token 鉴权与富通知字段）。
    static let protocolVersion = 2

    /// 消息类型标记，写在 JSON 的 "type" 字段里。
    static let typeHandshake = "handshake"
    static let typeChat = "chat"
    static let typeNotification = "notification"

    static let discoveryPing = "XIAOMI_CONTINUITY_DISCOVER"
    static let discoveryPongPrefix = "XIAOMI_CONTINUITY_HERE:"

    /// 从 Network framework 的远程端点提取干净的 IPv4/主机地址（去除 `%en0` 或 `::ffff:` 前缀）。
    static func extractHost(from endpoint: NWEndpoint) -> String? {
        guard case .hostPort(let host, _) = endpoint else { return nil }
        var raw = "\(host)"
        if let pct = raw.firstIndex(of: "%") {
            raw = String(raw[..<pct])
        }
        if raw.hasPrefix("::ffff:") {
            raw = String(raw.dropFirst("::ffff:".count))
        }
        return raw.isEmpty ? nil : raw
    }

    static func peekType(_ raw: String) -> String {
        guard let data = raw.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let type = obj["type"] as? String else {
            return typeChat
        }
        return type
    }
}

struct ChatMessage: Codable {
    let type: String?
    let deviceId: String?
    let authToken: String?
    let fromDevice: String
    let appName: String?
    let title: String?
    let text: String
    let sentAtMillis: Int64
}

/// 手机 -> Mac 的握手请求（支持首次配对 6 位核对码 + 已信任设备 Token 秒连）。
struct HandshakeRequest: Codable {
    let deviceId: String?
    let phoneName: String
    let phoneIp: String
    let filePort: Int
    let protocolVersion: Int
    let pairingCode: String?
    let authToken: String?
}

/// Mac -> 手机 的握手回应。
struct HandshakeResponse: Codable {
    let status: String
    let macName: String
    let capabilities: [String]
    let authToken: String?
    let reason: String?
}

struct FileTransferHeader: Codable {
    let deviceId: String?
    let authToken: String?
    let fromDevice: String
    let fileName: String
    let fileSize: Int64
    let mimeType: String?
}

struct FileTransferAck: Codable {
    let status: String
    let message: String?
}
