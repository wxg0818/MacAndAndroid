import AppKit
import Foundation
import Network

/// 监听 TCP 消息端口，收到来自 Android 端的一条文本消息后，弹出 macOS 系统通知。
///
/// 这是本 Demo 要验证的核心效果：手机发出的消息，能不能送达 Mac 并让用户在系统层面看到提示。
final class MessageListener {
    private var listener: NWListener?

    func start() {
        NotificationCenterManager.shared.start()
        do {
            let port = NWEndpoint.Port(rawValue: Protocol.messagePort)!
            let listener = try NWListener(using: .tcp, on: port)
            listener.newConnectionHandler = { [weak self] connection in
                self?.handle(connection: connection)
            }
            listener.stateUpdateHandler = { state in
                switch state {
                case .failed(let error):
                    AppState.shared.setMessageReady(false)
                    AppLog.shared.append("消息服务失败：\(error.localizedDescription)")
                case .ready:
                    AppState.shared.setMessageReady(true)
                    AppLog.shared.append("消息服务已在 TCP 端口 \(Protocol.messagePort) 上监听")
                default:
                    break
                }
            }
            listener.start(queue: .main)
            self.listener = listener
        } catch {
            AppLog.shared.append("无法启动消息服务：\(error.localizedDescription)")
        }
    }

    func stop() {
        listener?.cancel()
        listener = nil
    }

    private let readTimeoutSeconds: TimeInterval = 15
    private let maxLineBytes = 64 * 1024

    private func handle(connection: NWConnection) {
        let timeoutWork = DispatchWorkItem { [weak connection] in
            AppLog.shared.append("消息连接读取超时（\(Int(self.readTimeoutSeconds))s），已自动断开")
            connection?.cancel()
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + readTimeoutSeconds, execute: timeoutWork)

        connection.stateUpdateHandler = { [weak self] state in
            guard let self else { return }
            switch state {
            case .ready:
                self.receiveLine(on: connection, buffer: Data(), timeoutWork: timeoutWork)
            case .failed, .cancelled:
                timeoutWork.cancel()
            default:
                break
            }
        }
        connection.start(queue: .main)
    }

    /// 按行读取（以 `\n` 结尾）：一收到换行符就立即路由处理，不能等 `isComplete`（TCP FIN），
    /// 否则客户端在握手时发完 `\n` 等待回包、服务端却在等对端关闭连接，会造成双端死锁超时。
    private func receiveLine(on connection: NWConnection, buffer: Data, timeoutWork: DispatchWorkItem) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 4096) { [weak self] data, _, isComplete, error in
            guard let self else { return }
            var newBuffer = buffer
            if let data, !data.isEmpty {
                newBuffer.append(data)
            }
            if newBuffer.count > self.maxLineBytes {
                timeoutWork.cancel()
                AppLog.shared.append("消息内容超出单行上限（64 KB），已主动断开连接")
                connection.cancel()
                return
            }
            if let newlineIdx = newBuffer.firstIndex(of: 0x0A) {
                timeoutWork.cancel()
                let lineData = Data(newBuffer[..<newlineIdx])
                self.route(data: lineData, peerHost: Protocol.extractHost(from: connection.endpoint), connection: connection)
                return
            }
            if isComplete || error != nil {
                timeoutWork.cancel()
                self.route(data: newBuffer, peerHost: Protocol.extractHost(from: connection.endpoint), connection: connection)
                return
            }
            self.receiveLine(on: connection, buffer: newBuffer, timeoutWork: timeoutWork)
        }
    }

    /// 按消息的 "type" 字段分流：握手包需要写回一行 JSON 回应后再关闭连接；
    /// 普通聊天消息维持原有的"只接收、解析后直接关闭"行为。
    private func route(data: Data, peerHost: String?, connection: NWConnection) {
        guard !data.isEmpty else {
            connection.cancel()
            return
        }
        let trimmed = String(data: data, encoding: .utf8)?
            .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        switch Protocol.peekType(trimmed) {
        case Protocol.typeHandshake:
            handleHandshake(raw: trimmed, peerHost: peerHost, connection: connection)
        case Protocol.typeHeartbeat:
            handleHeartbeat(raw: trimmed, peerHost: peerHost, connection: connection)
        case Protocol.typeClipboardSync:
            handleClipboardSync(raw: trimmed)
            connection.cancel()
        case Protocol.typeCallEvent:
            handleCallEvent(raw: trimmed, peerHost: peerHost)
            connection.cancel()
        default:
            decodeAndNotify(data: data, peerHost: peerHost)
            connection.cancel()
        }
    }

    private func handleHandshake(raw: String, peerHost: String?, connection: NWConnection) {
        guard let jsonData = raw.data(using: .utf8),
              let request = try? JSONDecoder().decode(HandshakeRequest.self, from: jsonData) else {
            AppLog.shared.append("收到握手包但解析失败，已忽略")
            connection.cancel()
            return
        }

        let effectiveIp = (request.phoneIp.isEmpty || request.phoneIp == "unknown")
            ? (peerHost ?? "unknown")
            : request.phoneIp
        let deviceId = (request.deviceId?.isEmpty == false)
            ? request.deviceId!
            : "legacy-\(request.phoneName)-\(effectiveIp)"

        // 1. 已信任设备：校验 Token 通过后直接秒连，不再弹窗打扰
        if TrustStore.shared.isTrusted(deviceId: deviceId, token: request.authToken) {
            TrustStore.shared.updateLastSeen(deviceId: deviceId, name: request.phoneName, ip: effectiveIp)
            AppState.shared.refreshTrustedDevices()
            AppState.shared.recordHandshake(phoneName: request.phoneName, phoneIp: effectiveIp, filePort: request.filePort)
            AppLog.shared.append("已信任设备 \(request.phoneName) (\(effectiveIp)) 免密重连成功")
            sendHandshakeResponse(
                on: connection,
                status: "ok",
                authToken: request.authToken,
                reason: nil
            )
            return
        }

        // 2. 陌生设备（或信任已被移除）：挂起连接，弹出 Mac 端确认弹窗（30 秒超时）
        let code = (request.pairingCode?.isEmpty == false) ? request.pairingCode! : "------"
        AppLog.shared.append("收到新设备连接请求：\(request.phoneName) (\(effectiveIp))，核对码 \(code)，等待用户确认…")

        let pending = PendingPairingRequest(
            deviceId: deviceId,
            phoneName: request.phoneName,
            phoneIp: effectiveIp,
            filePort: request.filePort,
            pairingCode: code
        ) { [weak self] approved, reason in
            guard let self else {
                connection.cancel()
                return
            }
            if approved {
                let trusted = TrustStore.shared.trustDevice(
                    deviceId: deviceId,
                    name: request.phoneName,
                    ip: effectiveIp
                )
                AppState.shared.refreshTrustedDevices()
                AppState.shared.recordHandshake(
                    phoneName: request.phoneName,
                    phoneIp: effectiveIp,
                    filePort: request.filePort
                )
                AppLog.shared.append("已信任并允许设备连接：\(request.phoneName) (\(effectiveIp))")
                self.sendHandshakeResponse(
                    on: connection,
                    status: "ok",
                    authToken: trusted.token,
                    reason: nil
                )
            } else {
                let msg = reason ?? "Mac 端拒绝了此次连接请求"
                AppLog.shared.append("已拒绝设备连接：\(request.phoneName)（\(msg)）")
                self.sendHandshakeResponse(
                    on: connection,
                    status: "rejected",
                    authToken: nil,
                    reason: msg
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

        // 30 秒未确认自动超时拒绝
        DispatchQueue.main.asyncAfter(deadline: .now() + 30) {
            AppState.shared.clearPendingPairing(matching: pending.id)
            pending.resolve(approved: false, reason: "Mac 端 30 秒内未确认，请重试")
        }
    }

    private func sendHandshakeResponse(
        on connection: NWConnection,
        status: String,
        authToken: String?,
        reason: String?
    ) {
        let response = HandshakeResponse(
            status: status,
            macName: AppState.shared.hostName,
            capabilities: ["message", "notification", "file", "heartbeat", "device_status", "clipboard", "call_control"],
            authToken: authToken,
            reason: reason
        )
        guard let responseData = try? JSONEncoder().encode(response),
              var responseText = String(data: responseData, encoding: .utf8) else {
            connection.cancel()
            return
        }
        responseText += "\n"
        connection.send(content: responseText.data(using: .utf8), completion: .contentProcessed { _ in
            connection.cancel()
        })
    }

    private func handleHeartbeat(raw: String, peerHost: String?, connection: NWConnection) {
        guard let jsonData = raw.data(using: .utf8),
              let request = try? JSONDecoder().decode(HeartbeatRequest.self, from: jsonData) else {
            connection.cancel()
            return
        }

        guard TrustStore.shared.isTrusted(deviceId: request.deviceId, token: request.authToken) else {
            sendHeartbeatResponse(
                on: connection,
                status: "unauthorized",
                seq: request.seq,
                echoSentAtMillis: request.sentAtMillis,
                reason: "设备未信任或令牌已失效"
            )
            return
        }

        AppState.shared.recordHeartbeat(request, peerHost: peerHost)
        let pendingClip = AppState.shared.consumePendingClipboard()
        if let pendingClip {
            AppState.shared.recordClipboardItem(
                text: pendingClip.text,
                direction: .outgoing,
                fromDevice: AppState.shared.hostName
            )
            AppLog.shared.append("已通过心跳兜底通道同步剪贴板到手机（\(pendingClip.text.count) 字）")
        }
        sendHeartbeatResponse(
            on: connection,
            status: "ok",
            seq: request.seq,
            echoSentAtMillis: request.sentAtMillis,
            reason: nil,
            pendingClipboard: pendingClip
        )
    }

    private func sendHeartbeatResponse(
        on connection: NWConnection,
        status: String,
        seq: Int,
        echoSentAtMillis: Int64,
        reason: String?,
        pendingClipboard: ClipboardSyncMessage? = nil
    ) {
        let response = HeartbeatResponse(
            status: status,
            seq: seq,
            echoSentAtMillis: echoSentAtMillis,
            reason: reason,
            pendingClipboard: pendingClipboard
        )
        guard let responseData = try? JSONEncoder().encode(response),
              var responseText = String(data: responseData, encoding: .utf8) else {
            connection.cancel()
            return
        }
        responseText += "\n"
        connection.send(content: responseText.data(using: .utf8), completion: .contentProcessed { _ in
            connection.cancel()
        })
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

    private func handleCallEvent(raw: String, peerHost: String?) {
        guard let data = raw.data(using: .utf8),
              let msg = try? JSONDecoder().decode(CallEventMessage.self, from: data) else {
            return
        }
        guard TrustStore.shared.isTrusted(deviceId: msg.deviceId, token: msg.authToken) else {
            AppLog.shared.append("已拦截来自未信任设备的来电事件（\(msg.fromDevice)）")
            return
        }
        let wasAlreadyRinging = (AppState.shared.activeCall != nil)
        AppState.shared.recordCallEvent(msg, peerHost: peerHost)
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

    private func decodeAndNotify(data: Data, peerHost: String?) {
        guard !data.isEmpty else { return }
        do {
            let trimmed = String(data: data, encoding: .utf8)?
                .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            guard let jsonData = trimmed.data(using: .utf8) else { return }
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
                peerHost: peerHost
            )
            AppLog.shared.append("收到通知 \(item.displayTitle)：\(message.text)")
            NotificationCenterManager.shared.post(item: item)
        } catch {
            AppLog.shared.append("解析消息失败：\(error.localizedDescription)")
        }
    }
}
