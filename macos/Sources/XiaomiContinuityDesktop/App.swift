import AppKit
import SwiftUI

final class ContinuityAppDelegate: NSObject, NSApplicationDelegate {
    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool {
        // 关闭主窗口时保留菜单栏与底层网络监听服务常驻
        false
    }
}

@main
struct XiaomiContinuityDesktopApp: App {
    @NSApplicationDelegateAdaptor(ContinuityAppDelegate.self) private var appDelegate

    private let discoveryResponder = DiscoveryResponder()
    private let messageListener = MessageListener()

    init() {
        // 通过 `swift run` 直接运行裸可执行文件时，默认没有前景色窗口激活策略，
        // 手动设为 regular 并在主队列激活窗口，确保界面正常弹出到前台。
        NSApplication.shared.setActivationPolicy(.regular)
        DispatchQueue.main.async {
            NSApplication.shared.activate(ignoringOtherApps: true)
        }
        discoveryResponder.start()
        messageListener.start()
        FileTransferService.shared.start()
        ClipboardSyncService.shared.start()
        AppLog.shared.append("MacToAndroid macOS 端已启动")
    }

    var body: some Scene {
        WindowGroup("MacToAndroid", id: "main") {
            MainWindowView()
        }
        .defaultSize(width: 960, height: 640)

        MenuBarExtra("MacToAndroid", systemImage: "laptopcomputer.and.iphone") {
            MenuBarContentHost()
        }
    }
}

private struct MenuBarContentHost: View {
    @Environment(\.openWindow) private var openWindow

    var body: some View {
        MenuBarView {
            NSApplication.shared.setActivationPolicy(.regular)
            NSApplication.shared.activate(ignoringOtherApps: true)
            if let existing = NSApplication.shared.windows.first(where: { $0.canBecomeMain }) {
                existing.makeKeyAndOrderFront(nil)
            } else {
                openWindow(id: "main")
            }
        }
    }
}
