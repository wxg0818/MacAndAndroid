import AppKit
import SwiftUI
import UniformTypeIdentifiers

struct DiagnosticsPane: View {
    @ObservedObject var state: AppState
    @ObservedObject var log: AppLog
    @State private var copiedFeedback: Bool = false
    @State private var exportHint: String? = nil

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: DesignTokens.cardSpacing) {
                // 1. 服务监听状态表
            GlassCard(padding: 16) {
                VStack(alignment: .leading, spacing: 10) {
                    Text("本地服务监听状态")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(DesignTokens.textPrimary)

                    HStack {
                        Text("服务").frame(maxWidth: .infinity, alignment: .leading)
                        Text("状态").frame(width: 100, alignment: .leading)
                        Text("端口 / 类型").frame(width: 130, alignment: .trailing)
                    }
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(DesignTokens.textSecondary)

                    Divider()

                    DiagnosticServiceRow(
                        name: "局域网发现",
                        isActive: state.discoveryReady,
                        activeText: "监听中",
                        inactiveText: "未就绪",
                        portText: "UDP \(Protocol.discoveryPort)"
                    )
                    DiagnosticServiceRow(
                        name: "消息通信",
                        isActive: state.messageReady,
                        activeText: "监听中",
                        inactiveText: "未就绪",
                        portText: "TCP \(Protocol.messagePort)"
                    )
                    DiagnosticServiceRow(
                        name: "文件传输",
                        isActive: state.fileServerReady,
                        activeText: "监听中",
                        inactiveText: "未就绪",
                        portText: "TCP \(Protocol.filePort)"
                    )
                    DiagnosticServiceRow(
                        name: "蓝牙直连",
                        isActive: state.bluetoothServerReady,
                        activeText: state.bluetoothConnected ? "已连接" : "监听中",
                        inactiveText: "未启用",
                        portText: "RFCOMM SPP"
                    )
                    DiagnosticServiceRow(
                        name: "菜单栏服务",
                        isActive: state.menuBarReady,
                        activeText: "运行中",
                        inactiveText: "未启用",
                        portText: "MenuBarExtra"
                    )
                }
            }

            // 2. 连接质量与链路诊断指标
            GlassCard(padding: 16) {
                VStack(alignment: .leading, spacing: 10) {
                    Text("连接诊断指标")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(DesignTokens.textPrimary)

                    LazyVGrid(
                        columns: Array(repeating: GridItem(.flexible(), spacing: 12), count: 3),
                        spacing: 10
                    ) {
                        DiagnosticMetricBox(
                            label: state.connectionTransport == .bluetooth ? "当前蓝牙地址" : "当前连接 IP",
                            value: state.connectionTransport == .bluetooth
                                ? (state.lastPeerBluetoothAddress ?? "蓝牙直连")
                                : (state.lastPeerHost ?? "--")
                        )
                        DiagnosticMetricBox(
                            label: "当前连接类型",
                            value: state.connectionTransport.rawValue
                        )
                        DiagnosticMetricBox(
                            label: "网络延迟",
                            value: {
                                switch state.connectionStatus {
                                case .connected:
                                    return state.rttMs.map { "\($0) ms" } ?? "获取中"
                                case .offline, .unpaired:
                                    return "--"
                                }
                            }()
                        )
                        DiagnosticMetricBox(
                            label: "最近心跳 / 活跃",
                            value: {
                                guard let ts = state.lastHeartbeatAt ?? state.lastSeenAt else { return "--" }
                                let timeStr = ts.formatted(date: .omitted, time: .standard)
                                if state.lastHeartbeatAt != nil, state.lastHeartbeatTransport != .none {
                                    return "\(timeStr) · \(state.lastHeartbeatTransport.rawValue)"
                                }
                                return timeStr
                            }()
                        )
                        DiagnosticMetricBox(
                            label: "丢包率",
                            value: {
                                switch state.connectionStatus {
                                case .connected:
                                    return state.packetLossRate.map { String(format: "%.1f%%", $0 * 100) } ?? "获取中"
                                case .offline, .unpaired:
                                    return "--"
                                }
                            }()
                        )
                        DiagnosticMetricBox(
                            label: "最近一次连接错误",
                            value: state.lastConnectionError ?? "无"
                        )
                        DiagnosticMetricBox(
                            label: "手机通知监听",
                            value: {
                                switch state.connectionStatus {
                                case .connected:
                                    return state.phoneNotificationListenerBound.map { $0 ? "已绑定" : "未绑定（需重绑）" } ?? "获取中"
                                case .offline, .unpaired:
                                    return "--"
                                }
                            }()
                        )
                    }
                }
            }

            // 3. 实时运行日志
            GlassCard(padding: 16) {
                VStack(alignment: .leading, spacing: 10) {
                    HStack(spacing: 8) {
                        Text("运行日志（\(log.lines.count)）")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(DesignTokens.textPrimary)
                        if let exportHint {
                            Text(exportHint)
                                .font(.caption)
                                .foregroundStyle(DesignTokens.primary)
                                .lineLimit(1)
                        }
                        Spacer()
                        Button(copiedFeedback ? "已复制" : "复制日志") {
                            let text = log.fullText
                            guard !text.isEmpty else { return }
                            NSPasteboard.general.clearContents()
                            NSPasteboard.general.setString(text, forType: .string)
                            copiedFeedback = true
                            DispatchQueue.main.asyncAfter(deadline: .now() + 1.8) {
                                copiedFeedback = false
                            }
                        }
                        .controlSize(.small)
                        .disabled(log.lines.isEmpty)

                        Button("导出日志") {
                            exportLogs()
                        }
                        .controlSize(.small)
                        .disabled(log.lines.isEmpty)

                        Button("清空日志") {
                            log.clear()
                            exportHint = nil
                        }
                        .controlSize(.small)
                        .disabled(log.lines.isEmpty)
                    }

                    ScrollViewReader { proxy in
                        ScrollView {
                            LazyVStack(alignment: .leading, spacing: 4) {
                                ForEach(log.lines.indices, id: \.self) { index in
                                    Text(log.lines[index])
                                        .font(.system(.caption, design: .monospaced))
                                        .foregroundStyle(DesignTokens.textPrimary)
                                        .textSelection(.enabled)
                                        .id(index)
                                }
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(10)
                        }
                        .frame(height: 220)
                        .background(Color(nsColor: .textBackgroundColor), in: RoundedRectangle(cornerRadius: 10))
                        .overlay(
                            RoundedRectangle(cornerRadius: 10)
                                .strokeBorder(Color.secondary.opacity(0.2))
                        )
                        .onChange(of: log.lines.count) { count in
                            if count > 0 {
                                proxy.scrollTo(count - 1, anchor: .bottom)
                            }
                        }
                    }
                }
            }
            }
            .padding(.bottom, 8)
        }
    }

    private func exportLogs() {
        let text = log.fullText
        guard !text.isEmpty else { return }

        let df = DateFormatter()
        df.dateFormat = "yyyyMMdd-HHmmss"
        let defaultName = "mac-to-android-\(df.string(from: Date())).log.txt"

        let panel = NSSavePanel()
        panel.title = "导出 MacToAndroid 运行日志"
        panel.nameFieldStringValue = defaultName
        panel.allowedContentTypes = [.plainText]
        panel.canCreateDirectories = true
        if let downloads = FileManager.default.urls(for: .downloadsDirectory, in: .userDomainMask).first {
            panel.directoryURL = downloads
        }

        if panel.runModal() == .OK, let url = panel.url {
            do {
                try text.write(to: url, atomically: true, encoding: .utf8)
                exportHint = "已导出：\(url.lastPathComponent)"
                AppLog.shared.append("已导出运行日志到：\(url.path)")
            } catch {
                exportHint = "导出失败：\(error.localizedDescription)"
            }
        }
    }
}

private struct DiagnosticServiceRow: View {
    let name: String
    let isActive: Bool
    let activeText: String
    let inactiveText: String
    let portText: String

    var body: some View {
        HStack {
            Text(name)
                .font(.callout.weight(.medium))
                .foregroundStyle(DesignTokens.textPrimary)
                .frame(maxWidth: .infinity, alignment: .leading)

            HStack(spacing: 6) {
                Circle()
                    .fill(isActive ? DesignTokens.success : DesignTokens.warning)
                    .frame(width: 7, height: 7)
                Text(isActive ? activeText : inactiveText)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(isActive ? DesignTokens.success : DesignTokens.warning)
            }
            .frame(width: 100, alignment: .leading)

            Text(portText)
                .font(.system(.caption, design: .monospaced))
                .foregroundStyle(DesignTokens.textSecondary)
                .frame(width: 130, alignment: .trailing)
        }
        .padding(.vertical, 2)
    }
}

private struct DiagnosticMetricBox: View {
    let label: String
    let value: String

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label)
                .font(.caption2)
                .foregroundStyle(DesignTokens.textSecondary)
            Text(value)
                .font(.system(.caption, design: .monospaced).weight(.medium))
                .foregroundStyle(DesignTokens.textPrimary)
                .lineLimit(1)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(10)
        .background(
            Color.primary.opacity(0.03),
            in: RoundedRectangle(cornerRadius: 10, style: .continuous)
        )
    }
}
