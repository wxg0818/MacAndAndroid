import SwiftUI

struct MessagesPane: View {
    @ObservedObject var state: AppState

    var body: some View {
        VStack(alignment: .leading, spacing: DesignTokens.cardSpacing) {
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 8) {
                        Text("短信")
                            .font(.title2.bold())
                            .foregroundStyle(DesignTokens.textPrimary)
                        if state.unreadSmsCount > 0 {
                            StatusBadge(text: "\(state.unreadSmsCount) 条未读", color: DesignTokens.primary)
                        } else {
                            StatusBadge(text: "接收已可用", color: DesignTokens.success)
                        }
                        PlannedTag(text: "发送规划中")
                    }
                    Text("实时接收手机转发的短信与验证码，点击短信或「复制验证码」即自动标为已读")
                        .font(.callout)
                        .foregroundStyle(DesignTokens.textSecondary)
                }
                Spacer()
                if !state.smsNotifications.isEmpty {
                    Button {
                        state.markSmsAsRead()
                    } label: {
                        Label("全部已读", systemImage: "checkmark.circle")
                    }
                    .buttonStyle(.bordered)
                    .disabled(state.unreadSmsCount == 0)
                }
            }

            if state.smsNotifications.isEmpty {
                GlassCard(padding: 28) {
                    VStack(spacing: 10) {
                        Image(systemName: "message.badge")
                            .font(.system(size: 36))
                            .foregroundStyle(DesignTokens.textSecondary.opacity(0.6))
                        Text("暂无收到的短信")
                            .font(.headline)
                            .foregroundStyle(DesignTokens.textPrimary)
                        Text("在手机端开启「实时转发手机通知」与「短信正文直读」后，新收到的短信会实时显示在这里。")
                            .font(.caption)
                            .foregroundStyle(DesignTokens.textSecondary)
                            .multilineTextAlignment(.center)
                            .frame(maxWidth: 420)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 18)
                }
                Spacer()
            } else {
                ScrollView {
                    LazyVStack(spacing: 10) {
                        ForEach(state.smsNotifications) { item in
                            NotificationRowCard(item: item)
                        }
                    }
                }
            }

            // 底部发送区占位（诚实标注二期支持）
            GlassCard(padding: 12) {
                HStack(spacing: 10) {
                    Image(systemName: "paperplane")
                        .foregroundStyle(DesignTokens.textSecondary)
                    Text("在 Mac 端直接回复与发送短信需要第二阶段反向指令通道，敬请期待。")
                        .font(.caption)
                        .foregroundStyle(DesignTokens.textSecondary)
                    Spacer()
                    PlannedTag(text: "第二阶段")
                }
            }
        }
        .padding(DesignTokens.pagePadding)
    }
}
