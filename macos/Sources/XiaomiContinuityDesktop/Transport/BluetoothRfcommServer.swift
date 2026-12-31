import AppKit
import Foundation
import IOBluetooth

/// macOS 端经典蓝牙 RFCOMM（SPP）常驻服务端：
/// - 发布专属自定义 UUID（7E4A2C10-8B9F-4C3A-9D1E-6F2A5B8C0001），避免与系统通用串口冲突
/// - 使用无过滤版 register(forChannelOpenNotifications:selector:) + publishedChannelID 精确匹配，
///   规避新版 macOS 上 direction=Incoming 过滤器漏触发回调的问题
/// - 使用主线程串行分片写入队列（writeAsync + rfcommChannelWriteComplete），避免多片连发丢包
final class BluetoothRfcommServer: NSObject, IOBluetoothRFCOMMChannelDelegate {
    static let shared = BluetoothRfcommServer()

    private let decodeQueue = DispatchQueue(label: "com.xiaomicontinuity.bt.rfcomm.decode", qos: .userInitiated)
    private let lock = NSLock()
    private let maxBluetoothFileBytes: Int64 = 20 * 1024 * 1024

    private struct BluetoothFileHeaderPayload: Decodable {
        let transferId: String
        let fileName: String
        let fileSize: Int64
        let fromDevice: String
        let deviceId: String?
        let authToken: String?
        let encoding: String?
    }

    private struct BluetoothFileAckPayload: Encodable {
        let transferId: String
        let status: String
        let savedPath: String?
        let message: String?
    }

    private final class IncomingBluetoothFile {
        let transferId: String
        let uiTransferID: UUID
        let fileName: String
        let fileSize: Int64
        let fromDevice: String
        let isDeflateEncoded: Bool
        let partURL: URL
        let finalURL: URL
        var fileHandle: FileHandle?
        var writeBuffer = Data()
        var receivedBytes: Int64 = 0
        var lastProgressUpdateAt: Date = .distantPast

        init(
            transferId: String,
            uiTransferID: UUID,
            fileName: String,
            fileSize: Int64,
            fromDevice: String,
            isDeflateEncoded: Bool,
            partURL: URL,
            finalURL: URL,
            fileHandle: FileHandle?
        ) {
            self.transferId = transferId
            self.uiTransferID = uiTransferID
            self.fileName = fileName
            self.fileSize = fileSize
            self.fromDevice = fromDevice
            self.isDeflateEncoded = isDeflateEncoded
            self.partURL = partURL
            self.finalURL = finalURL
            self.fileHandle = fileHandle
            self.writeBuffer.reserveCapacity(64 * 1024)
        }

        func flushWriteBuffer() throws {
            guard !writeBuffer.isEmpty, let handle = fileHandle else { return }
            try handle.write(contentsOf: writeBuffer)
            writeBuffer.removeAll(keepingCapacity: true)
        }

        func cleanupOnFailure() {
            writeBuffer.removeAll(keepingCapacity: false)
            try? fileHandle?.close()
            fileHandle = nil
            try? FileManager.default.removeItem(at: partURL)
        }
    }

    private var activeIncomingFile: IncomingBluetoothFile?

    private var sdpServiceRecord: IOBluetoothSDPServiceRecord?
    private var publishedChannelID: BluetoothRFCOMMChannelID = 0
    private var incomingNotification: IOBluetoothUserNotification?
    private var activeChannel: IOBluetoothRFCOMMChannel?
    private var activePeerAddress: String = ""
    private let decoder = BluetoothFrameDecoder()
    private var pendingCommandCallbacks: [String: (Result<CommandAck, Error>) -> Void] = [:]
    private var wakeObserver: NSObjectProtocol?
    private var activeObserver: NSObjectProtocol?
    private var isStarted = false

    // 主线程串行写入队列（仅在主线程访问）
    private var writeQueue: [Data] = []
    private var isWritingChunk: Bool = false

    var isConnected: Bool {
        lock.lock()
        defer { lock.unlock() }
        return activeChannel?.isOpen() == true
    }

    var connectedAddress: String? {
        lock.lock()
        defer { lock.unlock() }
        return (activeChannel?.isOpen() == true && !activePeerAddress.isEmpty) ? activePeerAddress : nil
    }

    private override init() {
        super.init()
    }

    func start() {
        DispatchQueue.main.async {
            if self.isStarted {
                if self.sdpServiceRecord == nil {
                    self.publishSdpService()
                }
                return
            }
            self.isStarted = true
            self.installObservers()
            self.publishSdpService()
            self.scheduleRetryIfNeeded(after: 3.0)
            self.scheduleRetryIfNeeded(after: 10.0)
        }
    }

    func restart() {
        DispatchQueue.main.async {
            self.isStarted = true
            self.installObservers()
            self.publishSdpService()
        }
    }

    func stop() {
        DispatchQueue.main.async {
            self.stopOnMain()
        }
    }

    /// 供应用退出（applicationWillTerminate）同步调用，确保进程退出前干净注销 SDP 与 RFCOMM 监听。
    func stopSync() {
        if Thread.isMainThread {
            stopOnMain()
        } else {
            DispatchQueue.main.sync {
                self.stopOnMain()
            }
        }
    }

    private func stopOnMain() {
        self.isStarted = false
        if let obs = self.wakeObserver {
            NSWorkspace.shared.notificationCenter.removeObserver(obs)
            self.wakeObserver = nil
        }
        if let obs = self.activeObserver {
            NotificationCenter.default.removeObserver(obs)
            self.activeObserver = nil
        }
        self.teardownSdpAndChannel()
        AppState.shared.setBluetoothState(serverReady: false, connected: false, peerAddress: nil)
        AppLog.shared.append("[BT] 蓝牙 RFCOMM 服务已停止")
    }

    private func scheduleRetryIfNeeded(after seconds: TimeInterval) {
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) { [weak self] in
            guard let self, self.isStarted, self.sdpServiceRecord == nil else { return }
            self.publishSdpService()
        }
    }

    private func installObservers() {
        if wakeObserver == nil {
            wakeObserver = NSWorkspace.shared.notificationCenter.addObserver(
                forName: NSWorkspace.didWakeNotification,
                object: nil,
                queue: .main
            ) { [weak self] _ in
                guard let self, self.isStarted else { return }
                AppLog.shared.append("[BT] 检测到系统休眠唤醒，正在校验蓝牙 RFCOMM 服务状态…")
                if self.sdpServiceRecord == nil {
                    self.publishSdpService()
                }
            }
        }
        if activeObserver == nil {
            activeObserver = NotificationCenter.default.addObserver(
                forName: NSApplication.didBecomeActiveNotification,
                object: nil,
                queue: .main
            ) { [weak self] _ in
                guard let self, self.isStarted, self.sdpServiceRecord == nil else { return }
                self.publishSdpService()
            }
        }
    }

    /// 固定使用高通道 21（避开系统 Bluetooth-Incoming-Port 低通道）。
    /// 注意：实测新版 macOS bluetoothd 上 serviceRecord.remove() 会返回 status=0x19E 导致旧 SDP 记录残留；
    /// 若每次重启轮换不同通道号，bluetoothd 会累积多个指向不同通道的同名 UUID 僵尸 SDP 记录，
    /// 造成手机 SDP 查到旧通道而 Mac 监听在新通道的端口错配（No sessions found）。
    /// 固定使用 Channel 21 可确保每次重启监听通道与 SDP 记录 100% 一致。
    private let fixedRfcommChannel: Int = 21

    private func publishSdpService() {
        teardownSdpAndChannel()

        let uuidBytes: [UInt8] = [
            0x7E, 0x4A, 0x2C, 0x10,
            0x8B, 0x9F, 0x4C, 0x3A,
            0x9D, 0x1E, 0x6F, 0x2A,
            0x5B, 0x8C, 0x00, 0x01
        ]
        let customUuid = IOBluetoothSDPUUID(bytes: uuidBytes, length: uuidBytes.count)
        let l2capUuid = IOBluetoothSDPUUID(uuid16: BluetoothSDPUUID16(0x0100))!
        let rfcommUuid = IOBluetoothSDPUUID(uuid16: BluetoothSDPUUID16(0x0003))!

        // 固定使用高通道 21，并使用规范的 1 字节 UnsignedInt SDP DataElement，防止被 Server.SerialPort 劫持。
        let requestedChannel = fixedRfcommChannel
        let channelElement: [String: Any] = [
            "DataElementType": 1,
            "DataElementSize": 1,
            "DataElementValue": requestedChannel
        ]
        let sdpDict: [String: Any] = [
            "0001 - ServiceClassIDList": [customUuid],
            "0004 - ProtocolDescriptorList": [
                [l2capUuid],
                [rfcommUuid, channelElement]
            ],
            "0100 - ServiceName*": Protocol.bluetoothServiceName
        ]

        guard let serviceRecord = IOBluetoothSDPServiceRecord.publishedServiceRecord(with: sdpDict) else {
            let errMsg = "蓝牙 SDP 服务发布失败：请确认系统蓝牙已开启，并在「隐私与安全性 → 蓝牙」重新勾选 MacToAndroid"
            AppLog.shared.append("[BT] \(errMsg)")
            AppState.shared.setBluetoothState(serverReady: false, connected: false, peerAddress: nil, error: errMsg)
            return
        }

        var channelID: BluetoothRFCOMMChannelID = 0
        let status = serviceRecord.getRFCOMMChannelID(&channelID)
        guard status == kIOReturnSuccess else {
            serviceRecord.remove()
            let errMsg = "分配 RFCOMM 通道号失败（code=\(status)）"
            AppLog.shared.append("[BT] \(errMsg)")
            AppState.shared.setBluetoothState(serverReady: false, connected: false, peerAddress: nil, error: errMsg)
            return
        }

        // 注意：同一通道绝不能连续做「probe register -> unregister -> 再次 register」，
        // 实测 bluetoothd 的异步 XPC unregister 会连同同通道刚建立的正式监听会话一并销毁（导致 No sessions found）。
        // 保持单次干净注册（与 10:04 Channel 21 成功建连路径完全一致）。
        guard let notification = IOBluetoothRFCOMMChannel.register(
            forChannelOpenNotifications: self,
            selector: #selector(newRFCOMMChannelOpened(_:channel:)),
            withChannelID: channelID,
            direction: kIOBluetoothUserNotificationChannelDirectionIncoming
        ) else {
            serviceRecord.remove()
            let errMsg = "注册 RFCOMM 入站监听失败"
            AppLog.shared.append("[BT] \(errMsg)")
            AppState.shared.setBluetoothState(serverReady: false, connected: false, peerAddress: nil, error: errMsg)
            return
        }

        self.sdpServiceRecord = serviceRecord
        self.publishedChannelID = channelID
        self.incomingNotification = notification
        AppState.shared.setBluetoothState(serverReady: true, connected: false, peerAddress: nil)
        AppLog.shared.append("[BT] 蓝牙 RFCOMM 服务已就绪（Channel \(channelID) · \(Protocol.bluetoothServiceName)）")
    }

    private func teardownSdpAndChannel() {
        // 先下架 SDP 服务记录，再注销 RFCOMM 监听，消除「SDP 仍对外可见但监听已撤」的竞态窗口。
        sdpServiceRecord?.remove()
        sdpServiceRecord = nil

        incomingNotification?.unregister()
        incomingNotification = nil
        publishedChannelID = 0

        writeQueue.removeAll()
        isWritingChunk = false

        lock.lock()
        let ch = activeChannel
        activeChannel = nil
        activePeerAddress = ""
        let callbacks = pendingCommandCallbacks
        pendingCommandCallbacks.removeAll()
        lock.unlock()

        ch?.setDelegate(nil)
        ch?.close()

        for (_, cb) in callbacks {
            DispatchQueue.main.async {
                cb(.failure(PhoneCommandClient.CommandError.notConnected))
            }
        }
    }

    @objc func newRFCOMMChannelOpened(
        _ notification: IOBluetoothUserNotification!,
        channel: IOBluetoothRFCOMMChannel!
    ) {
        guard let channel else { return }
        let chID = channel.getID()
        let incoming = channel.isIncoming()
        let peerAddr = channel.getDevice()?.addressString ?? "bluetooth-peer"
        let peerName = channel.getDevice()?.name ?? peerAddr

        AppLog.shared.append("[BT] 捕获 RFCOMM 通道打开：ch=\(chID)（监听=\(publishedChannelID)），incoming=\(incoming)，对端=\(peerName)（\(peerAddr)）")

        guard chID == publishedChannelID else {
            return
        }

        lock.lock()
        let oldChannel = activeChannel
        activeChannel = channel
        activePeerAddress = peerAddr
        decoder.reset()
        lock.unlock()

        writeQueue.removeAll()
        isWritingChunk = false

        if let oldChannel, oldChannel != channel {
            oldChannel.setDelegate(nil)
            oldChannel.close()
        }

        let delegateRet = channel.setDelegate(self)
        AppState.shared.setBluetoothState(serverReady: true, connected: true, peerAddress: peerAddr)
        AppLog.shared.append("[BT] 通道已绑定 delegate（ret=\(delegateRet)），MTU=\(channel.getMTU())，isOpen=\(channel.isOpen())，等待握手…")
    }

    // MARK: - IOBluetoothRFCOMMChannelDelegate

    @objc func rfcommChannelData(
        _ rfcommChannel: IOBluetoothRFCOMMChannel!,
        data dataPointer: UnsafeMutableRawPointer!,
        length dataLength: Int
    ) {
        guard dataLength > 0, let dataPointer else { return }
        let chunk = Data(bytes: dataPointer, count: dataLength)
        let peerAddr = rfcommChannel.getDevice()?.addressString ?? activePeerAddress

        decodeQueue.async { [weak self] in
            guard let self else { return }
            do {
                let frames = try self.decoder.appendAndDecode(chunk)
                for frame in frames {
                    self.handleDecodedFrame(frame, peerAddress: peerAddr)
                }
            } catch {
                self.abortIncomingFileIfNeeded(reason: "蓝牙帧解析异常")
                AppLog.shared.append("[BT] 帧解析异常，已断开：\(error)")
                DispatchQueue.main.async {
                    rfcommChannel.close()
                }
            }
        }
    }

    @objc func rfcommChannelWriteComplete(
        _ rfcommChannel: IOBluetoothRFCOMMChannel!,
        refcon: UnsafeMutableRawPointer!,
        status error: IOReturn
    ) {
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            if error != kIOReturnSuccess {
                AppLog.shared.append("[BT] writeComplete 返回错误：code=\(error)")
                self.writeQueue.removeAll()
                self.isWritingChunk = false
                return
            }
            self.isWritingChunk = false
            self.pumpWriteQueueOnMain()
        }
    }

    @objc func rfcommChannelClosed(_ rfcommChannel: IOBluetoothRFCOMMChannel!) {
        lock.lock()
        let isCurrent = (activeChannel == rfcommChannel)
        if isCurrent {
            activeChannel = nil
            activePeerAddress = ""
            decoder.reset()
        }
        let callbacks = isCurrent ? pendingCommandCallbacks : [:]
        if isCurrent {
            pendingCommandCallbacks.removeAll()
        }
        lock.unlock()

        if isCurrent {
            decodeQueue.async { [weak self] in
                self?.abortIncomingFileIfNeeded(reason: "蓝牙连接已断开")
            }
            DispatchQueue.main.async {
                self.writeQueue.removeAll()
                self.isWritingChunk = false
            }
            AppState.shared.setBluetoothState(serverReady: sdpServiceRecord != nil, connected: false, peerAddress: nil)
            AppLog.shared.append("[BT] 手机蓝牙 RFCOMM 连接已断开")
            for (_, cb) in callbacks {
                DispatchQueue.main.async {
                    cb(.failure(PhoneCommandClient.CommandError.notConnected))
                }
            }
        }
    }

    // MARK: - 帧分发与主线程串行分片写入

    private func handleDecodedFrame(_ frame: BluetoothFrameDecoder.Frame, peerAddress: String) {
        switch frame.type {
        case BluetoothFrameType.fileHeader.rawValue:
            handleIncomingFileHeader(frame.payload)
            return
        case BluetoothFrameType.fileChunk.rawValue:
            handleIncomingFileChunk(frame.payload)
            return
        case BluetoothFrameType.jsonMessage.rawValue:
            break
        default:
            return
        }
        guard let rawLine = String(data: frame.payload, encoding: .utf8)?
            .trimmingCharacters(in: .whitespacesAndNewlines),
              !rawLine.isEmpty else {
            return
        }

        let msgType = Protocol.peekType(rawLine)
        if msgType == Protocol.typeCommandAck {
            handleCommandAck(rawLine: rawLine)
            return
        }

        MessageDispatcher.shared.handle(
            rawLine: rawLine,
            source: .bluetooth(address: peerAddress),
            sendReply: { [weak self] replyJsonData in
                self?.sendJsonFrame(replyJsonData)
            }
        )
    }

    private func handleIncomingFileHeader(_ payload: Data) {
        guard let header = try? JSONDecoder().decode(BluetoothFileHeaderPayload.self, from: payload) else {
            sendFileAck(transferId: "", status: "error", savedPath: nil, message: "文件头解析失败")
            return
        }

        guard TrustStore.shared.isTrusted(deviceId: header.deviceId, token: header.authToken) else {
            AppLog.shared.append("[BT] 已拦截未信任设备的蓝牙文件传输：\(header.fromDevice)")
            sendFileAck(transferId: header.transferId, status: "error", savedPath: nil, message: "设备未信任或令牌已失效")
            return
        }

        guard header.fileSize >= 0, header.fileSize <= maxBluetoothFileBytes else {
            let maxMb = maxBluetoothFileBytes / (1024 * 1024)
            AppLog.shared.append("[BT] 蓝牙文件超出大小上限（\(maxMb) MB）：\(header.fileName)")
            sendFileAck(transferId: header.transferId, status: "error", savedPath: nil, message: "蓝牙单文件上限为 \(maxMb) MB，大文件请切换局域网模式")
            return
        }

        abortIncomingFileIfNeeded(reason: "被新的蓝牙文件传输替代")

        FileTransferService.shared.ensureReceiveDirectory()
        let safeName = FileTransferService.shared.sanitizeFileName(header.fileName)
        let finalURL = FileTransferService.shared.uniqueDestinationURL(for: safeName)
        let partURL = finalURL.appendingPathExtension("btpart.\(UUID().uuidString.prefix(8))")

        let created = FileManager.default.createFile(atPath: partURL.path, contents: nil)
        guard created, let handle = try? FileHandle(forWritingTo: partURL) else {
            sendFileAck(transferId: header.transferId, status: "error", savedPath: nil, message: "Mac 端无法创建目标文件")
            return
        }

        let uiID = UUID()
        let isDeflate = (header.encoding?.lowercased() == "deflate")
        let session = IncomingBluetoothFile(
            transferId: header.transferId,
            uiTransferID: uiID,
            fileName: safeName,
            fileSize: header.fileSize,
            fromDevice: header.fromDevice,
            isDeflateEncoded: isDeflate,
            partURL: partURL,
            finalURL: finalURL,
            fileHandle: handle
        )
        activeIncomingFile = session

        let item = FileTransferItem(
            id: uiID,
            direction: .incoming,
            peerDevice: "\(header.fromDevice) · 蓝牙",
            fileName: safeName,
            totalBytes: header.fileSize,
            transferredBytes: 0,
            status: .inProgress,
            localURL: nil,
            timestamp: Date()
        )
        AppState.shared.upsertFileTransfer(item)
        let encNote = isDeflate ? " · 压缩加速" : ""
        AppLog.shared.append("[BT] 开始接收来自 \(header.fromDevice) 的蓝牙文件：\(safeName)（\(ByteCountFormatter.string(fromByteCount: header.fileSize, countStyle: .file))\(encNote)）")

        if header.fileSize == 0 {
            finalizeIncomingFile(session)
        }
    }

    private func handleIncomingFileChunk(_ payload: Data) {
        guard let session = activeIncomingFile else { return }
        guard session.fileHandle != nil else {
            abortIncomingFileIfNeeded(reason: "文件写入句柄不可用")
            return
        }

        let decodedPayload: Data
        if session.isDeflateEncoded {
            do {
                decodedPayload = try (payload as NSData).decompressed(using: .zlib) as Data
            } catch {
                let tid = session.transferId
                session.cleanupOnFailure()
                activeIncomingFile = nil
                AppState.shared.finishFileTransfer(id: session.uiTransferID, status: .failed("蓝牙压缩块解压失败"))
                sendFileAck(transferId: tid, status: "error", savedPath: nil, message: "蓝牙压缩块解压失败：\(error.localizedDescription)")
                return
            }
        } else {
            decodedPayload = payload
        }

        let remaining = session.fileSize - session.receivedBytes
        let writeCount = min(Int64(decodedPayload.count), remaining)
        if writeCount > 0 {
            let slice = decodedPayload.prefix(Int(writeCount))
            do {
                session.writeBuffer.append(slice)
                if session.writeBuffer.count >= 64 * 1024 {
                    try session.flushWriteBuffer()
                }
                session.receivedBytes += writeCount
                let now = Date()
                if now.timeIntervalSince(session.lastProgressUpdateAt) >= 0.15 || session.receivedBytes >= session.fileSize {
                    session.lastProgressUpdateAt = now
                    AppState.shared.updateFileTransferProgress(id: session.uiTransferID, transferredBytes: session.receivedBytes)
                }
            } catch {
                let tid = session.transferId
                session.cleanupOnFailure()
                activeIncomingFile = nil
                AppState.shared.finishFileTransfer(id: session.uiTransferID, status: .failed(error.localizedDescription))
                sendFileAck(transferId: tid, status: "error", savedPath: nil, message: error.localizedDescription)
                return
            }
        }

        if session.receivedBytes >= session.fileSize {
            finalizeIncomingFile(session)
        }
    }

    private func finalizeIncomingFile(_ session: IncomingBluetoothFile) {
        do {
            try session.flushWriteBuffer()
            try session.fileHandle?.close()
            session.fileHandle = nil
            activeIncomingFile = nil

            if FileManager.default.fileExists(atPath: session.finalURL.path) {
                try FileManager.default.removeItem(at: session.finalURL)
            }
            try FileManager.default.moveItem(at: session.partURL, to: session.finalURL)
            AppState.shared.finishFileTransfer(
                id: session.uiTransferID,
                status: .completed,
                transferredBytes: session.receivedBytes,
                localURL: session.finalURL
            )
            AppLog.shared.append("[BT] 蓝牙文件接收完成：\(session.finalURL.path)")
            sendFileAck(transferId: session.transferId, status: "ok", savedPath: session.finalURL.path, message: nil)
        } catch {
            activeIncomingFile = nil
            session.cleanupOnFailure()
            AppState.shared.finishFileTransfer(id: session.uiTransferID, status: .failed(error.localizedDescription))
            AppLog.shared.append("[BT] 蓝牙文件保存失败：\(error.localizedDescription)")
            sendFileAck(transferId: session.transferId, status: "error", savedPath: nil, message: error.localizedDescription)
        }
    }

    private func abortIncomingFileIfNeeded(reason: String) {
        guard let session = activeIncomingFile else { return }
        activeIncomingFile = nil
        session.cleanupOnFailure()
        AppState.shared.finishFileTransfer(id: session.uiTransferID, status: .failed(reason))
    }

    private func sendFileAck(transferId: String, status: String, savedPath: String?, message: String?) {
        let ack = BluetoothFileAckPayload(
            transferId: transferId,
            status: status,
            savedPath: savedPath,
            message: message
        )
        guard let data = try? JSONEncoder().encode(ack) else { return }
        sendFrame(type: .fileAck, payload: data)
    }

    private func handleCommandAck(rawLine: String) {
        guard let data = rawLine.data(using: .utf8),
              let ack = try? JSONDecoder().decode(CommandAck.self, from: data) else {
            return
        }
        guard let reqId = ack.reqId else { return }

        lock.lock()
        let callback = pendingCommandCallbacks.removeValue(forKey: reqId)
        lock.unlock()

        guard let callback else { return }
        DispatchQueue.main.async {
            if ack.status == "ok" {
                callback(.success(ack))
            } else {
                callback(.failure(PhoneCommandClient.CommandError.remoteError(ack.message ?? "手机拒绝执行指令")))
            }
        }
    }

    func sendCommand<T: Encodable>(
        _ payload: T,
        reqId: String,
        timeoutSeconds: TimeInterval = 4.0,
        completion: ((Result<CommandAck, Error>) -> Void)?
    ) {
        guard isConnected else {
            DispatchQueue.main.async {
                completion?(.failure(PhoneCommandClient.CommandError.notConnected))
            }
            return
        }
        guard let jsonData = try? JSONEncoder().encode(payload) else {
            DispatchQueue.main.async {
                completion?(.failure(PhoneCommandClient.CommandError.encodeFailed))
            }
            return
        }

        if let completion {
            lock.lock()
            pendingCommandCallbacks[reqId] = completion
            lock.unlock()

            DispatchQueue.main.asyncAfter(deadline: .now() + timeoutSeconds) { [weak self] in
                guard let self else { return }
                self.lock.lock()
                let cb = self.pendingCommandCallbacks.removeValue(forKey: reqId)
                self.lock.unlock()
                if let cb {
                    cb(.failure(PhoneCommandClient.CommandError.timeout))
                }
            }
        }

        sendJsonFrame(jsonData)
    }

    func sendJsonFrame(_ jsonData: Data) {
        sendFrame(type: .jsonMessage, payload: jsonData)
    }

    private func sendFrame(type: BluetoothFrameType, payload: Data) {
        let frame = BluetoothFrameCodec.encode(type: type, payload: payload)
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            self.lock.lock()
            let channel = self.activeChannel
            self.lock.unlock()

            guard let channel, channel.isOpen() else {
                AppLog.shared.append("[BT] 写回失败：通道未打开")
                return
            }

            let mtu = max(64, Int(channel.getMTU()))
            var offset = 0
            while offset < frame.count {
                let end = min(offset + mtu, frame.count)
                self.writeQueue.append(Data(frame[offset..<end]))
                offset = end
            }
            self.pumpWriteQueueOnMain()
        }
    }

    private func pumpWriteQueueOnMain() {
        guard !isWritingChunk, !writeQueue.isEmpty else { return }
        lock.lock()
        let channel = activeChannel
        lock.unlock()

        guard let channel, channel.isOpen() else {
            writeQueue.removeAll()
            return
        }

        let nextChunk = writeQueue.removeFirst()
        isWritingChunk = true
        var bytes = [UInt8](nextChunk)
        let ret = channel.writeAsync(&bytes, length: UInt16(bytes.count), refcon: nil)
        if ret != kIOReturnSuccess {
            AppLog.shared.append("[BT] writeAsync 失败（code=\(ret)，len=\(bytes.count)）")
            isWritingChunk = false
            writeQueue.removeAll()
        } else if writeQueue.isEmpty {
            AppLog.shared.append("[BT] writeAsync 已提交最后一片（\(bytes.count) bytes）")
        }
    }
}
