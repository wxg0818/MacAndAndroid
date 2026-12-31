import SwiftUI

struct DashboardView: View {
    @ObservedObject var state: AppState

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: DesignTokens.cardSpacing) {
                HeroHeaderView(state: state)

                QuickActionGrid(state: state)

                HStack(alignment: .top, spacing: DesignTokens.cardSpacing) {
                    RecentActivityCard(state: state)
                        .frame(maxWidth: .infinity)

                    DeviceStatusCard(state: state)
                        .frame(maxWidth: .infinity)
                }
            }
            .padding(DesignTokens.pagePadding)
        }
    }
}

private struct HeroHeaderView: View {
    @ObservedObject var state: AppState

    private var statusColor: Color {
        switch state.connectionStatus {
        case .connected:
            return DesignTokens.success
        case .offline:
            return DesignTokens.warning
        case .unpaired:
            return (state.discoveryReady && state.messageReady) ? DesignTokens.primary : DesignTokens.warning
        }
    }

    private var statusText: String {
        switch state.connectionStatus {
        case .connected:
            return "设备已连接 · 运行正常"
        case .offline:
            if let lastSeen = state.lastSeenAt {
                return "设备已离线 · 上次活跃 \(TimeFormatters.relativeString(from: lastSeen, now: state.now))"
            }
            return "设备已离线 · 等待重连"
        case .unpaired:
            if state.discoveryReady && state.messageReady {
                return "局域网就绪 · 等待手机连接"
            }
            return "本地服务初始化中…"
        }
    }

    var body: some View {
        HStack(alignment: .center, spacing: 18) {
            HStack(spacing: 16) {
                ZStack {
                    RoundedRectangle(cornerRadius: 20, style: .continuous)
                        .fill(
                            LinearGradient(
                                colors: [
                                    DesignTokens.primary.opacity(0.18),
                                    DesignTokens.success.opacity(0.14)
                                ],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            )
                        )
                        .frame(width: 76, height: 76)
                        .overlay(
                            RoundedRectangle(cornerRadius: 20, style: .continuous)
                                .strokeBorder(Color.white.opacity(0.6), lineWidth: 1)
                        )

                    Image(systemName: "laptopcomputer.and.iphone")
                        .font(.system(size: 32, weight: .medium))
                        .foregroundStyle(
                            LinearGradient(
                                colors: [DesignTokens.primary, DesignTokens.success],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            )
                        )
                }

                VStack(alignment: .leading, spacing: 6) {
                    Text("MacToAndroid")
                        .font(.system(size: 24, weight: .bold))
                        .foregroundStyle(DesignTokens.textPrimary)

                    Text("连接两端，无缝互通 · \(state.hostName)")
                        .font(.system(size: 13.5))
                        .foregroundStyle(DesignTokens.textSecondary)

                    StatusBadge(text: statusText, color: statusColor)
                        .padding(.top, 2)
                }
            }

            Spacer(minLength: 12)

            DeviceOverviewCard(state: state)
        }
        .padding(.vertical, 4)
    }
}

private struct DeviceOverviewCard: View {
    @ObservedObject var state: AppState

    var body: some View {
        Button {
            state.selectedTab = .devices
        } label: {
            GlassCard(padding: 14, tint: state.isDeviceConnected ? DesignTokens.primary : nil, elevated: true) {
                HStack(spacing: 14) {
                    ZStack(alignment: .bottomTrailing) {
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill(
                                LinearGradient(
                                    colors: [
                                        DesignTokens.primary.opacity(0.85),
                                        Color.indigo.opacity(0.75)
                                    ],
                                    startPoint: .topLeading,
                                    endPoint: .bottomTrailing
                                )
                            )
                            .frame(width: 44, height: 64)
                            .overlay(
                                Image(systemName: "iphone")
                                    .font(.system(size: 22, weight: .light))
                                    .foregroundStyle(.white.opacity(0.92))
                            )

                        if state.connectionStatus == .connected {
                            Circle()
                                .fill(DesignTokens.success)
                                .frame(width: 11, height: 11)
                                .overlay(Circle().stroke(Color.white, lineWidth: 2))
                                .offset(x: 3, y: 3)
                        } else if state.connectionStatus == .offline {
                            Circle()
                                .fill(DesignTokens.warning)
                                .frame(width: 11, height: 11)
                                .overlay(Circle().stroke(Color.white, lineWidth: 2))
                                .offset(x: 3, y: 3)
                        }
                    }

                    VStack(alignment: .leading, spacing: 5) {
                        Text(state.lastConnectedDevice ?? "未连接手机")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(DesignTokens.textPrimary)
                            .lineLimit(1)

                        HStack(spacing: 5) {
                            let displayLevel = state.isDeviceConnected ? state.batteryLevel : nil
                            let displayCharging = state.isDeviceConnected ? state.isCharging : nil
                            let batteryText: String = {
                                switch state.connectionStatus {
                                case .connected:
                                    if let level = state.batteryLevel {
                                        return state.isCharging == true ? "\(level)% 充电中" : "\(level)%"
                                    }
                                    return "电量获取中"
                                case .offline:
                                    return "电量未知"
                                case .unpaired:
                                    return "待连接"
                                }
                            }()
                            Image(systemName: BatteryVisuals.iconName(level: displayLevel, isCharging: displayCharging))
                                .font(.system(size: 13))
                                .foregroundStyle(BatteryVisuals.tintColor(level: displayLevel, isCharging: displayCharging))
                            Text(batteryText)
                                .font(.system(size: 12, weight: .medium))
                                .foregroundStyle(displayLevel != nil ? DesignTokens.textPrimary : DesignTokens.textSecondary)
                        }

                        Divider()

                        HStack(spacing: 6) {
                            Image(systemName: state.connectionTransport.systemImage)
                                .font(.system(size: 11))
                                .foregroundStyle(state.isDeviceConnected ? DesignTokens.primary : DesignTokens.textSecondary)
                            Text(state.connectionTransport.rawValue)
                                .font(.system(size: 11.5, weight: .medium))
                                .foregroundStyle(DesignTokens.textPrimary)

                            if let lastSeen = state.lastSeenAt {
                                Text("· \(TimeFormatters.relativeString(from: lastSeen, now: state.now))")
                                    .font(.system(size: 11))
                                    .foregroundStyle(DesignTokens.textSecondary)
                            }
                        }
                    }

                    Spacer(minLength: 4)

                    Image(systemName: "chevron.right")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(DesignTokens.textSecondary.opacity(0.7))
                }
                .frame(width: 248, alignment: .leading)
            }
        }
        .buttonStyle(.plain)
    }
}
