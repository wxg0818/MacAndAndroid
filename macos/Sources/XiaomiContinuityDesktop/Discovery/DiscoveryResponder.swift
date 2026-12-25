import Foundation
import Network

/// 监听 UDP 发现广播（来自 Android 端），收到有效的 ping 后回应自己的名字。
///
/// 用 Apple 原生 Network framework 实现，不引入任何第三方依赖 —— 这是选择
/// Swift+SwiftUI 路线的理由之一（见 docs/ARCHITECTURE.md 决策 1 的更新讨论）：
/// 没有额外运行时，内存和启动开销都只是系统网络栈本身的开销。
final class DiscoveryResponder {
    static let shared = DiscoveryResponder()

    private var listener: NWListener?
    private let deviceLabel: String

    init(deviceLabel: String = Host.current().localizedName ?? "Mac") {
        self.deviceLabel = deviceLabel
    }

    func start() {
        guard listener == nil else { return }
        do {
            let parameters = NWParameters.udp
            parameters.allowLocalEndpointReuse = true
            let port = NWEndpoint.Port(rawValue: Protocol.discoveryPort)!
            let listener = try NWListener(using: parameters, on: port)
            listener.newConnectionHandler = { [weak self] connection in
                self?.handle(connection: connection)
            }
            listener.stateUpdateHandler = { state in
                switch state {
                case .failed(let error):
                    AppState.shared.setDiscoveryReady(false)
                    AppLog.shared.append("发现服务失败：\(error.localizedDescription)")
                case .ready:
                    AppState.shared.setDiscoveryReady(true)
                    AppLog.shared.append("发现服务已在 UDP 端口 \(Protocol.discoveryPort) 上监听")
                default:
                    break
                }
            }
            listener.start(queue: .main)
            self.listener = listener
        } catch {
            AppLog.shared.append("无法启动发现服务：\(error.localizedDescription)")
        }
    }

    func stop() {
        guard listener != nil else {
            AppState.shared.setDiscoveryReady(false)
            return
        }
        listener?.cancel()
        listener = nil
        AppState.shared.setDiscoveryReady(false)
        AppLog.shared.append("发现服务已停止")
    }

    private func handle(connection: NWConnection) {
        connection.stateUpdateHandler = { [weak self] state in
            guard let self else { return }
            if case .ready = state {
                self.receive(on: connection)
            }
        }
        connection.start(queue: .main)
    }

    private func receive(on connection: NWConnection) {
        connection.receiveMessage { [weak self] data, _, _, error in
            guard let self else { return }
            if let data, let text = String(data: data, encoding: .utf8),
               text == Protocol.discoveryPing {
                let response = "\(Protocol.discoveryPongPrefix)\(self.deviceLabel)"
                connection.send(content: response.data(using: .utf8), completion: .idempotent)
                AppState.shared.markDevicePinged(peerHost: Protocol.extractHost(from: connection.endpoint))
                AppLog.shared.append("收到发现广播，已回应：\(self.deviceLabel)")
            }
            if error == nil {
                connection.cancel()
            }
        }
    }
}
