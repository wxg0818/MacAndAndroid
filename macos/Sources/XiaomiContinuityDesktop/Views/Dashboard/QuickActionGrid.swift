import SwiftUI

struct QuickActionGrid: View {
    @ObservedObject var state: AppState

    private let columns = Array(
        repeating: GridItem(.flexible(), spacing: 12),
        count: 6
    )

    var body: some View {
        LazyVGrid(columns: columns, spacing: 12) {
            QuickActionTile(
                icon: "phone.fill",
                iconColor: DesignTokens.primary,
                title: "来电管理",
                subtitle: state.activeCall != nil ? "正在来电…" : (state.callHistory.isEmpty ? "提醒 / 挂断" : "共 \(state.callHistory.count) 条记录"),
                badgeText: state.activeCall != nil ? "1" : nil,
                isPlanned: false
            ) {
                state.selectedTab = .phone
            }

            QuickActionTile(
                icon: "message.fill",
                iconColor: Color(red: 0.14, green: 0.56, blue: 0.98),
                title: "短信",
                subtitle: state.unreadSmsCount > 0 ? "\(state.unreadSmsCount) 条未读短信" : (state.smsNotifications.isEmpty ? "暂无短信" : "共 \(state.smsNotifications.count) 条"),
                badgeText: state.unreadSmsCount > 0 ? (state.unreadSmsCount > 99 ? "99+" : "\(state.unreadSmsCount)") : nil,
                isPlanned: false
            ) {
                state.selectedTab = .messages
            }

            QuickActionTile(
                icon: "bell.fill",
                iconColor: DesignTokens.warning,
                title: "通知",
                subtitle: state.unreadNotificationCount > 0 ? "\(state.unreadNotificationCount) 条未读" : (state.notifications.isEmpty ? "查看通知" : "共 \(state.notifications.count) 条"),
                badgeText: state.unreadNotificationCount > 0 ? (state.unreadNotificationCount > 99 ? "99+" : "\(state.unreadNotificationCount)") : nil,
                isPlanned: false
            ) {
                state.selectedTab = .notifications
            }

            QuickActionTile(
                icon: "doc.on.clipboard.fill",
                iconColor: Color(red: 0.45, green: 0.36, blue: 0.92),
                title: "剪贴板",
                subtitle: state.clipboardHistory.isEmpty ? (state.clipboardAutoSyncEnabled ? "双向同步" : "自动推送已关") : "\(state.clipboardHistory.count) 条记录",
                badgeText: nil,
                isPlanned: false
            ) {
                state.selectedTab = .clipboard
            }

            QuickActionTile(
                icon: "folder.fill",
                iconColor: DesignTokens.success,
                title: "文件传输",
                subtitle: state.inProgressFileTransferCount > 0 ? "正在传输…" : (state.fileTransfers.isEmpty ? "拖拽传输" : "共 \(state.fileTransfers.count) 个文件"),
                badgeText: state.inProgressFileTransferCount > 0 ? "\(state.inProgressFileTransferCount)" : nil,
                isPlanned: false
            ) {
                state.selectedTab = .files
            }

            QuickActionTile(
                icon: "iphone",
                iconColor: Color(red: 0.35, green: 0.44, blue: 0.58),
                title: "设备管理",
                subtitle: state.pendingPairing != nil ? "有待确认配对" : (state.trustedDevices.isEmpty ? "状态 / 信任" : "\(state.trustedDevices.count) 台已信任"),
                badgeText: state.pendingPairing != nil ? "1" : nil,
                isPlanned: false
            ) {
                state.selectedTab = .devices
            }
        }
    }
}

private struct QuickActionTile: View {
    let icon: String
    let iconColor: Color
    let title: String
    let subtitle: String
    let badgeText: String?
    let isPlanned: Bool
    let action: () -> Void

    @State private var isHovering = false

    var body: some View {
        Button(action: action) {
            ZStack(alignment: .topTrailing) {
                GlassCard(padding: 14, tint: isHovering ? iconColor : nil) {
                    VStack(spacing: 8) {
                        Image(systemName: icon)
                            .font(.system(size: 24, weight: .medium))
                            .foregroundStyle(isPlanned ? iconColor.opacity(0.55) : iconColor)
                            .frame(width: 44, height: 44)
                            .background(
                                iconColor.opacity(isPlanned ? 0.08 : 0.13),
                                in: RoundedRectangle(cornerRadius: 12, style: .continuous)
                            )

                        HStack(spacing: 3) {
                            Text(title)
                                .font(.system(size: 13.5, weight: .semibold))
                                .foregroundStyle(DesignTokens.textPrimary)
                                .lineLimit(1)
                            Image(systemName: "chevron.right")
                                .font(.system(size: 9.5, weight: .semibold))
                                .foregroundStyle(DesignTokens.textSecondary.opacity(0.65))
                        }

                        Text(subtitle)
                            .font(.system(size: 11))
                            .foregroundStyle(DesignTokens.textSecondary)
                            .lineLimit(1)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 4)
                }

                if isPlanned {
                    PlannedTag()
                        .padding(8)
                } else if let badgeText {
                    Text(badgeText)
                        .font(.system(size: 10, weight: .bold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(DesignTokens.danger, in: Capsule())
                        .padding(8)
                }
            }
            .scaleEffect(isHovering ? 1.015 : 1.0)
            .animation(.easeOut(duration: 0.15), value: isHovering)
        }
        .buttonStyle(.plain)
        .onHover { hovering in
            isHovering = hovering
        }
    }
}
