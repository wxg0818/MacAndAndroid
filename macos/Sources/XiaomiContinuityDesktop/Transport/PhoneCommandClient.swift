import Foundation
import Network

/// Mac -> Android 反向指令客户端（TCP 38902）：
/// 用于下发剪贴板同步内容、来电挂断/接听等轻量控制指令，自动附带已信任设备 Token 鉴权。
final class PhoneCommandClient {
    static let shared = PhoneCommandClient()

    private let queue = DispatchQueue(label: "com.xiaomicontinuity.commandclient", qos: .userInitiated)

    private init() {}

    func makeClipboardPayload(text: String, contentHash: String, reqId: String? = nil) -> ClipboardSyncMessage? {
        guard let target = resolveTarget() else { return nil }
        return ClipboardSyncMessage(
            type: Protocol.typeClipboardSync,
            reqId: reqId,
            deviceId: target.deviceId,
            authToken: target.token,
            fromDevice: AppState.shared.hostName,
            origin: "mac",
            contentHash: contentHash,
            text: text,
            sentAtMillis: Int64(Date().timeIntervalSince1970 * 1000)
        )
    }

    func sendClipboard(text: String, contentHash: String, completion: ((Result<CommandAck, Error>) -> Void)? = nil) {
        let reqId = UUID().uuidString
        guard let target = resolveTarget(),
              let payload = makeClipboardPayload(text: text, contentHash: contentHash, reqId: reqId) else {
            completion?(.failure(CommandError.notConnected))
            return
        }
        if shouldUseBluetooth(target: target) {
            BluetoothRfcommServer.shared.sendCommand(payload, reqId: reqId, completion: completion)
            return
        }
        sendJSON(payload, toHost: target.host, completion: completion)
    }

    func sendCallAction(_ action: String, completion: ((Result<CommandAck, Error>) -> Void)? = nil) {
        let reqId = UUID().uuidString
        guard let target = resolveTarget() else {
            completion?(.failure(CommandError.notConnected))
            return
        }
        let payload = CallActionRequest(
            type: Protocol.typeCallAction,
            reqId: reqId,
            deviceId: target.deviceId,
            authToken: target.token,
            action: action,
            sentAtMillis: Int64(Date().timeIntervalSince1970 * 1000)
        )
        if shouldUseBluetooth(target: target) {
            BluetoothRfcommServer.shared.sendCommand(payload, reqId: reqId, completion: completion)
            return
        }
        sendJSON(payload, toHost: target.host, completion: completion)
    }

    private func shouldUseBluetooth(target: ResolvedTarget) -> Bool {
        if AppState.shared.preferredTransportMode == .bluetoothOnly {
            return BluetoothRfcommServer.shared.isConnected
        }
        return false
    }

    enum CommandError: LocalizedError {
        case notConnected
        case encodeFailed
        case timeout
        case portUnavailable
        case remoteError(String)

        var errorDescription: String? {
            switch self {
            case .notConnected: return "尚未连接已信任的手机设备"
            case .encodeFailed: return "指令编码失败"
            case .timeout: return "手机指令端口响应超时，请确认手机与 Mac 在同一 Wi-Fi"
            case .portUnavailable: return "手机指令端口未就绪（请确认手机已安装最新版 App 并打开一次）"
            case .remoteError(let msg): return msg
            }
        }
    }

    private struct ResolvedTarget {
        let host: String
        let deviceId: String?
        let token: String?
    }

    private func resolveTarget() -> ResolvedTarget? {
        let host = AppState.shared.lastPeerHost?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let btConnected = BluetoothRfcommServer.shared.isConnected
        if host.isEmpty && !btConnected {
            return nil
        }
        let btAddr = BluetoothRfcommServer.shared.connectedAddress
        let trusted = TrustStore.shared.devices.first(where: {
            (!host.isEmpty && $0.lastIp == host) || (btAddr != nil && $0.bluetoothAddress == btAddr)
        }) ?? TrustStore.shared.devices.first
        return ResolvedTarget(host: host, deviceId: trusted?.id, token: trusted?.token)
    }

    private func sendJSON<T: Encodable>(
        _ payload: T,
        toHost host: String,
        completion: ((Result<CommandAck, Error>) -> Void)?
    ) {
        queue.async {
            guard var data = try? JSONEncoder().encode(payload) else {
                completion?(.failure(CommandError.encodeFailed))
                return
            }
            data.append(0x0A)

            guard let port = NWEndpoint.Port(rawValue: Protocol.commandPort) else {
                completion?(.failure(CommandError.encodeFailed))
                return
            }

            let tcpOptions = NWProtocolTCP.Options()
            tcpOptions.connectionTimeout = 3
            let params = NWParameters(tls: nil, tcp: tcpOptions)
            let connection = NWConnection(host: NWEndpoint.Host(host), port: port, using: params)

            var finished = false
            let finish: (Result<CommandAck, Error>) -> Void = { result in
                guard !finished else { return }
                finished = true
                connection.cancel()
                DispatchQueue.main.async {
                    completion?(result)
                }
            }

            self.queue.asyncAfter(deadline: .now() + 3.0) {
                finish(.failure(CommandError.timeout))
            }

            connection.stateUpdateHandler = { state in
                switch state {
                case .ready:
                    connection.send(content: data, completion: .contentProcessed { error in
                        if let error {
                            finish(.failure(error))
                            return
                        }
                        connection.receive(minimumIncompleteLength: 1, maximumLength: 2048) { respData, _, _, recvErr in
                            if let recvErr {
                                finish(.failure(recvErr))
                                return
                            }
                            if let respData,
                               let ack = try? JSONDecoder().decode(CommandAck.self, from: respData) {
                                if ack.status == "ok" {
                                    finish(.success(ack))
                                } else {
                                    finish(.failure(CommandError.remoteError(ack.message ?? "手机拒绝执行指令")))
                                }
                            } else {
                                finish(.success(CommandAck(status: "ok", message: nil)))
                            }
                        }
                    })
                case .waiting(let error):
                    if case .posix(let code) = error,
                       code == .ECONNREFUSED || code == .EHOSTUNREACH || code == .ENETUNREACH {
                        finish(.failure(CommandError.portUnavailable))
                    }
                case .failed(let error):
                    if case .posix(let code) = error,
                       code == .ECONNREFUSED || code == .EHOSTUNREACH || code == .ENETUNREACH {
                        finish(.failure(CommandError.portUnavailable))
                    } else {
                        finish(.failure(error))
                    }
                default:
                    break
                }
            }
            connection.start(queue: self.queue)
        }
    }
}
