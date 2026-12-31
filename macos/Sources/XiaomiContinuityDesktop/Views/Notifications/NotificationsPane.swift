import AppKit
import SwiftUI

struct NotificationsPane: View {
    @ObservedObject var state: AppState

    var body: some View {
        VStack(alignment: .leading, spacing: DesignTokens.cardSpacing) {
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    Text("手机通知")
                        .font(.title2.bold())
                        .foregroundStyle(DesignTokens.textPrimary)
                    Text("来自手机端的系统通知、应用消息与短信都会实时汇总在这里")
                        .font(.callout)
                        .foregroundStyle(DesignTokens.textSecondary)
                }
                Spacer()
                if !state.notifications.isEmpty {
                    HStack(spacing: 8) {
                        Button {
                            state.markAllNotificationsAsRead()
                        } label: {
                            Label("全部已读", systemImage: "checkmark.circle")
                        }
                        .buttonStyle(.bordered)
                        .disabled(!state.hasAnyUnreadNotification)

                        Button("清空列表") {
                            state.clearNotifications()
                        }
                    }
                }
            }

            if state.connectionStatus == .connected && state.phoneNotificationListenerBound == false {
                GlassCard(padding: 14, tint: DesignTokens.warning) {
                    HStack(spacing: 12) {
                        Image(systemName: "exclamationmark.triangle.fill")
                            .foregroundStyle(DesignTokens.warning)
                        VStack(alignment: .leading, spacing: 2) {
                            Text("手机端通知监听服务未绑定")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(DesignTokens.textPrimary)
                            Text("微信与系统通知暂时无法转发到 Mac。请打开手机端 App 触发自动重绑（覆盖安装后部分 Android 系统常需重新绑定一次）。")
                                .font(.caption)
                                .foregroundStyle(DesignTokens.textSecondary)
                        }
                        Spacer()
                    }
                }
            }

            if state.notificationAuthStatus == .denied || state.notificationAuthStatus == .notDetermined {
                GlassCard(padding: 14, tint: DesignTokens.warning) {
                    HStack(spacing: 12) {
                        Image(systemName: "bell.badge.slash")
                            .foregroundStyle(DesignTokens.warning)
                        VStack(alignment: .leading, spacing: 2) {
                            Text("系统通知权限未开启")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(DesignTokens.textPrimary)
                            Text("请在 macOS「系统设置 → 通知」中允许通知，以便收到手机消息时实时弹出系统横幅。")
                                .font(.caption)
                                .foregroundStyle(DesignTokens.textSecondary)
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
                GlassCard(padding: 14, tint: DesignTokens.warning) {
                    HStack(spacing: 12) {
                        Image(systemName: "terminal")
                            .foregroundStyle(DesignTokens.warning)
                        Text("当前通过裸命令行运行，通知已降级为应用内提示条与 osascript；建议使用安装后的 .app 启动以获得完整原生通知体验。")
                            .font(.caption)
                            .foregroundStyle(DesignTokens.textSecondary)
                    }
                }
            }

            if state.notifications.isEmpty {
                GlassCard(padding: 28) {
                    VStack(spacing: 10) {
                        Image(systemName: "bell.slash")
                            .font(.system(size: 36))
                            .foregroundStyle(DesignTokens.textSecondary.opacity(0.6))
                        Text("还没有收到手机通知")
                            .font(.headline)
                            .foregroundStyle(DesignTokens.textPrimary)
                        Text("保持 Mac 端运行，手机端开启通知转发后即可实时同步并记录在这里。")
                            .font(.caption)
                            .foregroundStyle(DesignTokens.textSecondary)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 24)
                }
                Spacer()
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
        .padding(DesignTokens.pagePadding)
    }
}

struct NotificationRowCard: View {
    let item: ReceivedNotificationItem
    @State private var copiedOtpHint = false

    var body: some View {
        GlassCard(padding: 14, tint: item.isRead ? nil : DesignTokens.primary) {
            VStack(alignment: .leading, spacing: 6) {
                Button {
                    AppState.shared.openNotificationDetail(item)
                } label: {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack(spacing: 6) {
                            if !item.isRead {
                                Circle()
                                    .fill(DesignTokens.primary)
                                    .frame(width: 7, height: 7)
                            }
                            Label(
                                item.displayTitle,
                                systemImage: item.isSms ? "message.fill" : (item.appName != nil ? "bell.badge" : "iphone")
                            )
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(item.isRead ? DesignTokens.textSecondary : DesignTokens.primary)
                            .lineLimit(1)
                            Spacer()
                            Text(item.receivedAt.formatted(date: .omitted, time: .standard))
                                .font(.caption2)
                                .foregroundStyle(DesignTokens.textSecondary)
                            Image(systemName: "chevron.right")
                                .font(.caption2)
                                .foregroundStyle(DesignTokens.textSecondary.opacity(0.7))
                        }
                        Text(item.text)
                            .font(item.isRead ? .body : .body.weight(.medium))
                            .foregroundStyle(item.isRead ? DesignTokens.textSecondary : DesignTokens.textPrimary)
                            .lineLimit(3)
                            .multilineTextAlignment(.leading)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)

                if item.isSms, let code = item.detectedVerificationCode {
                    HStack(spacing: 8) {
                        Button {
                            NSPasteboard.general.clearContents()
                            NSPasteboard.general.setString(code, forType: .string)
                            AppState.shared.markNotificationAsRead(item.id)
                            copiedOtpHint = true
                            DispatchQueue.main.asyncAfter(deadline: .now() + 2) {
                                copiedOtpHint = false
                            }
                        } label: {
                            Label(
                                copiedOtpHint ? "已复制验证码 \(code)" : "复制验证码 \(code)",
                                systemImage: copiedOtpHint ? "checkmark" : "key.fill"
                            )
                            .font(.caption.weight(.medium))
                        }
                        .buttonStyle(.bordered)
                        .controlSize(.small)
                        .tint(copiedOtpHint ? DesignTokens.success : DesignTokens.primary)

                        Spacer()

                        if !item.isRead {
                            Text("未读")
                                .font(.caption2)
                                .foregroundStyle(DesignTokens.primary)
                        }
                    }
                    .padding(.top, 2)
                }
            }
        }
    }
}

struct InAppNotificationBanner: View {
    let item: ReceivedNotificationItem
    let onOpenDetail: () -> Void
    let onCopy: () -> Void
    let onDismiss: () -> Void

    var body: some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: item.isSms ? "message.fill" : "bell.badge.fill")
                .font(.title3)
                .foregroundStyle(DesignTokens.primary)
                .padding(.top, 2)

            VStack(alignment: .leading, spacing: 4) {
                Text(item.displayTitle)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(DesignTokens.textPrimary)
                    .lineLimit(1)
                Text(item.text)
                    .font(.caption)
                    .foregroundStyle(DesignTokens.textSecondary)
                    .lineLimit(2)

                HStack(spacing: 8) {
                    Button("查看全文", action: onOpenDetail)
                        .buttonStyle(.borderedProminent)
                        .controlSize(.mini)
                    Button("复制内容", action: onCopy)
                        .buttonStyle(.bordered)
                        .controlSize(.mini)
                }
                .padding(.top, 2)
            }

            Button(action: onDismiss) {
                Image(systemName: "xmark")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(DesignTokens.textSecondary)
            }
            .buttonStyle(.plain)
        }
        .padding(12)
        .frame(width: 340, alignment: .leading)
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke(Color.primary.opacity(0.10), lineWidth: 1)
        )
        .shadow(color: .black.opacity(0.14), radius: 12, x: 0, y: 6)
        .contentShape(Rectangle())
        .onTapGesture(perform: onOpenDetail)
    }
}

struct NotificationDetailSheet: View {
    let item: ReceivedNotificationItem
    @Environment(\.dismiss) private var dismiss
    @State private var copiedHint: String? = nil

    private var detectedVerificationCode: String? {
        item.detectedVerificationCode
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 4) {
                    Label(item.displayTitle, systemImage: item.isSms ? "message.fill" : "bell.badge")
                        .font(.headline)
                        .foregroundStyle(DesignTokens.primary)
                    Text("设备：\(item.fromDevice) · 接收时间：\(item.receivedAt.formatted(date: .abbreviated, time: .standard))")
                        .font(.caption)
                        .foregroundStyle(DesignTokens.textSecondary)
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
                        .foregroundStyle(DesignTokens.success)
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
