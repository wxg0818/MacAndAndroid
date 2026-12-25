import AppKit
import Foundation

/// 标识消息来源通道，供业务分发器区分局域网 TCP 与经典蓝牙 RFCOMM。
enum MessageSource {
    case tcp(host: String?)
    case bluetooth(address: String)

    var peerHost: String? {
        switch self {
        case .tcp(let host): return host
        case .bluetooth: return nil
        }
    }

    var bluetoothAddress: String? {
        switch self {
        case .tcp: return nil
        case .bluetooth(let addr): return addr
        }
    }

    var isBluetooth: Bool {
        if case .bluetooth = self { return true }
        return false
    }
}

/// 统一业务消息分发器（TCP 38900 与蓝牙 RFCOMM 共用）：
/// 负责鉴权、握手配对、心跳状态、通知、短信、剪贴板与来电事件处理。
final class MessageDispatcher {
    static let shared = MessageDispatcher()

    private init() {}

    /// 处理一条完整的 UTF-8 JSON 消息文本。
    /// - Parameters:
    ///   - rawLine: 去除首尾空白后的 JSON 字符串
    ///   - source: 来源通道（TCP / Bluetooth）
    ///   - sendReply: 需要向对端发送回包时调用（传入纯 JSON Data，不含换行符或帧头；由调用方按通道封装）
    ///   - onComplete: 无回包消息处理完成后调用（TCP 短连接可据此关闭连接，蓝牙长连接忽略）
    func handle(
        rawLine: String,
        source: MessageSource,
        sendReply: @escaping (Data) -> Void,
        onComplete: @escaping () -> Void = {}
    ) {
        guard !rawLine.isEmpty else {
            onComplete()
            return
        }

        let msgType = Protocol.peekType(rawLine)
        switch msgType {
        case Protocol.typeHandshake:
            handleHandshake(raw: rawLine, source: source, sendReply: sendReply, onComplete: onComplete)
        case Protocol.typeHeartbeat:
            handleHeartbeat(raw: rawLine, source: source, sendReply: sendReply, onComplete: onComplete)
        case Protocol.typeClipboardSync:
            handleClipboardSync(raw: rawLine)
            onComplete()
        case Protocol.typeCallEvent:
            handleCallEvent(raw: rawLine, source: source)
            onComplete()
        default:
            decodeAndNotify(raw: rawLine, source: source)
            onComplete()
        }
    }

    private func handleHandshake(
        raw: String,
        source: MessageSource,
        sendReply: @escaping (Data) -> Void,
        onComplete: @escaping () -> Void
    ) {
        guard let jsonData = raw.data(using: .utf8),
              let request = try? JSONDecoder().decode(HandshakeRequest.self, from: jsonData) else {
            AppLog.shared.append("收到握手包但解析失败，已忽略")
            onComplete()
            return
        }

        let effectiveIp: String
        if source.isBluetooth {
            effectiveIp = (request.phoneIp.isEmpty || request.phoneIp == "unknown") ? "bluetooth" : request.phoneIp
        } else {
            effectiveIp = (request.phoneIp.isEmpty || request.phoneIp == "unknown")
                ? (source.peerHost ?? "unknown")
                : request.phoneIp
        }

        let deviceId = (request.deviceId?.isEmpty == false)
            ? request.deviceId!
            : "legacy-\(request.phoneName)-\(effectiveIp)"
        let transportLabel = source.isBluetooth ? "蓝牙" : effectiveIp
        let reqId = request.reqId

        // 1. 已信任设备：校验 Token 通过后免密秒连
        if TrustStore.shared.isTrusted(deviceId: deviceId, token: request.authToken) {
            TrustStore.shared.updateLastSeen(
                deviceId: deviceId,
                name: request.phoneName,
                ip: source.isBluetooth ? nil : effectiveIp,
                bluetoothAddress: source.bluetoothAddress
            )
            AppState.shared.refreshTrustedDevices()
            AppState.shared.recordHandshake(
                phoneName: request.phoneName,
                phoneIp: source.isBluetooth ? nil : effectiveIp,
                filePort: request.filePort,
                transport: source.isBluetooth ? .bluetooth : .wifi
            )
            AppLog.shared.append("已信任设备 \(request.phoneName)（\(transportLabel)）免密重连成功")
            emitHandshakeResponse(
                status: "ok",
                authToken: request.authToken,
                reason: nil,
                reqId: reqId,
                sendReply: sendReply,
                onComplete: onComplete
            )
            return
        }

        // 2. 陌生设备（或信任已移除）：弹出 Mac 端 6 位核对码确认弹窗（30 秒超时）
        let code = (request.pairingCode?.isEmpty == false) ? request.pairingCode! : "------"
        AppLog.shared.append("收到新设备连接请求：\(request.phoneName)（\(transportLabel)），核对码 \(code)，等待用户确认…")

        let pending = PendingPairingRequest(
            deviceId: deviceId,
            phoneName: request.phoneName,
            phoneIp: source.isBluetooth ? (source.bluetoothAddress ?? "蓝牙设备") : effectiveIp,
            filePort: request.filePort,
            pairingCode: code
        ) { [weak self] approved, reason in
            guard let self else {
                onComplete()
                return
            }
            if approved {
                let trusted = TrustStore.shared.trustDevice(
                    deviceId: deviceId,
                    name: request.phoneName,
                    ip: source.isBluetooth ? "" : effectiveIp,
                    bluetoothAddress: source.bluetoothAddress
                )
                AppState.shared.refreshTrustedDevices()
                AppState.shared.recordHandshake(
                    phoneName: request.phoneName,
                    phoneIp: source.isBluetooth ? nil : effectiveIp,
                    filePort: request.filePort,
                    transport: source.isBluetooth ? .bluetooth : .wifi
                )
                AppLog.shared.append("已信任并允许设备连接：\(request.phoneName)（\(transportLabel)）")
                self.emitHandshakeResponse(
                    status: "ok",
                    authToken: trusted.token,
                    reason: nil,
                    reqId: reqId,
                    sendReply: sendReply,
                    onComplete: onComplete
                )
            } else {
                let msg = reason ?? "Mac 端拒绝了此次连接请求"
                AppLog.shared.append("已拒绝设备连接：\(request.phoneName)（\(msg)）")
                self.emitHandshakeResponse(
                    status: "rejected",
                    authToken: nil,
                    reason: msg,
                    reqId: reqId,
                    sendReply: sendReply,
                    onComplete: onComplete
                )
            }
        }

        AppState.shared.presentPairingRequest(pending)
        NotificationCenterManager.shared.postPairingAlert(phoneName: request.phoneName, pairingCode: code)
        DispatchQueue.main.async {
            NSApplication.shared.setActivationPolicy(.regular)
            NSApplication.shared.activate(ignoringOtherApps: true)
            if let window = NSApplication.shared.windows.first(where: { $0.canBecomeMain }) ?? NSApplication.shared.windows.first {
                window.makeKeyAndOrderFront(nil)
            }
        }

        DispatchQueue.main.asyncAfter(deadline: .now() + 30) {
            AppState.shared.clearPendingPairing(matching: pending.id)
            pending.resolve(approved: false, reason: "Mac 端 30 秒内未确认，请重试")
        }
    }

    private func emitHandshakeResponse(
        status: String,
        authToken: String?,
        reason: String?,
        reqId: String?,
        sendReply: @escaping (Data) -> Void,
        onComplete: @escaping () -> Void
    ) {
        let response = HandshakeResponse(
            type: Protocol.typeHandshakeResponse,
            reqId: reqId,
            status: status,
            macName: AppState.shared.hostName,
            capabilities: ["message", "notification", "file", "heartbeat", "device_status", "clipboard", "call_control", "bluetooth"],
            authToken: authToken,
            reason: reason
        )
        guard let responseData = try? JSONEncoder().encode(response) else {
            onComplete()
            return
        }
        sendReply(responseData)
    }

    private func handleHeartbeat(
        raw: String,
        source: MessageSource,
        sendReply: @escaping (Data) -> Void,
        onComplete: @escaping () -> Void
    ) {
        guard let jsonData = raw.data(using: .utf8),
              let request = try? JSONDecoder().decode(HeartbeatRequest.self, from: jsonData) else {
            onComplete()
            return
        }

        guard TrustStore.shared.isTrusted(deviceId: request.deviceId, token: request.authToken) else {
            emitHeartbeatResponse(
                status: "unauthorized",
                seq: request.seq,
                echoSentAtMillis: request.sentAtMillis,
                reason: "设备未信任或令牌已失效",
                reqId: request.reqId,
                pendingClipboard: nil,
                sendReply: sendReply,
                onComplete: onComplete
            )
            return
        }

        if let btAddr = source.bluetoothAddress, let deviceId = request.deviceId {
            TrustStore.shared.updateLastSeen(deviceId: deviceId, name: request.fromDevice, ip: nil, bluetoothAddress: btAddr)
        }

        AppState.shared.recordHeartbeat(
            request,
            peerHost: source.peerHost,
            peerBluetoothAddress: source.bluetoothAddress,
            overrideTransport: source.isBluetooth ? .bluetooth : nil
        )
        let pendingClip = AppState.shared.consumePendingClipboard()
        if let pendingClip {
            AppState.shared.recordClipboardItem(
                text: pendingClip.text,
                direction: .outgoing,
                fromDevice: AppState.shared.hostName
            )
            AppLog.shared.append("已通过心跳兜底通道同步剪贴板到手机（\(pendingClip.text.count) 字）")
        }
        emitHeartbeatResponse(
            status: "ok",
            seq: request.seq,
            echoSentAtMillis: request.sentAtMillis,
            reason: nil,
            reqId: request.reqId,
            pendingClipboard: pendingClip,
            sendReply: sendReply,
            onComplete: onComplete
        )
    }

    private func emitHeartbeatResponse(
        status: String,
        seq: Int,
        echoSentAtMillis: Int64,
        reason: String?,
        reqId: String?,
        pendingClipboard: ClipboardSyncMessage?,
        sendReply: @escaping (Data) -> Void,
        onComplete: @escaping () -> Void
    ) {
        let response = HeartbeatResponse(
            type: Protocol.typeHeartbeatResponse,
            reqId: reqId,
            status: status,
            seq: seq,
            echoSentAtMillis: echoSentAtMillis,
            reason: reason,
            pendingClipboard: pendingClipboard
        )
        guard let responseData = try? JSONEncoder().encode(response) else {
            onComplete()
            return
        }
        sendReply(responseData)
    }

    private func handleClipboardSync(raw: String) {
        guard let data = raw.data(using: .utf8),
              let msg = try? JSONDecoder().decode(ClipboardSyncMessage.self, from: data) else {
            return
        }
        guard TrustStore.shared.isTrusted(deviceId: msg.deviceId, token: msg.authToken) else {
            AppLog.shared.append("已拦截来自未信任设备的剪贴板同步（\(msg.fromDevice)）")
            return
        }
        ClipboardSyncService.shared.applyIncomingFromPhone(msg)
    }

    private func handleCallEvent(raw: String, source: MessageSource) {
        guard let data = raw.data(using: .utf8),
              let msg = try? JSONDecoder().decode(CallEventMessage.self, from: data) else {
            return
        }
        guard TrustStore.shared.isTrusted(deviceId: msg.deviceId, token: msg.authToken) else {
            AppLog.shared.append("已拦截来自未信任设备的来电事件（\(msg.fromDevice)）")
            return
        }
        let wasAlreadyRinging = (AppState.shared.activeCall != nil)
        AppState.shared.recordCallEvent(msg, peerHost: source.peerHost)
        if msg.state == "ringing" {
            let caller: String
            if let name = msg.contactName, !name.isEmpty,
               let num = msg.phoneNumber, !num.isEmpty {
                caller = "\(name)（\(num)）"
            } else if let name = msg.contactName, !name.isEmpty {
                caller = name
            } else if let num = msg.phoneNumber, !num.isEmpty {
                caller = num
            } else {
                caller = "未知来电"
            }
            if !wasAlreadyRinging || caller != "未知来电" {
                NotificationCenterManager.shared.postIncomingCallAlert(caller: caller, fromDevice: msg.fromDevice)
            }
            DispatchQueue.main.async {
                NSApplication.shared.activate(ignoringOtherApps: true)
            }
        }
    }

    private func decodeAndNotify(raw: String, source: MessageSource) {
        do {
            guard let jsonData = raw.data(using: .utf8) else { return }
            let message = try JSONDecoder().decode(ChatMessage.self, from: jsonData)
            guard TrustStore.shared.isTrusted(deviceId: message.deviceId, token: message.authToken) else {
                AppLog.shared.append("已拦截来自未信任设备的消息（\(message.fromDevice)），请先完成配对确认")
                return
            }
            let item = AppState.shared.recordIncomingMessage(
                fromDevice: message.fromDevice,
                appName: message.appName,
                title: message.title,
                text: message.text,
                peerHost: source.peerHost
            )
            AppLog.shared.append("收到通知 \(item.displayTitle)：\(message.text)")
            NotificationCenterManager.shared.post(item: item)
        } catch {
            AppLog.shared.append("解析消息失败：\(error.localizedDescription)")
        }
    }
}
