import SwiftUI

struct PhonePane: View {
    @ObservedObject var state: AppState
    @State private var actionFeedback: String? = nil

    var body: some View {
        VStack(alignment: .leading, spacing: DesignTokens.cardSpacing) {
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 8) {
                        Text("来电管理")
                            .font(.title2.bold())
                            .foregroundStyle(DesignTokens.textPrimary)
                        StatusBadge(text: "提醒 / 挂断可用", color: DesignTokens.success)
                    }
                    Text("实时接收手机来电提醒，支持在 Mac 上一键挂断或远程让手机接听（通话语音由手机端出声）")
                        .font(.callout)
                        .foregroundStyle(DesignTokens.textSecondary)
                }
                Spacer()
                if !state.callHistory.isEmpty {
                    Button("清空记录") {
                        state.clearCallHistory()
                    }
                }
            }

            if let call = state.activeCall {
                GlassCard(padding: 18, tint: DesignTokens.success, elevated: true) {
                    HStack(spacing: 14) {
                        Image(systemName: "phone.arrow.down.left.fill")
                            .font(.title2)
                            .foregroundStyle(.white)
                            .frame(width: 48, height: 48)
                            .background(DesignTokens.success, in: Circle())

                        VStack(alignment: .leading, spacing: 3) {
                            Text("正在来电 · \(call.fromDevice)")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(DesignTokens.success)
                            Text(call.displayCaller)
                                .font(.title3.bold())
                                .foregroundStyle(DesignTokens.textPrimary)
                        }

                        Spacer()

                        Button("挂断") {
                            sendAction("reject")
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(DesignTokens.danger)

                        Button("手机接听") {
                            sendAction("accept")
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(DesignTokens.success)
                    }
                }
            }

            if let actionFeedback {
                Text(actionFeedback)
                    .font(.caption)
                    .foregroundStyle(DesignTokens.primary)
            }

            Text("来电记录（最多保留 100 条）")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(DesignTokens.textPrimary)

            if state.callHistory.isEmpty {
                GlassCard(padding: 28) {
                    VStack(spacing: 10) {
                        Image(systemName: "phone.badge.waveform")
                            .font(.system(size: 36))
                            .foregroundStyle(DesignTokens.textSecondary.opacity(0.6))
                        Text("暂无来电记录")
                            .font(.headline)
                            .foregroundStyle(DesignTokens.textPrimary)
                        Text("请在手机端授予「电话状态与接听」权限并开启来电提醒，有新来电时 Mac 将实时弹窗提醒。")
                            .font(.caption)
                            .foregroundStyle(DesignTokens.textSecondary)
                            .multilineTextAlignment(.center)
                            .frame(maxWidth: 460)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 18)
                }
                Spacer()
            } else {
                ScrollView {
                    LazyVStack(spacing: 10) {
                        ForEach(state.callHistory) { record in
                            GlassCard(padding: 14) {
                                HStack(spacing: 12) {
                                    Image(systemName: iconForCallState(record.state))
                                        .foregroundStyle(colorForCallState(record.state))
                                        .frame(width: 32, height: 32)
                                        .background(
                                            colorForCallState(record.state).opacity(0.12),
                                            in: RoundedRectangle(cornerRadius: 8, style: .continuous)
                                        )

                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(record.displayCaller)
                                            .font(.subheadline.weight(.semibold))
                                            .foregroundStyle(DesignTokens.textPrimary)
                                        Text("\(labelForCallState(record.state)) · \(record.fromDevice)")
                                            .font(.caption)
                                            .foregroundStyle(DesignTokens.textSecondary)
                                    }

                                    Spacer()

                                    Text(TimeFormatters.relativeString(from: record.timestamp, now: state.now))
                                        .font(.caption2)
                                        .foregroundStyle(DesignTokens.textSecondary)
                                }
                            }
                        }
                    }
                }
            }
        }
        .padding(DesignTokens.pagePadding)
    }

    private func sendAction(_ action: String) {
        state.activeCallActionError = nil
        PhoneCommandClient.shared.sendCallAction(action) { result in
            switch result {
            case .success:
                actionFeedback = action == "reject" ? "已向手机发送挂断指令" : "已通知手机接听来电"
                if action == "reject" {
                    state.markActiveCallRejected()
                } else {
                    state.dismissActiveCall()
                }
            case .failure(let err):
                actionFeedback = "指令失败：\(err.localizedDescription)"
                state.activeCallActionError = err.localizedDescription
            }
        }
    }

    private func iconForCallState(_ state: String) -> String {
        switch state {
        case "ringing": return "phone.arrow.down.left.fill"
        case "offhook": return "phone.connection.fill"
        case "rejected": return "phone.down.fill"
        default: return "phone.fill"
        }
    }

    private func colorForCallState(_ state: String) -> Color {
        switch state {
        case "ringing", "offhook": return DesignTokens.success
        case "rejected": return DesignTokens.danger
        default: return DesignTokens.textSecondary
        }
    }

    private func labelForCallState(_ state: String) -> String {
        switch state {
        case "ringing": return "来电响铃中"
        case "offhook": return "已接听"
        case "rejected": return "已在 Mac 挂断"
        default: return "通话已结束"
        }
    }
}

struct IncomingCallBanner: View {
    let call: CallRecordItem
    var errorMessage: String? = nil
    let onReject: () -> Void
    let onAcceptOnPhone: () -> Void
    let onDismiss: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 12) {
                Image(systemName: "phone.arrow.down.left.fill")
                    .font(.title3)
                    .foregroundStyle(.white)
                    .frame(width: 40, height: 40)
                    .background(DesignTokens.success, in: Circle())

                VStack(alignment: .leading, spacing: 3) {
                    Text("手机来电 · \(call.fromDevice)")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(DesignTokens.success)
                    Text(call.displayCaller)
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(DesignTokens.textPrimary)
                        .lineLimit(1)

                    HStack(spacing: 8) {
                        Button("挂断", action: onReject)
                            .buttonStyle(.borderedProminent)
                            .tint(DesignTokens.danger)
                            .controlSize(.mini)
                        Button("手机接听", action: onAcceptOnPhone)
                            .buttonStyle(.borderedProminent)
                            .tint(DesignTokens.success)
                            .controlSize(.mini)
                        Button("忽略", action: onDismiss)
                            .buttonStyle(.bordered)
                            .controlSize(.mini)
                    }
                    .padding(.top, 2)
                }
                Spacer(minLength: 4)
            }

            if let errorMessage, !errorMessage.isEmpty {
                Text(errorMessage)
                    .font(.caption2)
                    .foregroundStyle(DesignTokens.danger)
                    .lineLimit(2)
            }
        }
        .padding(12)
        .frame(width: 340, alignment: .leading)
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke(DesignTokens.success.opacity(0.35), lineWidth: 1)
        )
        .shadow(color: .black.opacity(0.16), radius: 14, x: 0, y: 6)
    }
}
