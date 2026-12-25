import AppKit
import SwiftUI

struct MenuBarView: View {
    @ObservedObject private var state = AppState.shared
    let onOpenMainWindow: () -> Void

    private var dotColor: Color {
        switch state.connectionStatus {
        case .connected: return DesignTokens.success
        case .offline: return DesignTokens.warning
        case .unpaired: return DesignTokens.primary
        }
    }

    private var statusSubtitle: String {
        let modeText = state.preferredTransportMode == .bluetoothOnly ? "蓝牙模式" : "局域网模式"
        switch state.connectionStatus {
        case .connected:
            let battery = state.batteryLevel.map { " · 电量 \($0)%" } ?? ""
            return "已连接 · \(state.connectionTransport.rawValue)\(battery)"
        case .offline:
            let last = state.lastSeenAt.map { TimeFormatters.relativeString(from: $0, now: state.now) } ?? "--"
            return "\(modeText) · 已离线（\(last)）"
        case .unpaired:
            if state.preferredTransportMode == .bluetoothOnly {
                return state.bluetoothServerReady ? "蓝牙模式 · RFCOMM 监听中" : "蓝牙模式 · 服务未就绪"
            }
            return "局域网模式 · 监听中（\(state.activeChannelCount)/3 通道）"
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                Circle()
                    .fill(dotColor)
                    .frame(width: 8, height: 8)
                VStack(alignment: .leading, spacing: 1) {
                    Text(state.lastConnectedDevice ?? "尚未连接手机")
                        .font(.subheadline.weight(.semibold))
                    Text(statusSubtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer()
            }

            Divider()

            Button("打开 MacToAndroid") {
                onOpenMainWindow()
            }

            Button("发送文件到手机") {
                state.selectedTab = .files
                onOpenMainWindow()
            }

            Button("查看手机通知（\(state.notifications.count)）") {
                state.selectedTab = .notifications
                onOpenMainWindow()
            }

            Button("高级诊断与运行日志") {
                state.openDiagnostics()
                onOpenMainWindow()
            }

            Divider()

            Button("退出 MacToAndroid") {
                NSApplication.shared.terminate(nil)
            }
        }
        .padding(10)
        .frame(width: 240)
    }
}
