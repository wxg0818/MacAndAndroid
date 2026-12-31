import AppKit
import SwiftUI

struct MainWindowView: View {
    @ObservedObject private var state = AppState.shared
    @ObservedObject private var log = AppLog.shared

    var body: some View {
        NavigationSplitView {
            SidebarView(state: state)
                .navigationSplitViewColumnWidth(min: 210, ideal: 218, max: 230)
        } detail: {
            ZStack {
                DesignTokens.pageBackground
                    .ignoresSafeArea()

                Group {
                    switch state.selectedTab {
                    case .home:
                        DashboardView(state: state)
                    case .phone:
                        PhonePane(state: state)
                    case .messages:
                        MessagesPane(state: state)
                    case .notifications:
                        NotificationsPane(state: state)
                    case .files:
                        FilesPane(state: state)
                    case .clipboard:
                        ClipboardPane(state: state)
                    case .devices:
                        DevicesPane(state: state)
                    case .settings:
                        SettingsPane(state: state, log: log)
                    }
                }
                .id(state.selectedTab)
                .transition(.opacity.combined(with: .offset(y: 4)))
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            }
            .animation(.easeOut(duration: 0.18), value: state.selectedTab)
        }
        .frame(minWidth: 860, minHeight: 560)
        .overlay(alignment: .topTrailing) {
            VStack(alignment: .trailing, spacing: 10) {
                if let call = state.activeCall {
                    IncomingCallBanner(
                        call: call,
                        errorMessage: state.activeCallActionError,
                        onReject: {
                            state.activeCallActionError = nil
                            PhoneCommandClient.shared.sendCallAction("reject") { result in
                                switch result {
                                case .success:
                                    AppLog.shared.append("已向手机发送挂断指令")
                                    state.markActiveCallRejected()
                                case .failure(let err):
                                    state.activeCallActionError = err.localizedDescription
                                    AppLog.shared.append("挂断来电失败：\(err.localizedDescription)")
                                }
                            }
                        },
                        onAcceptOnPhone: {
                            state.activeCallActionError = nil
                            PhoneCommandClient.shared.sendCallAction("accept") { result in
                                switch result {
                                case .success:
                                    AppLog.shared.append("已通知手机接听来电")
                                    state.dismissActiveCall()
                                case .failure(let err):
                                    state.activeCallActionError = err.localizedDescription
                                    AppLog.shared.append("远程接听失败：\(err.localizedDescription)")
                                }
                            }
                        },
                        onDismiss: {
                            state.dismissActiveCall()
                        }
                    )
                    .transition(.move(edge: .top).combined(with: .opacity))
                }

                if let toast = state.toastBanner {
                    InAppNotificationBanner(
                        item: toast,
                        onOpenDetail: {
                            state.dismissToastBanner()
                            state.openNotificationDetail(toast)
                        },
                        onCopy: {
                            NSPasteboard.general.clearContents()
                            NSPasteboard.general.setString(toast.text, forType: .string)
                            AppLog.shared.append("已从顶部提示条复制通知内容")
                            state.dismissToastBanner()
                        },
                        onDismiss: {
                            state.dismissToastBanner()
                        }
                    )
                    .transition(.move(edge: .top).combined(with: .opacity))
                }
            }
            .padding(.top, 14)
            .padding(.trailing, 18)
        }
        .animation(.spring(response: 0.32, dampingFraction: 0.85), value: state.toastBanner?.id)
        .animation(.spring(response: 0.32, dampingFraction: 0.85), value: state.activeCall?.id)
        .sheet(item: $state.activeNotificationDetail) { item in
            NotificationDetailSheet(item: item)
        }
        .sheet(item: $state.pendingPairing) { request in
            PairingApprovalSheet(request: request)
        }
    }
}
