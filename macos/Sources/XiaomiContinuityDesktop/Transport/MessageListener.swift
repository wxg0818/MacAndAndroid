import AppKit
import Foundation
import Network

/// 监听 TCP 消息端口，收到来自 Android 端的一条文本消息后，弹出 macOS 系统通知。
///
/// 这是本 Demo 要验证的核心效果：手机发出的消息，能不能送达 Mac 并让用户在系统层面看到提示。
final class MessageListener {
    static let shared = MessageListener()

    private var listener: NWListener?

    func start() {
        NotificationCenterManager.shared.start()
        guard listener == nil else { return }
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
        guard listener != nil else {
            AppState.shared.setMessageReady(false)
            return
        }
        listener?.cancel()
        listener = nil
        AppState.shared.setMessageReady(false)
        AppLog.shared.append("消息服务已停止")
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

    /// 将收到的一行 JSON 交给统一消息分发器（TCP 与蓝牙 RFCOMM 共用业务逻辑）。
    private func route(data: Data, peerHost: String?, connection: NWConnection) {
        guard !data.isEmpty else {
            connection.cancel()
            return
        }
        let trimmed = String(data: data, encoding: .utf8)?
            .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        MessageDispatcher.shared.handle(
            rawLine: trimmed,
            source: .tcp(host: peerHost),
            sendReply: { replyJsonData in
                var out = replyJsonData
                out.append(0x0A)
                connection.send(content: out, completion: .contentProcessed { _ in
                    connection.cancel()
                })
            },
            onComplete: {
                connection.cancel()
            }
        )
    }
}
