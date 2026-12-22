import AppKit
import SwiftUI

@main
struct XiaomiContinuityDesktopApp: App {
    // 两个网络服务常驻：发现广播响应 + 消息监听。Demo 阶段跟随主窗口生命周期；
    // 正式版本应迁移到菜单栏常驻（见 docs/XIAOMI_CONTINUITY_SPEC.md 第十五章），
    // 关闭主窗口后仍需保持连接，这里暂不实现，先把链路跑通。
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
        AppLog.shared.append("MacToAndroid 已启动")
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
        }
        .defaultSize(width: 820, height: 540)
    }
}
