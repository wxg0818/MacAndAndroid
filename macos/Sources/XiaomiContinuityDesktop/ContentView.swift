import AppKit
import SwiftUI
import UniformTypeIdentifiers

struct ContentView: View {
    @ObservedObject private var state = AppState.shared
    @ObservedObject private var log = AppLog.shared

    var body: some View {
        NavigationSplitView {
            List(SidebarTab.allCases, selection: $state.selectedTab) { tab in
                HStack {
                    Label(tab.rawValue, systemImage: tab.systemImage)
                    Spacer()
                    if tab == .notifications && !state.notifications.isEmpty {
                        Text("\(state.notifications.count)")
                            .font(.caption2.bold())
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(Color.accentColor.opacity(0.18), in: Capsule())
                    }
                }
                .tag(tab)
            }
            .navigationSplitViewColumnWidth(min: 170, ideal: 190, max: 220)
            .safeAreaInset(edge: .bottom) {
                sidebarStatusFooter
            }
        } detail: {
            Group {
                switch state.selectedTab {
                case .overview:
                    OverviewPane(state: state, onJumpToNotifications: { state.selectedTab = .notifications })
                case .notifications:
                    NotificationsPane(state: state)
                case .files:
                    FilesPane(state: state)
                case .logs:
                    LogsPane(log: log)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        }
        .frame(minWidth: 720, minHeight: 460)
        .sheet(item: $state.activeNotificationDetail) { item in
            NotificationDetailSheet(item: item)
        }
        .sheet(item: $state.pendingPairing) { request in
            PairingApprovalSheet(request: request)
        }
    }

    private var sidebarStatusFooter: some View {
        VStack(alignment: .leading, spacing: 6) {
            Divider()
            HStack(spacing: 6) {
                Circle()
                    .fill(state.discoveryReady && state.messageReady ? Color.green : Color.orange)
                    .frame(width: 8, height: 8)
                Text(state.discoveryReady && state.messageReady ? "局域网服务运行中" : "服务初始化中…")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            Text(state.hostName)
                .font(.caption2)
                .foregroundStyle(.tertiary)
                .lineLimit(1)
        }
        .padding(.horizontal, 14)
        .padding(.bottom, 12)
    }
}

// MARK: - 设备概览

private struct OverviewPane: View {
    @ObservedObject var state: AppState
    let onJumpToNotifications: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                HStack(alignment: .center) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("MacToAndroid")
                            .font(.title.bold())
                        Text("局域网设备互联工作台 · \(state.hostName)")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    StatusPill(
                        text: state.lastConnectedDevice != nil ? "已收到设备通信" : "等待手机发现",
                        color: state.lastConnectedDevice != nil ? .green : .blue
                    )
                }

                // 设备连接状态卡片
                CardContainer {
                    HStack(spacing: 16) {
                        Image(systemName: "iphone.radiowaves.left.and.right")
                            .font(.system(size: 32))
                            .foregroundStyle(Color.accentColor)
                            .frame(width: 52, height: 52)
                            .background(Color.accentColor.opacity(0.12), in: RoundedRectangle(cornerRadius: 12))

                        VStack(alignment: .leading, spacing: 4) {
                            Text(state.lastConnectedDevice ?? "尚未连接小米手机")
                                .font(.headline)
                            if let lastSeen = state.lastSeenAt {
                                Text("最近活跃：\(lastSeen.formatted(date: .omitted, time: .standard))")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            } else {
                                Text("请确保手机与 Mac 在同一 Wi-Fi 下，在手机端点击「扫描发现 Mac」")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                        Spacer()
                    }
                }

                // 能力状态网格
                Text("当前服务与能力")
                    .font(.headline)

                LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 12) {
                    ServiceMetricCard(
                        icon: "dot.radiowaves.left.and.right",
                        title: "局域网发现",
                        value: "UDP :\(Protocol.discoveryPort)",
                        status: state.discoveryReady ? "监听中" : "未就绪",
                        isActive: state.discoveryReady
                    )
                    ServiceMetricCard(
                        icon: "bell.badge",
                        title: "消息与通知接收",
                        value: "TCP :\(Protocol.messagePort)",
                        status: state.messageReady ? "监听中" : "未就绪",
                        isActive: state.messageReady
                    )
                    ServiceMetricCard(
                        icon: "arrow.left.arrow.right.square",
                        title: "文件直传通道",
                        value: "TCP :\(Protocol.filePort)",
                        status: state.fileServerReady ? "监听中" : "未就绪",
                        isActive: state.fileServerReady
                    )
                    ServiceMetricCard(
                        icon: "menubar.rectangle",
                        title: "菜单栏后台常驻",
                        value: "MenuBarExtra",
                        status: "规划中",
                        isActive: false
                    )
                }

                // 已信任设备管理
                HStack {
                    Text("已信任设备（\(state.trustedDevices.count)）")
                        .font(.headline)
                    Spacer()
                }

                if state.trustedDevices.isEmpty {
                    CardContainer {
                        Text("暂无已信任设备。手机首次发起连接时，本机会弹出 6 位核对码确认框，确认后自动加入信任列表。")
                            .font(.callout)
                            .foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                } else {
                    VStack(spacing: 8) {
                        ForEach(state.trustedDevices) { device in
                            CardContainer {
                                HStack {
                                    Image(systemName: "checkmark.shield.fill")
                                        .foregroundStyle(.green)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(device.name)
                                            .font(.subheadline.weight(.semibold))
                                        Text("IP：\(device.lastIp) · 信任于 \(device.trustedAt.formatted(date: .abbreviated, time: .shortened))")
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                    }
                                    Spacer()
                                    Button("移除信任") {
                                        state.revokeTrustedDevice(deviceId: device.id)
                                    }
                                    .controlSize(.small)
                                }
                            }
                        }
                    }
                }

                // 最近通知预览
                HStack {
                    Text("最近收到的通知")
                        .font(.headline)
                    Spacer()
                    if !state.notifications.isEmpty {
                        Button("查看全部", action: onJumpToNotifications)
                            .buttonStyle(.link)
                    }
                }

                if state.notifications.isEmpty {
                    CardContainer {
                        Text("暂无消息。在手机端发送一条测试消息后，这里和系统通知栏会同步显示。")
                            .font(.callout)
                            .foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                } else {
                    VStack(spacing: 8) {
                        ForEach(state.notifications.prefix(3)) { item in
                            NotificationRowCard(item: item)
                        }
                    }
                }
            }
            .padding(24)
        }
    }
}

// MARK: - 手机通知

private struct NotificationsPane: View {
    @ObservedObject var state: AppState

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    Text("手机通知")
                        .font(.title2.bold())
                    Text("来自手机端的测试消息及后续转发的系统通知都会汇总在这里")
                        .font(.callout)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                if !state.notifications.isEmpty {
                    Button("清空列表") {
                        state.clearNotifications()
                    }
                }
            }

            Divider()

            if state.notificationAuthStatus == .denied || state.notificationAuthStatus == .notDetermined {
                CardContainer {
                    HStack(spacing: 12) {
                        Image(systemName: "bell.badge.slash")
                            .foregroundStyle(.orange)
                        VStack(alignment: .leading, spacing: 2) {
                            Text("系统通知权限未开启")
                                .font(.subheadline.weight(.semibold))
                            Text("请在 macOS「系统设置 → 通知 → MacToAndroid」中开启允许通知，以便收到手机消息时实时弹出横幅。")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        Spacer()
                        Button("去系统设置") {
                            NotificationCenterManager.shared.openSystemNotificationSettings()
                        }
                        Button("刷新状态") {
                            NotificationCenterManager.shared.refreshAuthorizationStatus()
                        }
                    }
                }
            } else if state.notificationAuthStatus == .fallbackCli {
                CardContainer {
                    HStack(spacing: 12) {
                        Image(systemName: "terminal")
                            .foregroundStyle(.orange)
                        Text("当前通过裸命令行运行，通知已降级为 osascript；请使用安装后的 .app 或 ./scripts/run-macos-app.sh 启动，以支持点击横幅查看全文。")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
            }

            if state.notifications.isEmpty {
                VStack(spacing: 10) {
                    Image(systemName: "bell.slash")
                        .font(.system(size: 36))
                        .foregroundStyle(.tertiary)
                    Text("还没有收到手机通知")
                        .font(.headline)
                        .foregroundStyle(.secondary)
                    Text("保持 Mac 端运行，在手机端发送消息即可实时弹出并记录在这里。")
                        .font(.caption)
                        .foregroundStyle(.tertiary)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView {
                    LazyVStack(spacing: 10) {
                        ForEach(state.notifications) { item in
                            NotificationRowCard(item: item)
                        }
                    }
                }
            }
        }
        .padding(24)
    }
}

// MARK: - 文件互传

private struct FilesPane: View {
    @ObservedObject var state: AppState
    @State private var manualPeerHost: String = ""
    @State private var isDropTargeted: Bool = false

    private var effectivePeerHost: String {
        let trimmed = manualPeerHost.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmed.isEmpty { return trimmed }
        return state.lastPeerHost ?? ""
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    Text("文件互传")
                        .font(.title2.bold())
                    Text("局域网 TCP :\(Protocol.filePort) 点对点流式直传，支持手机 ↔ Mac 双向发送")
                        .font(.callout)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Button("打开接收目录") {
                    FileTransferService.shared.ensureReceiveDirectory()
                    NSWorkspace.shared.open(FileTransferService.shared.receiveDirectory)
                }
                if !state.fileTransfers.isEmpty {
                    Button("清空记录") {
                        state.clearFileTransfers()
                    }
                }
            }

            // 目标手机地址栏（手机发现/发消息后会自动填充，也可手动输入）
            CardContainer {
                HStack(spacing: 12) {
                    Label("目标手机 IP", systemImage: "iphone")
                        .font(.callout.weight(.medium))
                    TextField(
                        state.lastPeerHost ?? "请先在手机端点击「扫描发现 Mac」，或手动输入手机 IP",
                        text: $manualPeerHost
                    )
                    .textFieldStyle(.roundedBorder)
                    .frame(maxWidth: 280)

                    if let detected = state.lastPeerHost, !detected.isEmpty {
                        StatusPill(text: "已识别 \(detected)", color: .green)
                    } else {
                        StatusPill(text: "等待识别", color: .orange)
                    }
                    Spacer()
                }
            }

            // 拖拽 / 选择文件发送区
            VStack(spacing: 12) {
                Image(systemName: isDropTargeted ? "arrow.down.doc.fill" : "arrow.up.doc.on.clipboard")
                    .font(.system(size: 34))
                    .foregroundStyle(isDropTargeted ? Color.green : Color.accentColor)
                Text(isDropTargeted ? "松开鼠标立即发送到手机" : "拖拽文件到此处，或点击按钮选择文件发送到手机")
                    .font(.headline)
                Text(effectivePeerHost.isEmpty
                     ? "未识别到手机 IP：请先在手机端点击「扫描发现 Mac」或上方手动填入手机 IP"
                     : "将直传至 \(effectivePeerHost):\(Protocol.filePort)")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Button("选择文件发送到手机…") {
                    pickAndSendFiles()
                }
                .disabled(effectivePeerHost.isEmpty)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 24)
            .background(
                RoundedRectangle(cornerRadius: 12)
                    .fill(isDropTargeted ? Color.accentColor.opacity(0.08) : Color.clear)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 12)
                    .strokeBorder(
                        style: StrokeStyle(lineWidth: 1.5, dash: [6])
                    )
                    .foregroundStyle(isDropTargeted ? Color.accentColor : Color.secondary.opacity(0.35))
            )
            .onDrop(of: [UTType.fileURL], isTargeted: $isDropTargeted) { providers in
                handleDrop(providers: providers)
            }

            // 传输记录列表
            Text("传输记录（接收保存至 ~/Downloads/XiaomiContinuity）")
                .font(.headline)

            if state.fileTransfers.isEmpty {
                CardContainer {
                    Text("暂无文件传输记录。你可以从手机端选择文件发到 Mac，或将 Mac 文件拖到上方区域发给手机。")
                        .font(.callout)
                        .foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                Spacer()
            } else {
                ScrollView {
                    LazyVStack(spacing: 10) {
                        ForEach(state.fileTransfers) { item in
                            FileTransferRowCard(item: item)
                        }
                    }
                }
            }
        }
        .padding(24)
    }

    private func pickAndSendFiles() {
        let host = effectivePeerHost
        guard !host.isEmpty else { return }
        let panel = NSOpenPanel()
        panel.canChooseFiles = true
        panel.canChooseDirectories = false
        panel.allowsMultipleSelection = true
        panel.prompt = "发送到手机"
        if panel.runModal() == .OK {
            for url in panel.urls {
                FileTransferService.shared.sendFile(url: url, toHost: host)
            }
        }
    }

    private func handleDrop(providers: [NSItemProvider]) -> Bool {
        let host = effectivePeerHost
        guard !host.isEmpty else {
            AppLog.shared.append("拖拽发送取消：尚未获取目标手机 IP")
            return false
        }
        var handled = false
        for provider in providers where provider.hasItemConformingToTypeIdentifier(UTType.fileURL.identifier) {
            handled = true
            provider.loadItem(forTypeIdentifier: UTType.fileURL.identifier, options: nil) { item, error in
                if let error {
                    AppLog.shared.append("读取拖拽文件失败：\(error.localizedDescription)")
                    return
                }
                let rawURL: URL?
                if let data = item as? Data {
                    rawURL = URL(dataRepresentation: data, relativeTo: nil)
                } else if let directURL = item as? URL {
                    rawURL = directURL
                } else if let nsURL = item as? NSURL {
                    rawURL = nsURL as URL
                } else if let pathStr = item as? String {
                    rawURL = URL(string: pathStr) ?? URL(fileURLWithPath: pathStr)
                } else {
                    rawURL = nil
                }
                if let fileURL = rawURL?.standardizedFileURL, fileURL.isFileURL {
                    FileTransferService.shared.sendFile(url: fileURL, toHost: host)
                } else {
                    AppLog.shared.append("拖拽项不是有效的本地文件 URL")
                }
            }
        }
        return handled
    }
}

private struct FileTransferRowCard: View {
    let item: FileTransferItem

    var body: some View {
        CardContainer {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 10) {
                    Image(systemName: item.direction == .incoming ? "arrow.down.circle.fill" : "arrow.up.circle.fill")
                        .foregroundStyle(item.direction == .incoming ? Color.green : Color.accentColor)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(item.fileName)
                            .font(.subheadline.weight(.semibold))
                            .lineLimit(1)
                        Text("\(item.direction == .incoming ? "来自" : "发往") \(item.peerDevice) · \(ByteCountFormatter.string(fromByteCount: item.totalBytes, countStyle: .file))")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    statusView
                }

                if item.status == .inProgress {
                    ProgressView(value: item.progress)
                }

                if case .failed(let reason) = item.status {
                    Text(reason)
                        .font(.caption)
                        .foregroundStyle(.red)
                        .textSelection(.enabled)
                }

                if case .completed = item.status, let url = item.localURL {
                    HStack(spacing: 10) {
                        Button("在访达中显示") {
                            NSWorkspace.shared.activateFileViewerSelecting([url])
                        }
                        .controlSize(.small)
                        Button("打开") {
                            NSWorkspace.shared.open(url)
                        }
                        .controlSize(.small)
                        Spacer()
                        Text(item.timestamp.formatted(date: .omitted, time: .standard))
                            .font(.caption2)
                            .foregroundStyle(.tertiary)
                    }
                }
            }
        }
    }

    @ViewBuilder
    private var statusView: some View {
        switch item.status {
        case .inProgress:
            Text("\(Int(item.progress * 100))%")
                .font(.caption.monospacedDigit())
                .foregroundStyle(.secondary)
        case .completed:
            Text("已完成")
                .font(.caption.weight(.medium))
                .foregroundStyle(.green)
        case .failed(let reason):
            Text("失败：\(reason)")
                .font(.caption)
                .foregroundStyle(.red)
                .lineLimit(1)
        }
    }
}

// MARK: - 运行日志

private struct LogsPane: View {
    @ObservedObject var log: AppLog

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    Text("运行日志")
                        .font(.title2.bold())
                    Text("底层网络发现、消息接收与通知触发的实时记录")
                        .font(.callout)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Button("清空日志") {
                    log.clear()
                }
                .disabled(log.lines.isEmpty)
            }

            Divider()

            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 4) {
                        ForEach(log.lines.indices, id: \.self) { index in
                            Text(log.lines[index])
                                .font(.system(.caption, design: .monospaced))
                                .textSelection(.enabled)
                                .id(index)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(10)
                }
                .background(Color(nsColor: .textBackgroundColor), in: RoundedRectangle(cornerRadius: 8))
                .overlay(
                    RoundedRectangle(cornerRadius: 8)
                        .strokeBorder(Color.secondary.opacity(0.2))
                )
                .onChange(of: log.lines.count) { count in
                    if count > 0 {
                        proxy.scrollTo(count - 1, anchor: .bottom)
                    }
                }
            }
        }
        .padding(24)
    }
}

// MARK: - 通用小组件

private struct CardContainer<Content: View>: View {
    @ViewBuilder let content: Content

    var body: some View {
        content
            .padding(14)
            .background(Color(nsColor: .controlBackgroundColor), in: RoundedRectangle(cornerRadius: 12))
            .overlay(
                RoundedRectangle(cornerRadius: 12)
                    .strokeBorder(Color.secondary.opacity(0.15))
            )
    }
}

private struct StatusPill: View {
    let text: String
    let color: Color

    var body: some View {
        HStack(spacing: 6) {
            Circle()
                .fill(color)
                .frame(width: 7, height: 7)
            Text(text)
                .font(.caption.weight(.medium))
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 5)
        .background(color.opacity(0.14), in: Capsule())
    }
}

private struct ServiceMetricCard: View {
    let icon: String
    let title: String
    let value: String
    let status: String
    let isActive: Bool

    var body: some View {
        CardContainer {
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    Image(systemName: icon)
                        .foregroundStyle(isActive ? Color.accentColor : .secondary)
                    Spacer()
                    Text(status)
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(isActive ? .green : .secondary)
                }
                Text(title)
                    .font(.subheadline.weight(.semibold))
                Text(value)
                    .font(.system(.caption, design: .monospaced))
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

private struct NotificationRowCard: View {
    let item: ReceivedNotificationItem

    var body: some View {
        Button {
            AppState.shared.openNotificationDetail(item)
        } label: {
            CardContainer {
                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        Label(item.displayTitle, systemImage: item.appName != nil ? "bell.badge" : "iphone")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(Color.accentColor)
                            .lineLimit(1)
                        Spacer()
                        Text(item.receivedAt.formatted(date: .omitted, time: .standard))
                            .font(.caption2)
                            .foregroundStyle(.tertiary)
                        Image(systemName: "chevron.right")
                            .font(.caption2)
                            .foregroundStyle(.tertiary)
                    }
                    Text(item.text)
                        .font(.body)
                        .foregroundStyle(.primary)
                        .lineLimit(3)
                        .multilineTextAlignment(.leading)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .buttonStyle(.plain)
    }
}

private struct NotificationDetailSheet: View {
    let item: ReceivedNotificationItem
    @Environment(\.dismiss) private var dismiss
    @State private var copiedHint: String? = nil

    private var detectedVerificationCode: String? {
        let pattern = #"(?<!\d)(\d{4,8})(?!\d)"#
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return nil }
        let range = NSRange(item.text.startIndex..<item.text.endIndex, in: item.text)
        guard let match = regex.firstMatch(in: item.text, options: [], range: range),
              let codeRange = Range(match.range(at: 1), in: item.text) else {
            return nil
        }
        return String(item.text[codeRange])
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 4) {
                    Label(item.displayTitle, systemImage: item.appName != nil ? "bell.badge" : "iphone")
                        .font(.headline)
                        .foregroundStyle(Color.accentColor)
                    Text("设备：\(item.fromDevice) · 接收时间：\(item.receivedAt.formatted(date: .abbreviated, time: .standard))")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Button("关闭") {
                    dismiss()
                }
                .keyboardShortcut(.cancelAction)
            }

            Divider()

            ScrollView {
                Text(item.text)
                    .font(.body)
                    .textSelection(.enabled)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(12)
            }
            .frame(minHeight: 160, maxHeight: 320)
            .background(Color(nsColor: .textBackgroundColor), in: RoundedRectangle(cornerRadius: 10))
            .overlay(
                RoundedRectangle(cornerRadius: 10)
                    .strokeBorder(Color.secondary.opacity(0.2))
            )

            HStack(spacing: 10) {
                Button {
                    copyToPasteboard(item.text, hint: "已复制全文")
                } label: {
                    Label("复制全文", systemImage: "doc.on.doc")
                }
                .buttonStyle(.borderedProminent)

                if let code = detectedVerificationCode {
                    Button {
                        copyToPasteboard(code, hint: "已复制验证码 \(code)")
                    } label: {
                        Label("复制验证码：\(code)", systemImage: "key")
                    }
                    .buttonStyle(.bordered)
                }

                Spacer()

                if let copiedHint {
                    Text(copiedHint)
                        .font(.caption)
                        .foregroundStyle(.green)
                }
            }
        }
        .padding(22)
        .frame(width: 500)
    }

    private func copyToPasteboard(_ text: String, hint: String) {
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(text, forType: .string)
        copiedHint = hint
        DispatchQueue.main.asyncAfter(deadline: .now() + 2) {
            if copiedHint == hint {
                copiedHint = nil
            }
        }
    }
}

private struct PairingApprovalSheet: View {
    let request: PendingPairingRequest

    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            HStack(spacing: 12) {
                Image(systemName: "iphone.and.arrow.forward")
                    .font(.system(size: 28))
                    .foregroundStyle(Color.accentColor)
                    .frame(width: 48, height: 48)
                    .background(Color.accentColor.opacity(0.12), in: RoundedRectangle(cornerRadius: 12))
                VStack(alignment: .leading, spacing: 4) {
                    Text("新设备请求连接")
                        .font(.title3.bold())
                    Text("请核对手机端显示的 6 位验证码后决定是否允许连接")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }

            CardContainer {
                VStack(alignment: .leading, spacing: 10) {
                    HStack {
                        Text("设备名称")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        Spacer()
                        Text(request.phoneName)
                            .font(.subheadline.weight(.semibold))
                    }
                    HStack {
                        Text("局域网 IP")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        Spacer()
                        Text(request.phoneIp)
                            .font(.system(.caption, design: .monospaced))
                    }
                    Divider()
                    HStack {
                        Text("6 位核对码")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        Spacer()
                        Text(request.pairingCode)
                            .font(.system(size: 26, weight: .bold, design: .monospaced))
                            .foregroundStyle(Color.accentColor)
                    }
                }
            }

            HStack(spacing: 12) {
                Button("拒绝连接") {
                    AppState.shared.clearPendingPairing(matching: request.id)
                    request.resolve(approved: false, reason: "Mac 端拒绝了此次连接")
                }
                .keyboardShortcut(.cancelAction)

                Spacer()

                Button("信任并允许") {
                    AppState.shared.clearPendingPairing(matching: request.id)
                    request.resolve(approved: true)
                }
                .buttonStyle(.borderedProminent)
                .keyboardShortcut(.defaultAction)
            }
        }
        .padding(24)
        .frame(width: 440)
    }
}
