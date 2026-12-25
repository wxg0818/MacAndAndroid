import Foundation
import Network

/// 局域网文件流式互传服务（TCP 端口 38901）：
/// - 接收端：按行解析 JSON 元数据头 -> 流式写入 `~/Downloads/XiaomiContinuity/<name>.part` ->
///   收满 `fileSize` 字节后原子重命名为正式文件 -> 返回 JSON ACK。
/// - 发送端：连接 `<peerHost>:38901` -> 发送 JSON 头 + `\n` -> 分块（64 KB）流式发送文件正文 -> 等待 ACK。
final class FileTransferService {
    static let shared = FileTransferService()

    private var listener: NWListener?
    private let transferQueue = DispatchQueue(label: "com.xiaomicontinuity.filetransfer", qos: .userInitiated)
    private let chunkSize = 64 * 1024

    private let customDirDefaultsKey = "com.xiaomicontinuity.customReceiveDirectory.v1"

    var defaultReceiveDirectory: URL {
        let downloads = FileManager.default.urls(for: .downloadsDirectory, in: .userDomainMask).first
            ?? FileManager.default.homeDirectoryForCurrentUser.appendingPathComponent("Downloads")
        return downloads.appendingPathComponent("MacToAndroid", isDirectory: true)
    }

    var isUsingCustomReceiveDirectory: Bool {
        guard let saved = UserDefaults.standard.string(forKey: customDirDefaultsKey),
              !saved.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            return false
        }
        return true
    }

    var receiveDirectory: URL {
        if let saved = UserDefaults.standard.string(forKey: customDirDefaultsKey),
           !saved.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            let customURL = URL(fileURLWithPath: saved, isDirectory: true)
            var isDir: ObjCBool = false
            if FileManager.default.fileExists(atPath: customURL.path, isDirectory: &isDir), isDir.boolValue {
                return customURL
            }
            if (try? FileManager.default.createDirectory(at: customURL, withIntermediateDirectories: true)) != nil {
                return customURL
            }
            AppLog.shared.append("自定义接收目录不可用（\(saved)），已自动回退到默认目录")
        }
        return defaultReceiveDirectory
    }

    func setCustomReceiveDirectory(_ url: URL?) {
        if let url {
            let standardized = url.standardizedFileURL
            UserDefaults.standard.set(standardized.path, forKey: customDirDefaultsKey)
            ensureReceiveDirectory()
            AppLog.shared.append("已更改文件接收目录：\(standardized.path)")
        } else {
            UserDefaults.standard.removeObject(forKey: customDirDefaultsKey)
            ensureReceiveDirectory()
            AppLog.shared.append("已恢复默认文件接收目录：\(defaultReceiveDirectory.path)")
        }
        AppState.shared.refreshReceiveDirectory()
    }

    private init() {}

    func start() {
        ensureReceiveDirectory()
        guard listener == nil else { return }
        do {
            let port = NWEndpoint.Port(rawValue: Protocol.filePort)!
            let listener = try NWListener(using: .tcp, on: port)
            listener.newConnectionHandler = { [weak self] connection in
                self?.handleIncoming(connection: connection)
            }
            listener.stateUpdateHandler = { state in
                switch state {
                case .failed(let error):
                    AppState.shared.setFileServerReady(false)
                    AppLog.shared.append("文件传输服务失败：\(error.localizedDescription)")
                case .ready:
                    AppState.shared.setFileServerReady(true)
                    AppLog.shared.append("文件传输服务已在 TCP 端口 \(Protocol.filePort) 上监听")
                default:
                    break
                }
            }
            listener.start(queue: transferQueue)
            self.listener = listener
        } catch {
            AppLog.shared.append("无法启动文件传输服务：\(error.localizedDescription)")
        }
    }

    func stop() {
        guard listener != nil else {
            AppState.shared.setFileServerReady(false)
            return
        }
        listener?.cancel()
        listener = nil
        AppState.shared.setFileServerReady(false)
        AppLog.shared.append("文件传输服务已停止")
    }

    func ensureReceiveDirectory() {
        try? FileManager.default.createDirectory(at: receiveDirectory, withIntermediateDirectories: true)
    }

    // MARK: - 发送文件到手机

    func sendFile(url: URL, toHost host: String, port: UInt16 = Protocol.filePort) {
        transferQueue.async { [weak self] in
            guard let self else { return }
            let resolvedURL = url.standardizedFileURL
            let accessed = resolvedURL.startAccessingSecurityScopedResource()

            let transferID = UUID()
            let fileName = resolvedURL.lastPathComponent
            let fileSize: Int64
            do {
                let attrs = try FileManager.default.attributesOfItem(atPath: resolvedURL.path)
                if let fileType = attrs[.type] as? FileAttributeType, fileType == .typeDirectory {
                    if accessed { resolvedURL.stopAccessingSecurityScopedResource() }
                    AppLog.shared.append("暂不支持直接发送文件夹：\(fileName)，请先压缩或选择单个文件")
                    return
                }
                fileSize = (attrs[.size] as? NSNumber)?.int64Value ?? 0
            } catch {
                if accessed { resolvedURL.stopAccessingSecurityScopedResource() }
                AppLog.shared.append("读取待发送文件失败（\(resolvedURL.path)）：\(error.localizedDescription)")
                return
            }

            let fileHandle: FileHandle
            do {
                fileHandle = try FileHandle(forReadingFrom: resolvedURL)
            } catch {
                if accessed { resolvedURL.stopAccessingSecurityScopedResource() }
                AppLog.shared.append("无法打开待发送文件（\(fileName)）：\(error.localizedDescription)")
                return
            }
            if accessed { resolvedURL.stopAccessingSecurityScopedResource() }

            let item = FileTransferItem(
                id: transferID,
                direction: .outgoing,
                peerDevice: AppState.shared.lastConnectedDevice ?? host,
                fileName: fileName,
                totalBytes: fileSize,
                transferredBytes: 0,
                status: .inProgress,
                localURL: resolvedURL,
                timestamp: Date()
            )
            AppState.shared.upsertFileTransfer(item)
            AppLog.shared.append("开始发送文件到 \(host):\(port)：\(fileName) (\(ByteCountFormatter.string(fromByteCount: fileSize, countStyle: .file)))")

            guard let nwPort = NWEndpoint.Port(rawValue: port) else {
                try? fileHandle.close()
                AppState.shared.finishFileTransfer(id: transferID, status: .failed("无效端口"))
                return
            }

            let tcpOptions = NWProtocolTCP.Options()
            tcpOptions.connectionTimeout = 8
            let params = NWParameters(tls: nil, tcp: tcpOptions)
            let connection = NWConnection(host: NWEndpoint.Host(host), port: nwPort, using: params)
            var didStartSending = false
            var didFinish = false

            let finishWithError: (String) -> Void = { reason in
                guard !didFinish else { return }
                didFinish = true
                try? fileHandle.close()
                AppState.shared.finishFileTransfer(id: transferID, status: .failed(reason))
                AppLog.shared.append("发送文件失败（\(fileName) -> \(host):\(port)）：\(reason)")
                connection.cancel()
            }

            // 防止连接一直卡在 waiting/preparing
            self.transferQueue.asyncAfter(deadline: .now() + 10) {
                if !didStartSending && !didFinish {
                    finishWithError("连接手机超时（请确认手机端 App 在前台且接收端口 :\(port) 已就绪、两端在同一 Wi-Fi）")
                }
            }

            connection.stateUpdateHandler = { [weak self] state in
                guard let self else { return }
                switch state {
                case .ready:
                    guard !didStartSending && !didFinish else { return }
                    didStartSending = true
                    self.streamFile(
                        fileHandle: fileHandle,
                        fileName: fileName,
                        fileSize: fileSize,
                        transferID: transferID,
                        on: connection,
                        markFinished: { didFinish = true }
                    )
                case .waiting(let error):
                    AppLog.shared.append("连接手机等待中（\(host):\(port)）：\(error.localizedDescription)")
                    // 连接被拒绝或无路由时立即失败，不无限等待
                    if case .posix(let code) = error,
                       code == .ECONNREFUSED || code == .EHOSTUNREACH || code == .ENETUNREACH {
                        finishWithError("手机拒绝连接或不可达（\(error.localizedDescription)）")
                    }
                case .failed(let error):
                    finishWithError(error.localizedDescription)
                default:
                    break
                }
            }
            connection.start(queue: transferQueue)
        }
    }

    private func streamFile(
        fileHandle: FileHandle,
        fileName: String,
        fileSize: Int64,
        transferID: UUID,
        on connection: NWConnection,
        markFinished: @escaping () -> Void
    ) {
        let header = FileTransferHeader(
            deviceId: nil,
            authToken: nil,
            fromDevice: AppState.shared.hostName,
            fileName: fileName,
            fileSize: fileSize,
            mimeType: nil
        )
        guard var headerData = try? JSONEncoder().encode(header) else {
            markFinished()
            try? fileHandle.close()
            AppState.shared.finishFileTransfer(id: transferID, status: .failed("编码文件头失败"))
            connection.cancel()
            return
        }
        headerData.append(0x0A) // '\n'

        connection.send(content: headerData, completion: .contentProcessed { [weak self] error in
            guard let self else { return }
            if let error {
                markFinished()
                try? fileHandle.close()
                AppState.shared.finishFileTransfer(id: transferID, status: .failed(error.localizedDescription))
                AppLog.shared.append("发送文件头失败：\(error.localizedDescription)")
                connection.cancel()
                return
            }
            self.sendNextChunk(
                fileHandle: fileHandle,
                sentBytes: 0,
                totalBytes: fileSize,
                transferID: transferID,
                on: connection,
                markFinished: markFinished
            )
        })
    }

    private func sendNextChunk(
        fileHandle: FileHandle,
        sentBytes: Int64,
        totalBytes: Int64,
        transferID: UUID,
        on connection: NWConnection,
        markFinished: @escaping () -> Void
    ) {
        let chunk = fileHandle.readData(ofLength: chunkSize)
        if chunk.isEmpty {
            try? fileHandle.close()
            // 等待对方返回 ACK
            connection.receive(minimumIncompleteLength: 1, maximumLength: 2048) { data, _, _, error in
                defer {
                    markFinished()
                    connection.cancel()
                }
                if let error {
                    AppState.shared.finishFileTransfer(id: transferID, status: .failed("等待确认失败：\(error.localizedDescription)"))
                    AppLog.shared.append("等待手机确认失败：\(error.localizedDescription)")
                    return
                }
                if let data,
                   let ack = try? JSONDecoder().decode(FileTransferAck.self, from: data) {
                    if ack.status == "ok" {
                        AppState.shared.finishFileTransfer(id: transferID, status: .completed, transferredBytes: totalBytes)
                        AppLog.shared.append("文件发送完成（手机已确认接收）")
                    } else {
                        let msg = ack.message ?? "手机保存文件失败"
                        AppState.shared.finishFileTransfer(id: transferID, status: .failed(msg))
                        AppLog.shared.append("手机返回错误：\(msg)")
                    }
                } else {
                    AppState.shared.finishFileTransfer(id: transferID, status: .completed, transferredBytes: totalBytes)
                    AppLog.shared.append("文件数据已全部发出")
                }
            }
            return
        }

        let newSent = sentBytes + Int64(chunk.count)
        connection.send(content: chunk, completion: .contentProcessed { [weak self] error in
            guard let self else { return }
            if let error {
                markFinished()
                try? fileHandle.close()
                AppState.shared.finishFileTransfer(id: transferID, status: .failed(error.localizedDescription))
                AppLog.shared.append("发送文件分块失败：\(error.localizedDescription)")
                connection.cancel()
                return
            }
            AppState.shared.updateFileTransferProgress(id: transferID, transferredBytes: newSent)
            self.sendNextChunk(
                fileHandle: fileHandle,
                sentBytes: newSent,
                totalBytes: totalBytes,
                transferID: transferID,
                on: connection,
                markFinished: markFinished
            )
        })
    }

    // MARK: - 接收手机发来的文件

    private final class IncomingSession {
        var headerBuffer = Data()
        var header: FileTransferHeader?
        var transferID: UUID?
        var partURL: URL?
        var finalURL: URL?
        var fileHandle: FileHandle?
        var receivedBytes: Int64 = 0
        let peerHost: String?

        init(peerHost: String?) {
            self.peerHost = peerHost
        }

        func cleanupOnFailure() {
            try? fileHandle?.close()
            fileHandle = nil
            if let partURL {
                try? FileManager.default.removeItem(at: partURL)
            }
        }
    }

    private func handleIncoming(connection: NWConnection) {
        let session = IncomingSession(peerHost: Protocol.extractHost(from: connection.endpoint))
        connection.stateUpdateHandler = { [weak self] state in
            guard let self else { return }
            if case .ready = state {
                self.receiveNext(on: connection, session: session)
            }
        }
        connection.start(queue: transferQueue)
    }

    private func receiveNext(on connection: NWConnection, session: IncomingSession) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: chunkSize) { [weak self] data, _, isComplete, error in
            guard let self else { return }
            if let error {
                session.cleanupOnFailure()
                if let id = session.transferID {
                    AppState.shared.finishFileTransfer(id: id, status: .failed(error.localizedDescription))
                }
                connection.cancel()
                return
            }

            if let data, !data.isEmpty {
                if session.header == nil {
                    session.headerBuffer.append(data)
                    if let newlineIdx = session.headerBuffer.firstIndex(of: 0x0A) {
                        let headerBytes = session.headerBuffer[..<newlineIdx]
                        let remainder = session.headerBuffer[session.headerBuffer.index(after: newlineIdx)...]
                        guard self.initializeIncomingFile(headerData: Data(headerBytes), session: session) else {
                            self.sendAck(on: connection, status: "error", message: "无法解析文件头或创建目标文件")
                            return
                        }
                        if !remainder.isEmpty {
                            if !self.appendPayload(Data(remainder), session: session) {
                                self.sendAck(on: connection, status: "error", message: "写入临时文件失败")
                                return
                            }
                        }
                    } else if session.headerBuffer.count > 16 * 1024 {
                        self.sendAck(on: connection, status: "error", message: "文件头过长")
                        return
                    }
                } else {
                    if !self.appendPayload(data, session: session) {
                        self.sendAck(on: connection, status: "error", message: "写入临时文件失败")
                        return
                    }
                }
            }

            if let header = session.header, session.receivedBytes >= header.fileSize {
                self.finalizeIncomingFile(session: session, on: connection)
                return
            }

            if isComplete {
                if let header = session.header, session.receivedBytes >= header.fileSize {
                    self.finalizeIncomingFile(session: session, on: connection)
                } else {
                    session.cleanupOnFailure()
                    if let id = session.transferID {
                        AppState.shared.finishFileTransfer(id: id, status: .failed("连接提前断开，文件不完整"))
                    }
                    connection.cancel()
                }
                return
            }

            self.receiveNext(on: connection, session: session)
        }
    }

    private func initializeIncomingFile(headerData: Data, session: IncomingSession) -> Bool {
        guard let header = try? JSONDecoder().decode(FileTransferHeader.self, from: headerData) else {
            AppLog.shared.append("接收文件失败：无法解析 JSON 文件头")
            return false
        }
        guard TrustStore.shared.isTrusted(deviceId: header.deviceId, token: header.authToken) else {
            AppLog.shared.append("已拦截来自未信任设备的文件传输（\(header.fromDevice)），请先完成配对确认")
            return false
        }
        ensureReceiveDirectory()
        let safeName = sanitizeFileName(header.fileName)
        let finalURL = uniqueDestinationURL(for: safeName)
        let partURL = finalURL.appendingPathExtension("part")

        FileManager.default.createFile(atPath: partURL.path, contents: nil)
        guard let handle = try? FileHandle(forWritingTo: partURL) else {
            AppLog.shared.append("接收文件失败：无法创建临时文件 \(partURL.lastPathComponent)")
            return false
        }

        let transferID = UUID()
        session.header = header
        session.transferID = transferID
        session.partURL = partURL
        session.finalURL = finalURL
        session.fileHandle = handle

        AppState.shared.markDevicePinged(peerHost: session.peerHost)
        DispatchQueue.main.async {
            AppState.shared.lastConnectedDevice = header.fromDevice
        }
        AppState.shared.upsertFileTransfer(
            FileTransferItem(
                id: transferID,
                direction: .incoming,
                peerDevice: header.fromDevice,
                fileName: finalURL.lastPathComponent,
                totalBytes: header.fileSize,
                transferredBytes: 0,
                status: .inProgress,
                localURL: nil,
                timestamp: Date()
            )
        )
        AppLog.shared.append("开始接收来自 \(header.fromDevice) 的文件：\(safeName) (\(ByteCountFormatter.string(fromByteCount: header.fileSize, countStyle: .file)))")
        return true
    }

    private func appendPayload(_ data: Data, session: IncomingSession) -> Bool {
        guard let handle = session.fileHandle, let header = session.header else { return false }
        let remaining = header.fileSize - session.receivedBytes
        guard remaining > 0 else { return true }
        let slice = Int64(data.count) > remaining ? data.prefix(Int(remaining)) : data
        do {
            try handle.write(contentsOf: slice)
            session.receivedBytes += Int64(slice.count)
            if let id = session.transferID {
                AppState.shared.updateFileTransferProgress(id: id, transferredBytes: session.receivedBytes)
            }
            return true
        } catch {
            session.cleanupOnFailure()
            if let id = session.transferID {
                AppState.shared.finishFileTransfer(id: id, status: .failed(error.localizedDescription))
            }
            return false
        }
    }

    private func finalizeIncomingFile(session: IncomingSession, on connection: NWConnection) {
        try? session.fileHandle?.close()
        session.fileHandle = nil

        guard let partURL = session.partURL, let finalURL = session.finalURL, session.header != nil else {
            sendAck(on: connection, status: "error", message: "内部状态异常")
            return
        }

        do {
            if FileManager.default.fileExists(atPath: finalURL.path) {
                try FileManager.default.removeItem(at: finalURL)
            }
            try FileManager.default.moveItem(at: partURL, to: finalURL)
            if let id = session.transferID {
                AppState.shared.finishFileTransfer(
                    id: id,
                    status: .completed,
                    transferredBytes: session.receivedBytes,
                    localURL: finalURL
                )
            }
            AppLog.shared.append("文件接收完成：\(finalURL.path)")
            sendAck(on: connection, status: "ok", message: nil)
        } catch {
            session.cleanupOnFailure()
            if let id = session.transferID {
                AppState.shared.finishFileTransfer(id: id, status: .failed(error.localizedDescription))
            }
            sendAck(on: connection, status: "error", message: error.localizedDescription)
        }
    }

    private func sendAck(on connection: NWConnection, status: String, message: String?) {
        let ack = FileTransferAck(status: status, message: message)
        var data = (try? JSONEncoder().encode(ack)) ?? Data("{\"status\":\"error\"}".utf8)
        data.append(0x0A)
        connection.send(content: data, completion: .contentProcessed { _ in
            connection.cancel()
        })
    }

    func sanitizeFileName(_ raw: String) -> String {
        let base = URL(fileURLWithPath: raw).lastPathComponent
        let cleaned = base.replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "\\", with: "_")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        return cleaned.isEmpty || cleaned == "." || cleaned == ".." ? "received_file" : cleaned
    }

    func uniqueDestinationURL(for fileName: String) -> URL {
        let baseURL = receiveDirectory.appendingPathComponent(fileName)
        if !FileManager.default.fileExists(atPath: baseURL.path) {
            return baseURL
        }
        let stem = baseURL.deletingPathExtension().lastPathComponent
        let ext = baseURL.pathExtension
        for idx in 1...999 {
            let candidateName = ext.isEmpty ? "\(stem) (\(idx))" : "\(stem) (\(idx)).\(ext)"
            let candidate = receiveDirectory.appendingPathComponent(candidateName)
            if !FileManager.default.fileExists(atPath: candidate.path) {
                return candidate
            }
        }
        return receiveDirectory.appendingPathComponent("\(UUID().uuidString)_\(fileName)")
    }
}
