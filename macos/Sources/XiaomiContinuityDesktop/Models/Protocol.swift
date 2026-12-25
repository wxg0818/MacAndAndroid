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

    /// Android 端反向指令监听端口（Mac -> Android：剪贴板同步、来电拒接/接听）。
    static let commandPort: UInt16 = 38902

    /// 经典蓝牙 RFCOMM（SPP）自定义服务 UUID 与服务名。
    static let bluetoothServiceUUID = "7E4A2C10-8B9F-4C3A-9D1E-6F2A5B8C0001"
    static let bluetoothServiceName = "MacToAndroid Continuity"

    /// 协议版本号（v3：在 v2 配对鉴权与富通知基础上，新增心跳、设备状态、剪贴板、来电管理与蓝牙通道）。
    static let protocolVersion = 3

    /// 消息类型标记，写在 JSON 的 "type" 字段里。
    static let typeHandshake = "handshake"
    static let typeHandshakeResponse = "handshake_response"
    static let typeChat = "chat"
    static let typeNotification = "notification"
    static let typeHeartbeat = "heartbeat"
    static let typeHeartbeatResponse = "heartbeat_response"
    static let typeClipboardSync = "clipboard_sync"
    static let typeCallEvent = "call_event"
    static let typeCallAction = "call_action"
    static let typeCommandAck = "command_ack"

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
    let reqId: String?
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
    let type: String?
    let reqId: String?
    let status: String
    let macName: String
    let capabilities: [String]
    let authToken: String?
    let reason: String?

    init(
        type: String? = Protocol.typeHandshakeResponse,
        reqId: String? = nil,
        status: String,
        macName: String,
        capabilities: [String],
        authToken: String?,
        reason: String?
    ) {
        self.type = type
        self.reqId = reqId
        self.status = status
        self.macName = macName
        self.capabilities = capabilities
        self.authToken = authToken
        self.reason = reason
    }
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

/// 手机 -> Mac 的心跳与设备状态快照（合一减少请求次数）。
struct HeartbeatRequest: Codable {
    let type: String?
    let reqId: String?
    let deviceId: String?
    let authToken: String?
    let fromDevice: String
    let seq: Int
    let sentAtMillis: Int64
    let batteryLevel: Int?
    let isCharging: Bool?
    let bluetoothEnabled: Bool?
    let networkType: String?
    let lastRttMs: Int?
    let packetLossRate: Double?
    let notificationListenerBound: Bool?
}

/// Mac -> 手机 的心跳回包（原样回显发送时间戳，并可捎带待同步剪贴板兜底）。
struct HeartbeatResponse: Codable {
    let type: String?
    let reqId: String?
    let status: String
    let seq: Int
    let echoSentAtMillis: Int64
    let reason: String?
    let pendingClipboard: ClipboardSyncMessage?

    init(
        type: String? = Protocol.typeHeartbeatResponse,
        reqId: String? = nil,
        status: String,
        seq: Int,
        echoSentAtMillis: Int64,
        reason: String?,
        pendingClipboard: ClipboardSyncMessage? = nil
    ) {
        self.type = type
        self.reqId = reqId
        self.status = status
        self.seq = seq
        self.echoSentAtMillis = echoSentAtMillis
        self.reason = reason
        self.pendingClipboard = pendingClipboard
    }
}

/// 双向剪贴板同步消息。
struct ClipboardSyncMessage: Codable {
    let type: String?
    let reqId: String?
    let deviceId: String?
    let authToken: String?
    let fromDevice: String
    let origin: String // "mac" or "android"
    let contentHash: String
    let text: String
    let sentAtMillis: Int64

    init(
        type: String? = Protocol.typeClipboardSync,
        reqId: String? = nil,
        deviceId: String?,
        authToken: String?,
        fromDevice: String,
        origin: String,
        contentHash: String,
        text: String,
        sentAtMillis: Int64
    ) {
        self.type = type
        self.reqId = reqId
        self.deviceId = deviceId
        self.authToken = authToken
        self.fromDevice = fromDevice
        self.origin = origin
        self.contentHash = contentHash
        self.text = text
        self.sentAtMillis = sentAtMillis
    }
}

/// 手机 -> Mac 的来电状态事件。
struct CallEventMessage: Codable {
    let type: String?
    let deviceId: String?
    let authToken: String?
    let fromDevice: String
    let state: String // "ringing" | "offhook" | "idle"
    let phoneNumber: String?
    let contactName: String?
    let timestampMillis: Int64
}

/// Mac -> 手机 的来电控制指令。
struct CallActionRequest: Codable {
    let type: String
    let reqId: String?
    let deviceId: String?
    let authToken: String?
    let action: String // "reject" | "accept"
    let sentAtMillis: Int64

    init(
        type: String = Protocol.typeCallAction,
        reqId: String? = nil,
        deviceId: String?,
        authToken: String?,
        action: String,
        sentAtMillis: Int64
    ) {
        self.type = type
        self.reqId = reqId
        self.deviceId = deviceId
        self.authToken = authToken
        self.action = action
        self.sentAtMillis = sentAtMillis
    }
}

/// 反向指令通用回包。
struct CommandAck: Codable {
    let type: String?
    let reqId: String?
    let status: String
    let message: String?

    init(type: String? = Protocol.typeCommandAck, reqId: String? = nil, status: String, message: String?) {
        self.type = type
        self.reqId = reqId
        self.status = status
        self.message = message
    }
}
