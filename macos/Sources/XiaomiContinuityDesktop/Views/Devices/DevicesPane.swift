import SwiftUI

struct DevicesPane: View {
    @ObservedObject var state: AppState

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: DesignTokens.cardSpacing) {
                HStack {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("设备管理")
                            .font(.title2.bold())
                            .foregroundStyle(DesignTokens.textPrimary)
                        Text("查看当前连接设备详情与管理已信任的配对设备")
                            .font(.callout)
                            .foregroundStyle(DesignTokens.textSecondary)
                    }
                    Spacer()
                    Button("高级诊断") {
                        state.openDiagnostics()
                    }
                    .buttonStyle(.bordered)
                }

                // 当前连接设备卡片
                GlassCard(padding: 18, tint: state.isDeviceConnected ? DesignTokens.primary : nil) {
                    HStack(spacing: 16) {
                        ZStack(alignment: .bottomTrailing) {
                            Image(systemName: "iphone.radiowaves.left.and.right")
                                .font(.system(size: 28, weight: .medium))
                                .foregroundStyle(DesignTokens.primary)
                                .frame(width: 56, height: 56)
                                .background(
                                    DesignTokens.primary.opacity(0.12),
                                    in: RoundedRectangle(cornerRadius: 14, style: .continuous)
                                )
                            if state.connectionStatus == .connected {
                                Circle()
                                    .fill(DesignTokens.success)
                                    .frame(width: 12, height: 12)
                                    .overlay(Circle().stroke(Color.white, lineWidth: 2))
                                    .offset(x: 2, y: 2)
                            } else if state.connectionStatus == .offline {
                                Circle()
                                    .fill(DesignTokens.warning)
                                    .frame(width: 12, height: 12)
                                    .overlay(Circle().stroke(Color.white, lineWidth: 2))
                                    .offset(x: 2, y: 2)
                            }
                        }

                        VStack(alignment: .leading, spacing: 5) {
                            Text(state.lastConnectedDevice ?? "尚未连接手机")
                                .font(.headline)
                                .foregroundStyle(DesignTokens.textPrimary)

                            if let lastSeen = state.lastSeenAt {
                                let ipPart = state.lastPeerHost.map { "IP \($0) · " } ?? ""
                                let batteryPart = state.isDeviceConnected ? (state.batteryLevel.map { " · 电量 \($0)%" } ?? "") : ""
                                Text("\(ipPart)\(state.connectionTransport.rawValue)\(batteryPart) · 最近活跃 \(TimeFormatters.relativeString(from: lastSeen, now: state.now))")
                                    .font(.caption)
                                    .foregroundStyle(DesignTokens.textSecondary)
                            } else {
                                Text("请确保手机与 Mac 在同一 Wi-Fi 下，在手机端点击「扫描局域网内的 Mac」发起配对。")
                                    .font(.caption)
                                    .foregroundStyle(DesignTokens.textSecondary)
                            }
                        }

                        Spacer()

                        StatusBadge(
                            text: state.connectionStatus == .connected
                                ? "已连接"
                                : (state.connectionStatus == .offline ? "已离线" : "等待配对"),
                            color: state.connectionStatus == .connected
                                ? DesignTokens.success
                                : (state.connectionStatus == .offline ? DesignTokens.warning : DesignTokens.primary)
                        )
                    }
                }

                // 已信任设备列表
                GlassCard(padding: 18) {
                    VStack(alignment: .leading, spacing: 12) {
                        HStack {
                            Text("已信任设备（\(state.trustedDevices.count)）")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(DesignTokens.textPrimary)
                            Spacer()
                            Text("免密 Token 自动重连")
                                .font(.caption)
                                .foregroundStyle(DesignTokens.textSecondary)
                        }

                        if state.trustedDevices.isEmpty {
                            Text("暂无已信任设备。手机首次通过 6 位核对码配对确认后会自动加入列表，后续免密秒连。")
                                .font(.callout)
                                .foregroundStyle(DesignTokens.textSecondary)
                                .padding(.vertical, 8)
                        } else {
                            VStack(spacing: 10) {
                                ForEach(state.trustedDevices) { device in
                                    HStack(spacing: 12) {
                                        Image(systemName: "checkmark.shield.fill")
                                            .foregroundStyle(DesignTokens.success)
                                            .font(.title3)

                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(device.name)
                                                .font(.subheadline.weight(.semibold))
                                                .foregroundStyle(DesignTokens.textPrimary)
                                            Text("IP：\(device.lastIp) · 信任于 \(device.trustedAt.formatted(date: .abbreviated, time: .shortened))")
                                                .font(.caption)
                                                .foregroundStyle(DesignTokens.textSecondary)
                                        }

                                        Spacer()

                                        Button("移除信任") {
                                            state.revokeTrustedDevice(deviceId: device.id)
                                        }
                                        .buttonStyle(.bordered)
                                        .controlSize(.small)
                                    }
                                    .padding(10)
                                    .background(
                                        Color.primary.opacity(0.03),
                                        in: RoundedRectangle(cornerRadius: 10, style: .continuous)
                                    )
                                }
                            }
                        }
                    }
                }
            }
            .padding(DesignTokens.pagePadding)
        }
    }
}

struct PairingApprovalSheet: View {
    let request: PendingPairingRequest

    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            HStack(spacing: 12) {
                Image(systemName: "iphone.and.arrow.forward")
                    .font(.system(size: 28))
                    .foregroundStyle(DesignTokens.primary)
                    .frame(width: 48, height: 48)
                    .background(DesignTokens.primary.opacity(0.12), in: RoundedRectangle(cornerRadius: 12))
                VStack(alignment: .leading, spacing: 4) {
                    Text("新设备请求连接")
                        .font(.title3.bold())
                        .foregroundStyle(DesignTokens.textPrimary)
                    Text("请核对手机端显示的 6 位验证码后决定是否允许连接")
                        .font(.caption)
                        .foregroundStyle(DesignTokens.textSecondary)
                }
            }

            GlassCard(padding: 14) {
                VStack(alignment: .leading, spacing: 10) {
                    HStack {
                        Text("设备名称")
                            .font(.caption)
                            .foregroundStyle(DesignTokens.textSecondary)
                        Spacer()
                        Text(request.phoneName)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(DesignTokens.textPrimary)
                    }
                    HStack {
                        Text("局域网 IP")
                            .font(.caption)
                            .foregroundStyle(DesignTokens.textSecondary)
                        Spacer()
                        Text(request.phoneIp)
                            .font(.system(.caption, design: .monospaced))
                    }
                    Divider()
                    HStack {
                        Text("6 位核对码")
                            .font(.caption)
                            .foregroundStyle(DesignTokens.textSecondary)
                        Spacer()
                        Text(request.pairingCode)
                            .font(.system(size: 26, weight: .bold, design: .monospaced))
                            .foregroundStyle(DesignTokens.primary)
                    }
                }
            }

            HStack(spacing: 12) {
                Button("拒绝连接") {
                    AppState.shared.clearPendingPairing(matching: request.id)
                    request.resolve(approved: false, reason: "Mac 端拒绝了此次连接")
                }
                .keyboardShortcut(.cancelAction)

                Spacer()

                Button("信任并允许") {
                    AppState.shared.clearPendingPairing(matching: request.id)
                    request.resolve(approved: true)
                }
                .buttonStyle(.borderedProminent)
                .keyboardShortcut(.defaultAction)
            }
        }
        .padding(24)
        .frame(width: 440)
    }
}
