import SwiftUI

struct RecentActivityCard: View {
    @ObservedObject var state: AppState

    var body: some View {
        GlassCard(padding: 18) {
            VStack(alignment: .leading, spacing: 14) {
                HStack {
                    HStack(spacing: 8) {
                        RoundedRectangle(cornerRadius: 2)
                            .fill(DesignTokens.primary)
                            .frame(width: 3.5, height: 15)
                        Text("最近动态")
                            .font(.system(size: 15.5, weight: .semibold))
                            .foregroundStyle(DesignTokens.textPrimary)
                    }
                    Spacer()
                    Button {
                        state.selectedTab = .notifications
                    } label: {
                        HStack(spacing: 3) {
                            Text("查看全部")
                            Image(systemName: "chevron.right")
                                .font(.system(size: 10, weight: .semibold))
                        }
                        .font(.system(size: 12, weight: .medium))
                        .foregroundStyle(DesignTokens.primary)
                    }
                    .buttonStyle(.plain)
                }

                if state.recentActivities.isEmpty {
                    VStack(spacing: 8) {
                        Image(systemName: "clock.arrow.circlepath")
                            .font(.system(size: 26))
                            .foregroundStyle(DesignTokens.textSecondary.opacity(0.5))
                        Text("暂无最近动态")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(DesignTokens.textSecondary)
                        Text("手机发来的短信、通知以及文件传输记录都会实时汇总在这里。")
                            .font(.caption)
                            .foregroundStyle(DesignTokens.textSecondary.opacity(0.8))
                            .multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity, minHeight: 168)
                } else {
                    VStack(spacing: 2) {
                        ForEach(Array(state.recentActivities.prefix(4).enumerated()), id: \.element.id) { index, activity in
                            if index > 0 {
                                Divider().opacity(0.5)
                            }
                            RecentActivityRow(activity: activity, now: state.now) {
                                if let notif = activity.notificationRef {
                                    state.openNotificationDetail(notif)
                                } else {
                                    state.selectedTab = activity.targetTab
                                }
                            }
                        }
                    }
                    .frame(minHeight: 168, alignment: .top)
                }
            }
        }
    }
}

private struct RecentActivityRow: View {
    let activity: RecentActivityItem
    let now: Date
    let action: () -> Void

    private var iconName: String {
        switch activity.kind {
        case .call: return "phone.fill"
        case .sms: return "message.fill"
        case .notification: return "bell.fill"
        case .fileIncoming: return "arrow.down.doc.fill"
        case .fileOutgoing: return "arrow.up.doc.fill"
        }
    }

    private var iconColor: Color {
        switch activity.kind {
        case .call: return DesignTokens.success
        case .sms: return DesignTokens.primary
        case .notification: return DesignTokens.warning
        case .fileIncoming: return DesignTokens.success
        case .fileOutgoing: return Color(red: 0.45, green: 0.36, blue: 0.92)
        }
    }

    var body: some View {
        Button(action: action) {
            HStack(spacing: 11) {
                Image(systemName: iconName)
                    .font(.system(size: 13.5))
                    .foregroundStyle(iconColor)
                    .frame(width: 28, height: 28)
                    .background(iconColor.opacity(0.12), in: RoundedRectangle(cornerRadius: 8, style: .continuous))

                VStack(alignment: .leading, spacing: 2) {
                    Text(activity.title)
                        .font(.system(size: 13, weight: .medium))
                        .foregroundStyle(DesignTokens.textPrimary)
                        .lineLimit(1)
                    Text(activity.subtitle)
                        .font(.system(size: 11.5))
                        .foregroundStyle(DesignTokens.textSecondary)
                        .lineLimit(1)
                }

                Spacer(minLength: 6)

                Text(TimeFormatters.relativeString(from: activity.timestamp, now: now))
                    .font(.system(size: 11.5))
                    .foregroundStyle(DesignTokens.textSecondary)
            }
            .padding(.vertical, 7)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

struct DeviceStatusCard: View {
    @ObservedObject var state: AppState

    private var batteryProgress: Double {
        guard state.isDeviceConnected, let level = state.batteryLevel else { return 0 }
        return min(1.0, max(0.0, Double(level) / 100.0))
    }

    private var networkStatusText: String {
        switch state.connectionStatus {
        case .connected:
            return "正常（\(state.connectionTransport.rawValue)）"
        case .offline:
            return "已离线"
        case .unpaired:
            return (state.discoveryReady && state.messageReady) ? "等待连接" : "未就绪"
        }
    }

    private var networkStatusColor: Color {
        switch state.connectionStatus {
        case .connected: return DesignTokens.success
        case .offline: return DesignTokens.warning
        case .unpaired: return (state.discoveryReady && state.messageReady) ? DesignTokens.primary : DesignTokens.warning
        }
    }

    private var bluetoothText: String {
        switch state.connectionStatus {
        case .connected:
            guard let enabled = state.bluetoothEnabled else { return "--" }
            return enabled ? "已开启" : "未开启"
        case .offline:
            return "--"
        case .unpaired:
            return "待连接"
        }
    }

    private var bluetoothDotColor: Color? {
        guard state.isDeviceConnected, state.bluetoothEnabled == true else { return nil }
        return DesignTokens.success
    }

    private var batterySubtitle: String {
        switch state.connectionStatus {
        case .connected:
            if state.batteryLevel == nil { return "获取中" }
            return state.isCharging == true ? "充电中" : "电量正常"
        case .offline:
            return "已离线"
        case .unpaired:
            return "待连接"
        }
    }

    var body: some View {
        GlassCard(padding: 18) {
            VStack(alignment: .leading, spacing: 14) {
                HStack(spacing: 8) {
                    RoundedRectangle(cornerRadius: 2)
                        .fill(DesignTokens.primary)
                        .frame(width: 3.5, height: 15)
                    Text("设备状态")
                        .font(.system(size: 15.5, weight: .semibold))
                        .foregroundStyle(DesignTokens.textPrimary)
                    Spacer()
                }

                HStack(spacing: 20) {
                    // 左侧环形电量指示（真实绑定，未接入时诚实展示占位）
                    ZStack {
                        Circle()
                            .stroke(DesignTokens.textSecondary.opacity(0.16), lineWidth: 8)
                            .frame(width: 96, height: 96)

                        if state.isDeviceConnected, state.batteryLevel != nil {
                            Circle()
                                .trim(from: 0, to: batteryProgress)
                                .stroke(
                                    BatteryVisuals.tintColor(level: state.batteryLevel, isCharging: state.isCharging),
                                    style: StrokeStyle(lineWidth: 8, lineCap: .round)
                                )
                                .rotationEffect(.degrees(-90))
                                .frame(width: 96, height: 96)
                        }

                        VStack(spacing: 3) {
                            Image(systemName: "iphone")
                                .font(.system(size: 18, weight: .medium))
                                .foregroundStyle(state.isDeviceConnected ? DesignTokens.primary : DesignTokens.textSecondary)
                            Text(state.isDeviceConnected ? (state.batteryLevel.map { "\($0)%" } ?? "--") : "--")
                                .font(.system(size: 16, weight: .bold))
                                .foregroundStyle(DesignTokens.textPrimary)
                            Text(batterySubtitle)
                                .font(.system(size: 10))
                                .foregroundStyle(DesignTokens.textSecondary)
                        }
                    }

                    // 右侧状态指标
                    VStack(spacing: 10) {
                        StatusMetricRow(
                            icon: "wifi",
                            label: "网络连接",
                            value: networkStatusText,
                            dotColor: networkStatusColor
                        )
                        StatusMetricRow(
                            icon: "dot.radiowaves.left.and.right",
                            label: "蓝牙状态",
                            value: bluetoothText,
                            dotColor: bluetoothDotColor
                        )
                        StatusMetricRow(
                            icon: "clock",
                            label: "最近同步",
                            value: state.lastSeenAt.map { TimeFormatters.relativeString(from: $0, now: state.now) } ?? "--",
                            dotColor: nil
                        )
                        StatusMetricRow(
                            icon: "arrow.left.arrow.right",
                            label: "传输方式",
                            value: state.connectionTransport.rawValue,
                            dotColor: nil
                        )
                    }
                    .frame(maxWidth: .infinity)
                }
                .padding(.vertical, 4)

                // 底部快捷跳转至高级诊断
                Button {
                    state.openDiagnostics()
                } label: {
                    HStack(spacing: 8) {
                        Image(systemName: "info.circle.fill")
                            .foregroundStyle(DesignTokens.primary)
                            .font(.system(size: 13))
                        let isBt = (state.preferredTransportMode == .bluetoothOnly)
                        Text(state.connectionStatus == .connected
                             ? (isBt ? "蓝牙 RFCOMM 通道运行正常，点击查看连接诊断" : "局域网通道运行正常，点击查看端口与连接诊断")
                             : (state.connectionStatus == .offline
                                ? (isBt ? "蓝牙连接已断开，手机靠近后将自动重连或重新直连" : "设备当前已离线，手机回到同 Wi-Fi 后将自动重连")
                                : "本地服务已就绪，点击查看高级诊断与运行日志"))
                            .font(.system(size: 12))
                            .foregroundStyle(DesignTokens.textPrimary)
                            .lineLimit(1)
                        Spacer()
                        Image(systemName: "chevron.right")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(DesignTokens.textSecondary)
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 9)
                    .background(
                        DesignTokens.primary.opacity(0.08),
                        in: RoundedRectangle(cornerRadius: 10, style: .continuous)
                    )
                }
                .buttonStyle(.plain)
            }
        }
    }
}

private struct StatusMetricRow: View {
    let icon: String
    let label: String
    let value: String
    let dotColor: Color?

    var body: some View {
        HStack(spacing: 8) {
            Image(systemName: icon)
                .font(.system(size: 12.5))
                .foregroundStyle(DesignTokens.primary)
                .frame(width: 18)
            Text(label)
                .font(.system(size: 12.5))
                .foregroundStyle(DesignTokens.textSecondary)
            Spacer(minLength: 6)
            HStack(spacing: 5) {
                if let dotColor {
                    Circle()
                        .fill(dotColor)
                        .frame(width: 6.5, height: 6.5)
                }
                Text(value)
                    .font(.system(size: 12.5, weight: .medium))
                    .foregroundStyle(DesignTokens.textPrimary)
                    .lineLimit(1)
            }
        }
    }
}
