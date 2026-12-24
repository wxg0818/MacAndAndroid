import AppKit
import SwiftUI

struct ClipboardPane: View {
    @ObservedObject var state: AppState
    @State private var feedbackText: String? = nil

    var body: some View {
        VStack(alignment: .leading, spacing: DesignTokens.cardSpacing) {
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 8) {
                        Text("剪贴板同步")
                            .font(.title2.bold())
                            .foregroundStyle(DesignTokens.textPrimary)
                        StatusBadge(
                            text: state.clipboardAutoSyncEnabled ? "Mac 自动推送已开" : "自动推送已暂停",
                            color: state.clipboardAutoSyncEnabled ? DesignTokens.success : DesignTokens.warning
                        )
                    }
                    Text("Mac 复制文本自动推送至手机；手机端支持前台自动同步、快捷磁贴与系统分享一键发送至 Mac")
                        .font(.callout)
                        .foregroundStyle(DesignTokens.textSecondary)
                }
                Spacer()
                if !state.clipboardHistory.isEmpty {
                    Button("清空历史") {
                        state.clearClipboardHistory()
                    }
                }
            }

            GlassCard(padding: 16) {
                HStack(spacing: 14) {
                    Toggle("Mac 复制文本时自动同步到手机", isOn: $state.clipboardAutoSyncEnabled)
                        .toggleStyle(.switch)
                        .font(.callout.weight(.medium))

                    Spacer()

                    Button {
                        ClipboardSyncService.shared.pushCurrentClipboardNow { outcome in
                            switch outcome {
                            case .sentRealtime:
                                showFeedback("已实时发送当前剪贴板到手机")
                            case .queuedForHeartbeat:
                                showFeedback("手机实时端口暂未响应，已加入待同步队列（手机下次心跳自动同步）")
                            case .failed(let msg):
                                showFeedback("发送失败：\(msg)")
                            }
                        }
                    } label: {
                        Label("立即发送当前剪贴板", systemImage: "paperplane.fill")
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(state.connectionStatus != .connected)
                }
            }

            if state.hasPendingClipboardForPhone {
                GlassCard(padding: 12, tint: DesignTokens.primary) {
                    HStack(spacing: 8) {
                        Image(systemName: "clock.arrow.circlepath")
                            .foregroundStyle(DesignTokens.primary)
                        Text("有 1 条剪贴板正在等待手机下次心跳自动同步…")
                            .font(.caption)
                            .foregroundStyle(DesignTokens.textPrimary)
                        Spacer()
                    }
                }
            }

            if let feedbackText {
                Text(feedbackText)
                    .font(.caption)
                    .foregroundStyle(DesignTokens.primary)
            }

            Text("同步历史（最多保留 50 条）")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(DesignTokens.textPrimary)

            if state.clipboardHistory.isEmpty {
                GlassCard(padding: 28) {
                    VStack(spacing: 10) {
                        Image(systemName: "doc.on.clipboard")
                            .font(.system(size: 34))
                            .foregroundStyle(DesignTokens.textSecondary.opacity(0.6))
                        Text("暂无剪贴板同步记录")
                            .font(.headline)
                            .foregroundStyle(DesignTokens.textPrimary)
                        Text("在 Mac 上按 ⌘C 复制任意文字会自动同步到手机；在手机上打开伴侣 App、点击下拉快捷磁贴或分享文字即可同步回 Mac。")
                            .font(.caption)
                            .foregroundStyle(DesignTokens.textSecondary)
                            .multilineTextAlignment(.center)
                            .frame(maxWidth: 460)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 16)
                }
                Spacer()
            } else {
                ScrollView {
                    LazyVStack(spacing: 10) {
                        ForEach(state.clipboardHistory) { item in
                            GlassCard(padding: 14) {
                                VStack(alignment: .leading, spacing: 8) {
                                    HStack {
                                        Label(
                                            item.direction == .incoming ? "来自 \(item.fromDevice)" : "已发送到手机",
                                            systemImage: item.direction == .incoming ? "arrow.down.circle.fill" : "arrow.up.circle.fill"
                                        )
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(item.direction == .incoming ? DesignTokens.success : DesignTokens.primary)

                                        Spacer()

                                        Text(TimeFormatters.relativeString(from: item.timestamp, now: state.now))
                                            .font(.caption2)
                                            .foregroundStyle(DesignTokens.textSecondary)

                                        Button("复制") {
                                            NSPasteboard.general.clearContents()
                                            NSPasteboard.general.setString(item.text, forType: .string)
                                            showFeedback("已复制到 Mac 剪贴板")
                                        }
                                        .buttonStyle(.bordered)
                                        .controlSize(.mini)
                                    }

                                    Text(item.text)
                                        .font(.body)
                                        .foregroundStyle(DesignTokens.textPrimary)
                                        .lineLimit(4)
                                        .textSelection(.enabled)
                                }
                            }
                        }
                    }
                }
            }
        }
        .padding(DesignTokens.pagePadding)
    }

    private func showFeedback(_ text: String) {
        feedbackText = text
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.5) {
            if feedbackText == text {
                feedbackText = nil
            }
        }
    }
}
