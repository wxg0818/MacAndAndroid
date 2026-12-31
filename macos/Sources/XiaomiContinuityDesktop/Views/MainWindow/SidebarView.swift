import SwiftUI

struct SidebarView: View {
    @ObservedObject var state: AppState

    @State private var itemRects: [AnyHashable: CGRect] = [:]
    @State private var stretchTrigger: Int = 0
    @State private var stretchDistance: Int = 1
    @State private var lastTabIndex: Int = 0

    private let navCoordSpace = "SidebarFluidNavSpace"

    var body: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(spacing: 4) {
                    ForEach(SidebarTab.allCases) { tab in
                        SidebarNavRow(
                            tab: tab,
                            isSelected: state.selectedTab == tab,
                            badgeCount: badgeCount(for: tab)
                        ) {
                            state.selectedTab = tab
                        }
                        .background(
                            GeometryReader { proxy in
                                Color.clear.preference(
                                    key: FluidDropletRectPreferenceKey.self,
                                    value: [AnyHashable(tab.id): proxy.frame(in: .named(navCoordSpace))]
                                )
                            }
                        )
                    }
                }
                .background(
                    FluidDropletBackdrop(
                        targetRect: itemRects[AnyHashable(state.selectedTab.id)],
                        axis: .vertical,
                        restingCornerRadius: DesignTokens.buttonRadius,
                        stretchTrigger: stretchTrigger,
                        stretchDistance: stretchDistance
                    )
                )
                .coordinateSpace(name: navCoordSpace)
                .onPreferenceChange(FluidDropletRectPreferenceKey.self) { rects in
                    itemRects = rects
                }
                .padding(.horizontal, 12)
                .padding(.top, 14)
                .padding(.bottom, 12)
            }

            Spacer(minLength: 8)

            SidebarStatusFooter(state: state)
                .padding(.horizontal, 12)
                .padding(.bottom, 14)
        }
        .background(DesignTokens.sidebarSurface)
        .onAppear {
            lastTabIndex = SidebarTab.allCases.firstIndex(of: state.selectedTab) ?? 0
        }
        .onChange(of: state.selectedTab) { newTab in
            let newIdx = SidebarTab.allCases.firstIndex(of: newTab) ?? 0
            let dist = abs(newIdx - lastTabIndex)
            if dist > 0 {
                stretchDistance = dist
                stretchTrigger &+= 1
                lastTabIndex = newIdx
            }
        }
    }

    private func badgeCount(for tab: SidebarTab) -> Int {
        switch tab {
        case .phone:
            return state.activeCall != nil ? 1 : 0
        case .notifications:
            return state.unreadNotificationCount
        case .messages:
            return state.unreadSmsCount
        case .files:
            return state.inProgressFileTransferCount
        case .devices:
            return state.pendingPairing != nil ? 1 : 0
        default:
            return 0
        }
    }
}

private struct SidebarNavRow: View {
    let tab: SidebarTab
    let isSelected: Bool
    let badgeCount: Int
    let action: () -> Void

    @State private var isHovering = false

    var body: some View {
        Button(action: action) {
            HStack(spacing: 10) {
                Image(systemName: tab.systemImage)
                    .font(.system(size: 14, weight: isSelected ? .semibold : .medium))
                    .frame(width: 20, alignment: .center)
                    .foregroundStyle(isSelected ? DesignTokens.primary : DesignTokens.textSecondary)

                Text(tab.rawValue)
                    .font(.system(size: 13.5, weight: isSelected ? .semibold : .medium))
                    .foregroundStyle(isSelected ? DesignTokens.primary : DesignTokens.textPrimary)

                Spacer(minLength: 4)

                if badgeCount > 0 {
                    Text(badgeCount > 99 ? "99+" : "\(badgeCount)")
                        .font(.system(size: 10.5, weight: .bold))
                        .foregroundStyle(Color.white)
                        .padding(.horizontal, 6.5)
                        .padding(.vertical, 2)
                        .background(DesignTokens.danger, in: Capsule())
                } else if tab.isPlanned && !isSelected {
                    Text("规划中")
                        .font(.system(size: 9.5, weight: .medium))
                        .foregroundStyle(DesignTokens.textSecondary)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(DesignTokens.textSecondary.opacity(0.11), in: Capsule())
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 9)
            .background {
                if !isSelected && isHovering {
                    RoundedRectangle(cornerRadius: DesignTokens.buttonRadius, style: .continuous)
                        .fill(Color.primary.opacity(0.05))
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .onHover { hovering in
            isHovering = hovering
        }
    }
}

private struct SidebarStatusFooter: View {
    @ObservedObject var state: AppState

    private var isBluetoothMode: Bool {
        state.preferredTransportMode == .bluetoothOnly
    }

    private var isActiveModeReady: Bool {
        isBluetoothMode ? state.bluetoothServerReady : (state.discoveryReady && state.messageReady)
    }

    private var modeBadgeText: String {
        isBluetoothMode ? "蓝牙模式" : "局域网模式"
    }

    private var isBluetoothError: Bool {
        isBluetoothMode && !state.bluetoothServerReady
    }

    private var dotColor: Color {
        if isBluetoothError {
            return DesignTokens.danger
        }
        switch state.connectionStatus {
        case .connected:
            return DesignTokens.success
        case .offline:
            return DesignTokens.warning
        case .unpaired:
            return isActiveModeReady ? DesignTokens.primary : DesignTokens.warning
        }
    }

    private var titleText: String {
        if isBluetoothError {
            return "蓝牙未就绪"
        }
        switch state.connectionStatus {
        case .connected:
            return "已连接"
        case .offline:
            return "设备已离线"
        case .unpaired:
            return isActiveModeReady ? "等待连接" : "服务初始化中"
        }
    }

    private var subtitleText: String {
        if isBluetoothError {
            return "点击检查蓝牙隐私授权"
        }
        switch state.connectionStatus {
        case .connected:
            return "\(state.lastConnectedDevice ?? "手机") · \(state.connectionTransport.rawValue)"
        case .offline:
            let device = state.lastConnectedDevice ?? "手机"
            if let lastSeen = state.lastSeenAt {
                return "\(device) · \(TimeFormatters.relativeString(from: lastSeen, now: state.now))"
            }
            return "\(device) · 等待重连"
        case .unpaired:
            return isBluetoothMode ? "蓝牙 RFCOMM 监听中" : "Wi-Fi 局域网监听中"
        }
    }

    var body: some View {
        Button {
            if isBluetoothError {
                state.selectedTab = .settings
                state.settingsSubTab = .general
            } else {
                state.selectedTab = .devices
            }
        } label: {
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 6) {
                        Circle()
                            .fill(dotColor)
                            .frame(width: 8, height: 8)
                        Text(titleText)
                            .font(.system(size: 12.5, weight: .semibold))
                            .foregroundStyle(DesignTokens.textPrimary)
                        Text(modeBadgeText)
                            .font(.system(size: 9.5, weight: .medium))
                            .foregroundStyle(isBluetoothMode ? DesignTokens.primary : DesignTokens.textSecondary)
                            .padding(.horizontal, 5)
                            .padding(.vertical, 1.5)
                            .background(
                                (isBluetoothMode ? DesignTokens.primary : DesignTokens.textSecondary).opacity(0.12),
                                in: Capsule()
                            )
                    }
                    Text(subtitleText)
                        .font(.system(size: 11))
                        .foregroundStyle(DesignTokens.textSecondary)
                        .lineLimit(1)
                }
                Spacer(minLength: 4)
                Image(systemName: "chevron.right")
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(DesignTokens.textSecondary.opacity(0.7))
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            .background(
                DesignTokens.cardSurface,
                in: RoundedRectangle(cornerRadius: 12, style: .continuous)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .strokeBorder(Color.primary.opacity(0.07), lineWidth: 1)
            )
        }
        .buttonStyle(.plain)
    }
}
