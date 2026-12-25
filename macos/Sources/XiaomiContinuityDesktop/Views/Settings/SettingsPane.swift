import AppKit
import SwiftUI

struct SettingsPane: View {
    @ObservedObject var state: AppState
    @ObservedObject var log: AppLog

    var body: some View {
        VStack(alignment: .leading, spacing: DesignTokens.cardSpacing) {
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    Text("设置")
                        .font(.title2.bold())
                        .foregroundStyle(DesignTokens.textPrimary)
                    Text("常规偏好、系统通知权限与底层网络高级诊断")
                        .font(.callout)
                        .foregroundStyle(DesignTokens.textSecondary)
                }

                Spacer()

                Picker("", selection: $state.settingsSubTab) {
                    ForEach(SettingsSubTab.allCases) { subTab in
                        Text(subTab.rawValue).tag(subTab)
                    }
                }
                .pickerStyle(.segmented)
                .frame(width: 220)
            }

            if state.settingsSubTab == .general {
                generalSettingsContent
            } else {
                DiagnosticsPane(state: state, log: log)
            }
        }
        .padding(DesignTokens.pagePadding)
    }

    private var generalSettingsContent: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: DesignTokens.cardSpacing) {
                // 系统通知权限卡片
                GlassCard(padding: 18) {
                    HStack(spacing: 14) {
                        Image(systemName: notificationIcon)
                            .font(.title2)
                            .foregroundStyle(notificationColor)
                            .frame(width: 40, height: 40)
                            .background(notificationColor.opacity(0.12), in: RoundedRectangle(cornerRadius: 10, style: .continuous))

                        VStack(alignment: .leading, spacing: 3) {
                            Text(notificationTitle)
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(DesignTokens.textPrimary)
                            Text(notificationSubtitle)
                                .font(.caption)
                                .foregroundStyle(DesignTokens.textSecondary)
                        }

                        Spacer()

                        Button("刷新状态") {
                            NotificationCenterManager.shared.refreshAuthorizationStatus()
                        }
                        .buttonStyle(.bordered)

                        Button("打开系统设置") {
                            NotificationCenterManager.shared.openSystemNotificationSettings()
                        }
                        .buttonStyle(.borderedProminent)
                    }
                }

                // 连接方式偏好（Wi-Fi / 蓝牙直连）
                GlassCard(padding: 18) {
                    VStack(alignment: .leading, spacing: 10) {
                        HStack {
                            VStack(alignment: .leading, spacing: 3) {
                                Text("连接方式偏好")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(DesignTokens.textPrimary)
                                Text(state.preferredTransportMode.detailText)
                                    .font(.caption)
                                    .foregroundStyle(DesignTokens.textSecondary)
                            }
                            Spacer()
                            Picker("", selection: $state.preferredTransportMode) {
                                ForEach(TransportPreferenceMode.allCases) { mode in
                                    Text(mode.displayName).tag(mode)
                                }
                            }
                            .pickerStyle(.segmented)
                            .frame(width: 260)
                        }

                        HStack(spacing: 8) {
                            let btFailedInBtMode = (state.preferredTransportMode == .bluetoothOnly && !state.bluetoothServerReady)
                            Circle()
                                .fill(
                                    state.bluetoothServerReady
                                        ? DesignTokens.success
                                        : (btFailedInBtMode ? DesignTokens.danger : DesignTokens.warning)
                                )
                                .frame(width: 7, height: 7)
                            Text(
                                state.bluetoothConnected
                                    ? "经典蓝牙 RFCOMM 已连接（\(state.lastPeerBluetoothAddress ?? "已配对手机")）"
                                    : (state.bluetoothServerReady
                                        ? "经典蓝牙 RFCOMM 服务监听中，等待手机无网直连"
                                        : (btFailedInBtMode
                                            ? (state.bluetoothServerError ?? "蓝牙服务未就绪，请检查系统蓝牙权限")
                                            : "经典蓝牙 RFCOMM 服务未启用（当前为局域网模式）"))
                            )
                            .font(.caption)
                            .foregroundStyle(btFailedInBtMode ? DesignTokens.danger : DesignTokens.textSecondary)
                            Spacer()
                            if btFailedInBtMode {
                                Button("蓝牙隐私设置") {
                                    if let url = URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_Bluetooth") {
                                        NSWorkspace.shared.open(url)
                                    }
                                }
                                .controlSize(.small)
                                .buttonStyle(.borderedProminent)

                                Button("重试启动") {
                                    BluetoothRfcommServer.shared.restart()
                                }
                                .controlSize(.small)
                                .buttonStyle(.bordered)
                            }
                        }
                    }
                }

                // 接收目录与本机信息
                GlassCard(padding: 18) {
                    VStack(alignment: .leading, spacing: 12) {
                        Text("本机与存储")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(DesignTokens.textPrimary)

                        HStack {
                            Text("本机名称")
                                .font(.callout)
                                .foregroundStyle(DesignTokens.textSecondary)
                            Spacer()
                            Text(state.hostName)
                                .font(.callout.weight(.medium))
                                .foregroundStyle(DesignTokens.textPrimary)
                        }

                        Divider()

                        HStack(alignment: .center, spacing: 10) {
                            VStack(alignment: .leading, spacing: 3) {
                                HStack(spacing: 6) {
                                    Text("文件接收目录")
                                        .font(.callout)
                                        .foregroundStyle(DesignTokens.textSecondary)
                                    if state.isCustomReceiveDirectory {
                                        Text("自定义")
                                            .font(.system(size: 10, weight: .medium))
                                            .foregroundStyle(DesignTokens.primary)
                                            .padding(.horizontal, 6)
                                            .padding(.vertical, 1.5)
                                            .background(DesignTokens.primary.opacity(0.12), in: Capsule())
                                    }
                                }
                                Text(state.receiveDirectoryPath)
                                    .font(.system(.caption, design: .monospaced))
                                    .foregroundStyle(DesignTokens.textSecondary)
                                    .lineLimit(1)
                                    .truncationMode(.middle)
                                    .textSelection(.enabled)
                            }
                            Spacer(minLength: 8)
                            Button("更改位置…") {
                                pickReceiveDirectory()
                            }
                            .buttonStyle(.borderedProminent)
                            if state.isCustomReceiveDirectory {
                                Button("恢复默认") {
                                    FileTransferService.shared.setCustomReceiveDirectory(nil)
                                }
                                .buttonStyle(.bordered)
                            }
                            Button("在访达中打开") {
                                FileTransferService.shared.ensureReceiveDirectory()
                                NSWorkspace.shared.open(FileTransferService.shared.receiveDirectory)
                            }
                            .buttonStyle(.bordered)
                        }
                    }
                }

                // 高级诊断入口卡片
                GlassCard(padding: 18) {
                    HStack(spacing: 14) {
                        Image(systemName: "waveform.path.ecg")
                            .font(.title2)
                            .foregroundStyle(DesignTokens.primary)
                            .frame(width: 40, height: 40)
                            .background(DesignTokens.primary.opacity(0.12), in: RoundedRectangle(cornerRadius: 10, style: .continuous))

                        VStack(alignment: .leading, spacing: 3) {
                            Text("高级诊断与运行日志")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(DesignTokens.textPrimary)
                            Text("查看 UDP 38899 / TCP 38900 / TCP 38901 服务状态、连接 IP 与实时运行日志")
                                .font(.caption)
                                .foregroundStyle(DesignTokens.textSecondary)
                        }

                        Spacer()

                        Button("进入高级诊断") {
                            state.settingsSubTab = .diagnostics
                        }
                        .buttonStyle(.bordered)
                    }
                }
            }
        }
    }

    private func pickReceiveDirectory() {
        let panel = NSOpenPanel()
        panel.canChooseFiles = false
        panel.canChooseDirectories = true
        panel.canCreateDirectories = true
        panel.allowsMultipleSelection = false
        panel.prompt = "选择此目录"
        panel.message = "选择接收手机文件的默认存储位置"
        panel.directoryURL = FileTransferService.shared.receiveDirectory
        if panel.runModal() == .OK, let url = panel.url {
            FileTransferService.shared.setCustomReceiveDirectory(url)
        }
    }

    private var notificationIcon: String {
        switch state.notificationAuthStatus {
        case .authorized: return "checkmark.circle.fill"
        case .denied: return "exclamationmark.triangle.fill"
        case .fallbackCli: return "terminal.fill"
        default: return "bell.badge.fill"
        }
    }

    private var notificationColor: Color {
        switch state.notificationAuthStatus {
        case .authorized: return DesignTokens.success
        case .denied: return DesignTokens.warning
        default: return DesignTokens.primary
        }
    }

    private var notificationTitle: String {
        switch state.notificationAuthStatus {
        case .authorized: return "macOS 系统通知已开启"
        case .denied: return "macOS 系统通知未开启"
        case .notDetermined: return "等待通知授权"
        case .fallbackCli: return "应用内提示模式（CLI 运行）"
        case .unknown: return "正在检测通知权限"
        }
    }

    private var notificationSubtitle: String {
        switch state.notificationAuthStatus {
        case .authorized: return "手机新消息将弹出系统横幅并支持快捷复制"
        case .denied: return "已启用应用内顶部提示条兜底，建议在系统设置中开启横幅通知"
        default: return "收到手机通知时将同步弹出提醒与顶部浮动提示条"
        }
    }
}
