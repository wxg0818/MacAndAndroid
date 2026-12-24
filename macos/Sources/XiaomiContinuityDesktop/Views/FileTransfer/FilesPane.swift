import AppKit
import SwiftUI
import UniformTypeIdentifiers

struct FilesPane: View {
    @ObservedObject var state: AppState
    @State private var manualPeerHost: String = ""
    @State private var isDropTargeted: Bool = false

    private var effectivePeerHost: String {
        let trimmed = manualPeerHost.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmed.isEmpty { return trimmed }
        return state.lastPeerHost ?? ""
    }

    var body: some View {
        VStack(alignment: .leading, spacing: DesignTokens.cardSpacing) {
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    Text("文件传输")
                        .font(.title2.bold())
                        .foregroundStyle(DesignTokens.textPrimary)
                    Text("局域网点对点流式直传，支持手机 ↔ Mac 双向发送与拖拽上传")
                        .font(.callout)
                        .foregroundStyle(DesignTokens.textSecondary)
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

            // 目标手机地址栏
            GlassCard(padding: 14) {
                HStack(spacing: 12) {
                    Label("目标手机 IP", systemImage: "iphone")
                        .font(.callout.weight(.medium))
                        .foregroundStyle(DesignTokens.textPrimary)
                    TextField(
                        state.lastPeerHost ?? "请先在手机端连接 Mac，或手动输入手机 IP",
                        text: $manualPeerHost
                    )
                    .textFieldStyle(.roundedBorder)
                    .frame(maxWidth: 280)

                    if let detected = state.lastPeerHost, !detected.isEmpty {
                        StatusBadge(text: "已识别 \(detected)", color: DesignTokens.success)
                    } else {
                        StatusBadge(text: "等待识别", color: DesignTokens.warning)
                    }
                    Spacer()
                }
            }

            // 拖拽 / 选择文件发送区
            VStack(spacing: 12) {
                Image(systemName: isDropTargeted ? "arrow.down.doc.fill" : "arrow.up.doc.on.clipboard")
                    .font(.system(size: 34))
                    .foregroundStyle(isDropTargeted ? DesignTokens.success : DesignTokens.primary)
                Text(isDropTargeted ? "松开鼠标立即发送到手机" : "拖拽文件到此处，或点击按钮选择文件发送到手机")
                    .font(.headline)
                    .foregroundStyle(DesignTokens.textPrimary)
                Text(effectivePeerHost.isEmpty
                     ? "未识别到手机 IP：请先在手机端连接 Mac，或在上方手动填入手机 IP"
                     : "目标设备：\(state.lastConnectedDevice ?? effectivePeerHost)（\(effectivePeerHost)）")
                    .font(.caption)
                    .foregroundStyle(DesignTokens.textSecondary)
                Button("选择文件发送到手机…") {
                    pickAndSendFiles()
                }
                .buttonStyle(.borderedProminent)
                .disabled(effectivePeerHost.isEmpty)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 24)
            .background(
                RoundedRectangle(cornerRadius: DesignTokens.cardRadius, style: .continuous)
                    .fill(isDropTargeted ? DesignTokens.primary.opacity(0.08) : DesignTokens.cardSurface)
            )
            .overlay(
                RoundedRectangle(cornerRadius: DesignTokens.cardRadius, style: .continuous)
                    .strokeBorder(
                        style: StrokeStyle(lineWidth: 1.5, dash: [6])
                    )
                    .foregroundStyle(isDropTargeted ? DesignTokens.primary : DesignTokens.textSecondary.opacity(0.35))
            )
            .onDrop(of: [UTType.fileURL], isTargeted: $isDropTargeted) { providers in
                handleDrop(providers: providers)
            }

            // 传输记录列表
            Text("传输记录（接收保存至 \(state.receiveDirectoryPath)）")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(DesignTokens.textPrimary)
                .lineLimit(1)
                .truncationMode(.middle)

            if state.fileTransfers.isEmpty {
                GlassCard(padding: 16) {
                    Text("暂无文件传输记录。你可以从手机端选择文件发到 Mac，或将 Mac 文件拖到上方区域发给手机。")
                        .font(.callout)
                        .foregroundStyle(DesignTokens.textSecondary)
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
        .padding(DesignTokens.pagePadding)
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
        GlassCard(padding: 14) {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 10) {
                    Image(systemName: item.direction == .incoming ? "arrow.down.circle.fill" : "arrow.up.circle.fill")
                        .foregroundStyle(item.direction == .incoming ? DesignTokens.success : DesignTokens.primary)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(item.fileName)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(DesignTokens.textPrimary)
                            .lineLimit(1)
                        Text("\(item.direction == .incoming ? "来自" : "发往") \(item.peerDevice) · \(ByteCountFormatter.string(fromByteCount: item.totalBytes, countStyle: .file))")
                            .font(.caption)
                            .foregroundStyle(DesignTokens.textSecondary)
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
                        .foregroundStyle(DesignTokens.danger)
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
                            .foregroundStyle(DesignTokens.textSecondary)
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
                .foregroundStyle(DesignTokens.textSecondary)
        case .completed:
            Text("已完成")
                .font(.caption.weight(.medium))
                .foregroundStyle(DesignTokens.success)
        case .failed(let reason):
            Text("失败：\(reason)")
                .font(.caption)
                .foregroundStyle(DesignTokens.danger)
                .lineLimit(1)
        }
    }
}
